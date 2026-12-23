#include "pcnotifications.h"

#include "pcstatus.h"

#include <QBuffer>
#include <QFileInfo>
#include <QIcon>
#include <QTextDocumentFragment>
#include <QUrl>

#include <optional>

#include <dbus/dbus.h>

namespace symbolon {

namespace {
QString text(DBusMessageIter *at)
{
    const char *value = nullptr;
    if (dbus_message_iter_get_arg_type(at) == DBUS_TYPE_STRING)
        dbus_message_iter_get_basic(at, &value);
    return QString::fromUtf8(value);
}

// The picture in a notification: width, height, bytes per line, transparency, bits, channels, and the points.
QImage picture(DBusMessageIter *variant)
{
    if (dbus_message_iter_get_arg_type(variant) != DBUS_TYPE_STRUCT)
        return {};
    DBusMessageIter parts;
    dbus_message_iter_recurse(variant, &parts);
    dbus_int32_t numbers[6] = {};
    for (int i = 0; i < 6; ++i) {
        const int type = dbus_message_iter_get_arg_type(&parts);
        if (type == DBUS_TYPE_BOOLEAN) {
            dbus_bool_t flag = false;
            dbus_message_iter_get_basic(&parts, &flag);
            numbers[i] = flag;
        } else if (type == DBUS_TYPE_INT32) {
            dbus_message_iter_get_basic(&parts, &numbers[i]);
        } else {
            return {};
        }
        dbus_message_iter_next(&parts);
    }
    if (dbus_message_iter_get_arg_type(&parts) != DBUS_TYPE_ARRAY)
        return {};
    DBusMessageIter bytes;
    dbus_message_iter_recurse(&parts, &bytes);
    if (dbus_message_iter_get_arg_type(&bytes) != DBUS_TYPE_BYTE)
        return {};
    const uchar *data = nullptr;
    int length = 0;
    dbus_message_iter_get_fixed_array(&bytes, &data, &length);
    const auto [width, height, stride, alpha, bits, channels] = numbers;
    if (width <= 0 || height <= 0 || width > 4096 || height > 4096 || bits != 8 || channels != (alpha ? 4 : 3) || stride < width * channels
        || length < static_cast<qint64>(stride) * (height - 1) + width * channels)
        return {};
    return QImage(data, width, height, stride, alpha ? QImage::Format_RGBA8888 : QImage::Format_RGB888).copy();
}

std::optional<PcNotifications::Note> parse(DBusMessage *message)
{
    if (!dbus_message_is_method_call(message, "org.freedesktop.Notifications", "Notify") || !dbus_message_has_signature(message, "susssasa{sv}i"))
        return {};
    PcNotifications::Note note;
    DBusMessageIter at;
    dbus_message_iter_init(message, &at);
    note.app = text(&at);
    dbus_message_iter_next(&at);
    dbus_message_iter_get_basic(&at, &note.replaces);
    dbus_message_iter_next(&at);
    note.icon = text(&at);
    dbus_message_iter_next(&at);
    note.title = text(&at);
    dbus_message_iter_next(&at);
    note.text = text(&at);
    dbus_message_iter_next(&at);
    dbus_message_iter_next(&at);  // buttons
    DBusMessageIter hints;
    dbus_message_iter_recurse(&at, &hints);
    for (; dbus_message_iter_get_arg_type(&hints) == DBUS_TYPE_DICT_ENTRY; dbus_message_iter_next(&hints)) {
        DBusMessageIter entry;
        DBusMessageIter value;
        dbus_message_iter_recurse(&hints, &entry);
        const QString key = text(&entry);
        dbus_message_iter_next(&entry);
        dbus_message_iter_recurse(&entry, &value);
        if (key == QLatin1String("x-symbolon"))
            return {};
        if (key == QLatin1String("image-data") || key == QLatin1String("image_data") || key == QLatin1String("icon_data"))
            note.image = picture(&value);
        else if (key == QLatin1String("image-path") && note.image.isNull())
            note.icon = text(&value);
        else if (key == QLatin1String("x-kde-display-appname"))
            note.app = text(&value);
    }
    return note;
}
}  // namespace

PcNotifications::PcNotifications(const Services &services, Phones *phones, PcStatus *status, QObject *parent)
    : QObject(parent), m_services(services), m_phones(phones), m_status(status)
{
    connect(services.settings, &Settings::changed, this, [this](const QString &key) {
        if (key == QLatin1String("notificationsToPhone"))
            adjust();
    });
    connect(phones, &Phones::connected, this, &PcNotifications::adjust);
    connect(phones, &Phones::disconnected, this, &PcNotifications::adjust);
}

PcNotifications::~PcNotifications() { stop(); }

void PcNotifications::adjust()
{
    const bool wanted = m_services.settings->on("notificationsToPhone") && m_phones->anyConnected();
    if (wanted == m_running)
        return;
    if (!wanted)
        return stop();
    dbus_threads_init_default();
    m_bus = dbus_bus_get_private(DBUS_BUS_SESSION, nullptr);
    if (!m_bus)
        return;
    dbus_connection_set_exit_on_disconnect(m_bus, false);
    DBusMessage *ask = dbus_message_new_method_call("org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus.Monitoring", "BecomeMonitor");
    const char *rules[] = {"type='method_call',interface='org.freedesktop.Notifications',member='Notify'"};
    const char **list = rules;
    dbus_uint32_t flags = 0;
    dbus_message_append_args(ask, DBUS_TYPE_ARRAY, DBUS_TYPE_STRING, &list, 1, DBUS_TYPE_UINT32, &flags, DBUS_TYPE_INVALID);
    DBusMessage *answer = dbus_connection_send_with_reply_and_block(m_bus, ask, 3000, nullptr);
    dbus_message_unref(ask);
    m_running = true;
    if (!answer)
        return stop();
    dbus_message_unref(answer);
    m_thread = std::thread(watch, this, m_bus);
}

void PcNotifications::stop()
{
    m_running = false;
    if (m_thread.joinable())
        m_thread.join();
    if (m_bus) {
        dbus_connection_close(m_bus);
        dbus_connection_unref(m_bus);
        m_bus = nullptr;
    }
}

void PcNotifications::watch(PcNotifications *self, DBusConnection *bus)
{
    while (self->m_running && dbus_connection_read_write(bus, 400)) {
        while (DBusMessage *message = dbus_connection_pop_message(bus)) {
            if (const auto note = parse(message))
                QMetaObject::invokeMethod(self, [self, note = *note] { self->arrived(note); });
            dbus_message_unref(message);
        }
    }
}

void PcNotifications::arrived(const Note &note)
{
    const QString app = note.app.isEmpty() ? tr("This PC") : note.app;
    Settings &settings = *m_services.settings;
    if (!settings.list("seenPcApps").contains(app))
        settings.setListed(QStringLiteral("seenPcApps"), app, true);
    if (settings.list("quietPcApps").contains(app) || (settings.on("notificationsOnlyLocked") && !m_status->locked()))
        return;
    const QString words = QTextDocumentFragment::fromHtml(QString(note.text).replace(u'\n', QLatin1String("<br>"))).toPlainText().trimmed();
    const QStringList now{app, note.title, words};
    // the same words later are a new notification, such as the next timer that has run out
    const bool soon = m_lastTime.isValid() && !m_lastTime.hasExpired(3000);
    m_lastTime.start();
    if (std::exchange(m_last, now) == now && soon)
        return;
    // One that is changed again and again, such as a download, stays one on the phone as well. Its number is only known from
    // the first change on; until then it is the last one of this program.
    int &number = note.replaces ? m_numbers[{app, note.replaces}] : m_newest[app];
    if (note.replaces && !number)
        number = m_newest.value(app);
    if (!note.replaces || !number)
        number = ++m_number;
    QImage image = note.image;
    if (image.isNull() && !note.icon.isEmpty()) {
        const QString path = note.icon.startsWith(QLatin1String("file:")) ? QUrl(note.icon).toLocalFile() : note.icon;
        image = path.startsWith(u'/') ? QImage(path) : QIcon::fromTheme(path).pixmap(96, 96).toImage();
    }
    QByteArray png;
    if (!image.isNull()) {
        QBuffer buffer(&png);
        buffer.open(QIODevice::WriteOnly);
        image.scaled(96, 96, Qt::KeepAspectRatio, Qt::SmoothTransformation).save(&buffer, "PNG");
    }
    m_phones->broadcast(QStringLiteral("pc-notification"), {{QStringLiteral("id"), QString::number(number % 50)}, {QStringLiteral("app"), app},
                                                            {QStringLiteral("title"), note.title}, {QStringLiteral("text"), words.left(2000)}}, png);
}

}  // namespace symbolon
