#include "phones.h"

#include "calls.h"
#include "controls.h"
#include "copies.h"
#include "messages.h"
#include "notifier.h"
#include "pcscreen.h"
#include "foldersync.h"
#include "gallery.h"
#include "phoneapps.h"
#include "phonecamera.h"
#include "phonecast.h"
#include "phonefiles.h"
#include "phonehelper.h"
#include "phonemedia.h"
#include "phonenotifications.h"
#include "seam.h"
#include "terminals.h"
#include "texts.h"
#include "transfers.h"

#include <QJsonArray>

namespace symbolon {

void Services::warn(const QString &title, const QString &text) const { notifier->show({.id = QStringLiteral("warning"), .title = title, .body = text}); }

QString toHex(const Id &id)
{
    return QString::fromLatin1(QByteArray(reinterpret_cast<const char *>(id.data()), id.size()).toHex());
}

Feature::Feature(Phone *phone) : QObject(phone), m_phone(phone), m_services(phone->services())
{
    phone->add(this);
}

void Feature::send(const QString &type, QJsonObject body, const QByteArray &blob) { m_phone->send(type, std::move(body), blob); }

// --- one phone --------------------------------------------------------------------------------------------

Phone::Phone(const Services &services, const Id &id, QString name, QObject *parent)
    : QObject(parent), m_services(services), m_id(id), m_name(std::move(name))
{
    m_controls = new Controls(this);
    m_transfers = new Transfers(this);
    m_notifications = new PhoneNotifications(this);
    m_calls = new Calls(this);
    m_messages = new Messages(this);
    m_media = new PhoneMedia(this);
    m_files = new PhoneFiles(this);
    m_terminal = new Terminal(this);
    m_mirror = new PhoneCast(this, PhoneCast::Kind::Screen);
    m_camera = new PhoneCamera(this);
    m_microphone = new PhoneCast(this, PhoneCast::Kind::Microphone);
    m_pcScreen = new PcScreen(this);
    m_apps = new PhoneApps(this);
    m_sync = new FolderSync(this);  // before the photos: it only listens to what is meant for them
    m_photos = new Gallery(this);
    m_copies = new Copies(this);
    m_helper = new PhoneHelper(this);
}

Phone::~Phone()
{
    // it waits for its threads, which still want to tell the others something
    delete m_files;
}

void Phone::setKey(View key)
{
    m_seam = seamList(key);
    emit seamChanged();
}

QObject *Phone::controlsObject() const { return m_controls; }
QObject *Phone::transfersObject() const { return m_transfers; }
QObject *Phone::notificationsObject() const { return m_notifications; }
QObject *Phone::callsObject() const { return m_calls; }
QObject *Phone::messagesObject() const { return m_messages; }
QObject *Phone::mediaObject() const { return m_media; }
QObject *Phone::filesObject() const { return m_files; }
QObject *Phone::terminalObject() const { return m_terminal; }
QObject *Phone::mirrorObject() const { return m_mirror; }
QObject *Phone::cameraObject() const { return m_camera; }
QObject *Phone::microphoneObject() const { return m_microphone; }
QObject *Phone::pcScreenObject() const { return m_pcScreen; }
QObject *Phone::appsObject() const { return m_apps; }
QObject *Phone::photosObject() const { return m_photos; }
QObject *Phone::copiesObject() const { return m_copies; }
QObject *Phone::syncObject() const { return m_sync; }
QObject *Phone::helperObject() const { return m_helper; }

void Phone::send(const QString &type, QJsonObject body, const QByteArray &blob)
{
    if (!m_connected)
        return;
    body[QStringLiteral("type")] = type;
    m_services.channel->send(m_id, body, blob);
}

void Phone::setCalledHere(const QString &name)
{
    m_calledHere = name;
    emit changed();
}

void Phone::setApartHere(bool apart)
{
    m_apartHere = apart;
    emit changed();
}

void Phone::setWay(const QString &way)
{
    if (m_way == way)
        return;
    m_way = way;
    emit changed();
}

void Phone::setReachable(bool reachable)
{
    if (m_reachable == reachable)
        return;
    m_reachable = reachable;
    emit changed();
}

QString Phone::absence() const
{
    if (m_connected)
        return !outside() ? tr("Connected") : m_way == QLatin1String("relay") ? tr("Connected over a relay") : tr("Connected over the internet");
    return m_apartHere || m_apartThere ? tr("Disconnected") : tr("Searching");
}

QString Phone::advice() const
{
    if (m_connected)
        return {};
    if (m_apartHere)
        return tr("You have disconnected it on this PC");
    if (m_apartThere)
        return tr("It was disconnected on the phone. Connect it there again.");
    if (m_reachable)
        return tr("It connects by itself in the same Wi-Fi, and from anywhere else as soon as Symbolon is open on it");
    if (m_saving)
        return tr("The phone saves power and takes the network away from apps while its screen is off. In Symbolon on the phone, the page Connection shows how it can stay.");
    return {};
}

void Phone::opened(const QString &address)
{
    m_connected = true;
    m_apartThere = false;
    m_address = address;
    for (Feature *feature : std::as_const(m_features))
        feature->connected();
    emit changed();
}

void Phone::closed()
{
    m_connected = false;
    m_ringing = false;
    for (Feature *feature : std::as_const(m_features))
        feature->disconnected();
    emit changed();
}

void Phone::receive(const Message &message)
{
    const QString type = message.type();
    if (type == QLatin1String("hello")) {
        m_model = message.text("model");
        if (const QString name = message.text("name"); !name.isEmpty() && name != m_name) {
            m_name = name;
            emit renamed(name);
        }
    } else if (type == QLatin1String("can")) {
        m_can = message.body.toVariantMap();
    } else if (type == QLatin1String("sims")) {
        m_sims = message.body.toVariantMap();
    } else if (type == QLatin1String("phone-screen")) {
        m_screen = {message.body[QStringLiteral("width")].toInt(), message.body[QStringLiteral("height")].toInt()};
    } else if (type == QLatin1String("phone-shape")) {
        m_shape = message.body.toVariantMap();
        if (!message.blob.isEmpty())
            m_wallpaper = dataUrl(message.blob);
        emit shapeChanged();
        return;
    } else if (type == QLatin1String("battery")) {
        batteryArrived(message);
    } else if (type == QLatin1String("signal")) {
        m_network = message.text("network");
        m_signalBars = message.body[QStringLiteral("bars")].toInt(-1);
    } else if (type == QLatin1String("ringing")) {
        m_ringing = message.body[QStringLiteral("on")].toBool();
    } else if (type == QLatin1String("apart")) {
        m_apartThere = true;
    } else if (type == QLatin1String("ping")) {
        const QString text = message.text("text");
        m_services.notifier->show({.id = QStringLiteral("ping-") + hexId(), .title = name(), .body = text.isEmpty() ? tr("Hello from your phone") : text});
        return;
    } else {
        for (Feature *feature : std::as_const(m_features)) {
            if (feature->received(message))
                return;
        }
        return;
    }
    emit changed();
}

void Phone::batteryArrived(const Message &message)
{
    m_battery = message.body[QStringLiteral("level")].toInt(-1);
    m_charging = message.body[QStringLiteral("charging")].toBool();
    m_saving = message.body[QStringLiteral("saving")].toBool();
    const QString id = QStringLiteral("battery-") + hexId();
    const int lowAt = m_services.settings->value(QStringLiteral("lowBatteryAt")).toInt();
    const int fullAt = m_services.settings->value(QStringLiteral("fullBatteryAt")).toInt();
    const bool low = m_battery >= 0 && m_battery <= lowAt && !m_charging;
    if (low && !m_warnedAboutBattery && m_services.settings->on("lowBattery")) {
        m_services.notifier->show({.id = id, .title = tr("%1 needs charging").arg(name()), .body = tr("%1% left").arg(m_battery), .icon = QStringLiteral("battery-low")});
        m_warnedAboutBattery = true;
    } else if (m_warnedAboutBattery && (m_charging || m_battery > lowAt + 5)) {
        m_services.notifier->close(id);
        m_warnedAboutBattery = false;
    }
    const bool full = m_charging && m_battery >= fullAt;
    if (full && !m_toldItIsFull && m_services.settings->on("fullBattery")) {
        m_services.notifier->show({.id = id, .title = tr("%1 is charged").arg(name()), .body = tr("%1% now, you can unplug it").arg(m_battery), .icon = QStringLiteral("battery-full")});
        m_toldItIsFull = true;
    } else if (m_toldItIsFull && !m_charging) {
        m_services.notifier->close(id);
        m_toldItIsFull = false;
    }
}

void Phone::ring(bool on) { send(QStringLiteral("ring"), {{QStringLiteral("on"), on}}); }

void Phone::ping(const QString &text) { send(QStringLiteral("ping"), {{QStringLiteral("text"), text}}); }

void Phone::askFor(const QString &permission) { send(QStringLiteral("ask-permission"), {{QStringLiteral("permission"), permission}}); }

void Phone::input(const QString &kind, const QVariantMap &values)
{
    QJsonObject body = QJsonObject::fromVariantMap(values);
    body[QStringLiteral("kind")] = kind;
    send(QStringLiteral("phone-input"), body);
}

// --- all of them ------------------------------------------------------------------------------------------

Phones::Phones(const Services &services, QObject *parent) : QObject(parent), m_services(services)
{
    connect(services.channel, &ChannelServer::opened, this, [this](const Id &id, const QString &address) {
        if (Phone *phone = find(id)) {
            phone->opened(address);
            emit connected(phone);
        }
    });
    connect(services.channel, &ChannelServer::closed, this, [this](const Id &id) {
        if (Phone *phone = find(id)) {
            phone->closed();
            emit disconnected(phone);
        }
    });
    connect(services.channel, &ChannelServer::received, this, [this](const Id &id, const Message &message) {
        if (Phone *phone = find(id)) {
            phone->receive(message);
            emit received(phone, message);
        }
    });
}

Phone *Phones::add(const Id &id, const QString &name, View key)
{
    if (Phone *known = find(id)) {
        known->setKey(key);
        return known;
    }
    auto *phone = new Phone(m_services, id, name, this);
    phone->setKey(key);
    m_phones[toHex(id)] = phone;
    emit added(phone);
    return phone;
}

void Phones::remove(const Id &id)
{
    Phone *phone = m_phones.take(toHex(id));
    if (!phone)
        return;
    m_services.channel->disconnectPhone(id);
    if (phone->connected()) {
        phone->closed();
        emit disconnected(phone);
    }
    emit removed(phone);
    phone->deleteLater();
}

bool Phones::anyConnected() const
{
    return std::ranges::any_of(m_phones, [](const Phone *phone) { return phone->connected(); });
}

void Phones::broadcast(const QString &type, const QJsonObject &body, const QByteArray &blob)
{
    for (Phone *phone : std::as_const(m_phones))
        phone->send(type, body, blob);
}

}  // namespace symbolon
