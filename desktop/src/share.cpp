#include "share.h"

#include "desktop.h"
#include "notifier.h"
#include "transfers.h"

#include <QCryptographicHash>
#include <QImage>
#include <QRegularExpression>

namespace symbolon {

namespace {
const auto kPng = QStringLiteral("image/png");
constexpr qsizetype kMostText = 1'000'000;
constexpr qsizetype kMostImage = 7'000'000;

QByteArray hashOf(const QByteArray &data) { return QCryptographicHash::hash(data, QCryptographicHash::Sha256); }

QString nameOf(const QJsonObject &clipboard)
{
    const QString text = clipboard[QStringLiteral("text")].toString();
    return text.isEmpty() ? Share::tr("Picture from the clipboard") : text;
}
}  // namespace

bool isLink(const QString &text)
{
    static const QRegularExpression pattern(QStringLiteral("^(https?://|mailto:|geo:)\\S+$"), QRegularExpression::CaseInsensitiveOption);
    return pattern.match(text.trimmed()).hasMatch();
}

Share::Share(const Services &services, Phones *phones, Desktop *desktop, QObject *parent)
    : QObject(parent), m_services(services), m_phones(phones), m_desktop(desktop)
{
    m_clips = std::make_unique<Clips>(services.settings, [this](const QString &text, const QByteArray &image, const QString &type) {
        if (image.isEmpty())
            copy({{QStringLiteral("text/plain"), text.toUtf8()}});
        else
            copy({{type, image}});
    });
    m_settle.setSingleShot(true);
    m_settle.setInterval(200);
    connect(&m_settle, &QTimer::timeout, this, &Share::clipboardChanged);
    connect(desktop->clipboard(), &Clipboard::changed, this, [this, desktop] {
        // a program that is closed takes its content with it; the clipboard history then puts the same there again
        m_emptied |= desktop->clipboard()->formats().isEmpty();
        m_since = m_changedAt = QDateTime::currentDateTime();
        m_settle.start();
    });
    connect(phones, &Phones::received, this, &Share::received);
    connect(phones, &Phones::connected, this, [this](Phone *phone) {
        // copied before the phone came into reach
        if (!m_services.settings->on("clipboardToPhone") || !m_changedAt.isValid() || m_desktop->clipboard()->holdsSecret())
            return;
        // it has got it already, and may have copied something else since then
        if (m_sentAt.value(phone->hexId()) >= m_changedAt)
            return;
        readClipboard([this, phone = QPointer(phone)](QJsonObject body, const QByteArray &blob) {
            if (!phone || body.isEmpty())
                return;
            m_sentAt[phone->hexId()] = QDateTime::currentDateTime();
            // the phone may have something newer
            body[QStringLiteral("age")] = std::max<qint64>(1, m_changedAt.msecsTo(QDateTime::currentDateTime()));
            phone->send(QStringLiteral("clipboard"), body, blob);
        });
    });
}

bool Share::newer(qint64 age, qint64 own) { return age < (own < 0 ? 600'000 : own); }

void Share::readClipboard(std::function<void(QJsonObject, QByteArray)> done)
{
    Clipboard *clipboard = m_desktop->clipboard();
    const QStringList formats = clipboard->formats();
    if (const QString format = Clipboard::textFormat(formats); !format.isEmpty()) {
        clipboard->read({format}, [format, done = std::move(done)](const Clipboard::Content &content) {
            const QString text = QString::fromUtf8(content.value(format));
            done(text.isEmpty() ? QJsonObject() : QJsonObject{{QStringLiteral("text"), text}}, {});
        }, kMostText);
    } else if (formats.contains(kPng)) {
        clipboard->read({kPng}, [done = std::move(done)](const Clipboard::Content &content) {
            const QByteArray image = content.value(kPng);
            done(image.isEmpty() ? QJsonObject() : QJsonObject{{QStringLiteral("image"), kPng}}, image);
        }, kMostImage);
    } else {
        done({}, {});
    }
}

void Share::clipboardChanged()
{
    const bool send = m_services.settings->on("clipboardToPhone") && m_phones->anyConnected();
    if ((!send && !m_services.settings->on("clipHistory")) || m_desktop->clipboardBorrowed() || m_desktop->clipboard()->holdsSecret())
        return;
    readClipboard([this, send](const QJsonObject &body, const QByteArray &blob) {
        if (body.isEmpty())
            return;
        m_clips->add(body[QStringLiteral("text")].toString(), blob, body[QStringLiteral("image")].toString(), {});
        if (!send)
            return;
        const QByteArray hash = hashOf(body[QStringLiteral("text")].toString().toUtf8() + blob);
        // copied once more on purpose, it goes over the line again
        const bool again = !std::exchange(m_emptied, false) && m_lastTime.isValid() && m_lastTime.hasExpired(2000);
        if (hash == std::exchange(m_last, hash) && !again)
            return;
        m_lastTime.start();
        for (const Phone *phone : m_phones->all()) {
            if (phone->connected())
                m_sentAt[phone->hexId()] = QDateTime::currentDateTime();
        }
        m_phones->broadcast(QStringLiteral("clipboard"), body, blob);
    });
}

void Share::sendClipboard(Phone *phone)
{
    readClipboard([phone = QPointer(phone), secret = m_desktop->clipboard()->holdsSecret()](QJsonObject body, const QByteArray &blob) {
        if (!phone || body.isEmpty())
            return;
        body[QStringLiteral("asked")] = true;  // the phone says that it has arrived
        if (secret) {
            // it is not to show it, and nothing secret waits on the disk of this PC
            body[QStringLiteral("secret")] = true;
            phone->send(QStringLiteral("clipboard"), body, blob);
        } else {
            phone->transfers()->sendMessage(nameOf(body), QStringLiteral("clipboard"), body, blob);
        }
    });
}

void Share::sendClip(Phone *phone, const QString &id)
{
    if (!phone)
        return;
    QString type;
    const QByteArray image = m_clips->imageOf(id, &type);
    const QString text = m_clips->textOf(id);
    if (image.isEmpty() && text.isEmpty())
        return;
    QJsonObject body = image.isEmpty() ? QJsonObject{{QStringLiteral("text"), text}} : QJsonObject{{QStringLiteral("image"), type}};
    body[QStringLiteral("asked")] = true;
    phone->transfers()->sendMessage(nameOf(body), QStringLiteral("clipboard"), body, image);
}

void Share::sendText(Phone *phone, const QString &text)
{
    if (!phone || text.trimmed().isEmpty())
        return;
    if (isLink(text) || text.startsWith(QLatin1String("tel:")) || text.startsWith(QLatin1String("sms:")))
        phone->transfers()->sendMessage(text, QStringLiteral("link"), {{QStringLiteral("url"), text.trimmed()}});
    else
        phone->transfers()->sendMessage(text, QStringLiteral("text"), {{QStringLiteral("text"), text}});
}

void Share::copy(const Clipboard::Content &content)
{
    if (m_services.dryRun) {
        for (auto it = content.begin(); it != content.end(); ++it)
            m_services.note(QStringLiteral("copy %1 %2").arg(it.key(), it.key().startsWith(QLatin1String("text")) ? QString::fromUtf8(it.value()) : QString::number(it.value().size())));
        return;
    }
    if (const QString text = QString::fromUtf8(content.value(QStringLiteral("text/plain"))); !text.isEmpty())
        m_desktop->copyText(text);
    else
        m_desktop->clipboard()->set(content);
}

void Share::copyPicture(const QString &file, const QByteArray &png)
{
    m_last = hashOf(png);
    m_lastTime.start();
    m_changedAt = {};
    Clipboard::Content content = {{QStringLiteral("text/uri-list"), QUrl::fromLocalFile(file).toEncoded() + "\r\n"}};
    if (!png.isEmpty())  // a video has none
        content[kPng] = png;
    copy(content);
}

void Share::received(Phone *phone, const Message &message)
{
    const QString type = message.type();
    if (type == QLatin1String("clipboard")) {
        const qint64 age = message.body[QStringLiteral("age")].toInteger();
        const bool known = hashOf(message.text("text").toUtf8() + message.blob) == m_last;
        if (message.body[QStringLiteral("asked")].toBool()
            || (m_services.settings->on("clipboardFromPhone") && !(known && age > 0) && newer(age, m_since.isValid() ? m_since.msecsTo(QDateTime::currentDateTime()) : -1)))
            clipboardArrived(phone, message);
    } else if (type == QLatin1String("clipboard-wanted")) {
        sendClipboard(phone);
    } else if (type == QLatin1String("text")) {
        clipboardArrived(phone, message);
        m_services.notifier->show({.id = QStringLiteral("text-") + phone->hexId(), .title = tr("Text from %1").arg(phone->name()),
                                   .body = message.text("text").left(400) + tr("\nIt is on the clipboard")});
    } else if (type == QLatin1String("link")) {
        const QUrl url(message.text("url"), QUrl::StrictMode);
        static const QStringList allowed = {QStringLiteral("http"), QStringLiteral("https"), QStringLiteral("mailto"), QStringLiteral("geo")};
        if (!url.isValid() || !allowed.contains(url.scheme()))
            return;
        if (m_services.settings->on("openLinks")) {
            openWithDesktop(url);
        } else {
            m_services.notifier->show({.id = QStringLiteral("link-") + phone->hexId(), .title = tr("Link from %1").arg(phone->name()), .body = url.toString(),
                                       .actions = {{QStringLiteral("default"), tr("Open")}, {QStringLiteral("open"), tr("Open")}},
                                       .activated = [url](const QString &, const QString &) { openWithDesktop(url); }});
        }
    }
}

void Share::clipboardArrived(Phone *phone, const Message &message)
{
    const QByteArray text = message.text("text").toUtf8();
    if (!message.body[QStringLiteral("secret")].toBool() && (!text.isEmpty() || !QImage::fromData(message.blob).isNull()))
        m_clips->add(message.text("text"), text.isEmpty() ? message.blob : QByteArray(), message.text("image"), phone->name());
    m_last = hashOf(text + message.blob);
    m_lastTime.start();
    m_changedAt = {};  // what was copied on this PC before is gone
    m_since = QDateTime::currentDateTime().addMSecs(-std::max<qint64>(0, message.body[QStringLiteral("age")].toInteger()));
    if (!text.isEmpty())
        copy({{QStringLiteral("text/plain"), text}});
    else if (!message.blob.isEmpty() && !QImage::fromData(message.blob).isNull())
        copy({{message.text("image"), message.blob}});
}

}  // namespace symbolon
