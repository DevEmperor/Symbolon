// Through BlueZ, which fetches what is to be said from an object on the bus.
#include "beacon.h"

#include "crypto.h"

#include <QDBusAbstractAdaptor>
#include <QDBusConnection>
#include <QDBusMessage>
#include <QDBusObjectPath>
#include <QDBusPendingCall>

namespace symbolon {

namespace {
const QString kPath = QStringLiteral("/net/devemperor/Symbolon/beacon");

class Advertisement : public QDBusAbstractAdaptor {
    Q_OBJECT
    Q_CLASSINFO("D-Bus Interface", "org.bluez.LEAdvertisement1")
    Q_PROPERTY(QString Type READ type)
    Q_PROPERTY(QVariantMap ServiceData READ serviceData)

public:
    explicit Advertisement(QObject *parent) : QDBusAbstractAdaptor(parent)
    {
        // what a phone that has something to share says as well, with a random number at the end
        m_data = QByteArray::fromHex("fc128e0142000000000000000000");
        const auto random = randomArray<10>();
        m_data.append(reinterpret_cast<const char *>(random.data()), random.size());
    }
    QString type() const { return QStringLiteral("broadcast"); }
    QVariantMap serviceData() const { return {{QStringLiteral("0000fe2c-0000-1000-8000-00805f9b34fb"), m_data}}; }

public slots:
    void Release() {}

private:
    QByteArray m_data;
};

class BluezBeacon : public Beacon {
public:
    // The tests have a BlueZ of their own on the bus of the session
    explicit BluezBeacon(bool dryRun) : m_bus(dryRun ? QDBusConnection::sessionBus() : QDBusConnection::systemBus()) {}
    ~BluezBeacon() override { set(false); }

    void set(bool on) override
    {
        if (on == (m_object != nullptr))
            return;
        if (on) {
            m_object = std::make_unique<QObject>();
            new Advertisement(m_object.get());
            m_bus.registerObject(kPath, m_object.get());
            ask(QStringLiteral("RegisterAdvertisement"), {QVariant::fromValue(QDBusObjectPath(kPath)), QVariantMap()});
        } else {
            ask(QStringLiteral("UnregisterAdvertisement"), {QVariant::fromValue(QDBusObjectPath(kPath))});
            m_bus.unregisterObject(kPath);
            m_object.reset();
        }
    }

private:
    void ask(const QString &method, const QVariantList &arguments)
    {
        // Nearly every PC has only one adapter. Without one, or with Bluetooth switched off, BlueZ says no, and that is fine
        QDBusMessage message = QDBusMessage::createMethodCall(QStringLiteral("org.bluez"), QStringLiteral("/org/bluez/hci0"), QStringLiteral("org.bluez.LEAdvertisingManager1"), method);
        message.setArguments(arguments);
        message.setAutoStartService(false);
        m_bus.asyncCall(message);
    }

    QDBusConnection m_bus;
    std::unique_ptr<QObject> m_object;
};
}  // namespace

std::unique_ptr<Beacon> Beacon::make(bool dryRun) { return std::make_unique<BluezBeacon>(dryRun); }

}  // namespace symbolon

#include "beacon.moc"
