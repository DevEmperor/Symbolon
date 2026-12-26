#include "store.h"

#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QSaveFile>
#include <QStandardPaths>

namespace symbolon {

namespace {
template <size_t N> QString toHex(const std::array<uint8_t, N> &bytes)
{
    return QString::fromLatin1(QByteArray(reinterpret_cast<const char *>(bytes.data()), N).toHex());
}

template <size_t N> bool fromHex(const QString &text, std::array<uint8_t, N> &out)
{
    const QByteArray bytes = QByteArray::fromHex(text.toLatin1());
    if (bytes.size() != N)
        return false;
    std::memcpy(out.data(), bytes.constData(), N);
    return true;
}
}  // namespace

QString Store::defaultPath()
{
    return QStandardPaths::writableLocation(QStandardPaths::GenericConfigLocation) + QStringLiteral("/symbolon/devices.json");
}

Store Store::load(const QString &path)
{
    Store store;
    QFile file(path);
    QJsonObject root;
    if (file.open(QIODevice::ReadOnly))
        root = QJsonDocument::fromJson(file.readAll()).object();

    if (!fromHex(root[QStringLiteral("pcId")].toString(), store.pcId)) {
        store.pcId = randomArray<16>();
        store.save(path);
        return store;
    }
    for (const QJsonValue value : root[QStringLiteral("devices")].toArray()) {
        const QJsonObject object = value.toObject();
        Device device;
        if (!fromHex(object[QStringLiteral("id")].toString(), device.id) || !fromHex(object[QStringLiteral("key")].toString(), device.key))
            continue;
        device.name = object[QStringLiteral("name")].toString().toStdString();
        device.lastSeen = object[QStringLiteral("lastSeen")].toInteger();
        device.address = object[QStringLiteral("address")].toString().toStdString();
        device.terminalKey = object[QStringLiteral("terminalKey")].toString().toStdString();
        device.mayWatch = object[QStringLiteral("mayWatch")].toBool();
        device.mayLook = object[QStringLiteral("mayLook")].toBool();
        device.apart = object[QStringLiteral("apart")].toBool();
        device.calledHere = object[QStringLiteral("calledHere")].toString().toStdString();
        device.far = object[QStringLiteral("far")].toString().toStdString();
        device.farFollows = object[QStringLiteral("farFollows")].toBool();
        store.devices.push_back(std::move(device));
    }
    store.secrets = root[QStringLiteral("secrets")].toObject();
    return store;
}

bool Store::save(const QString &path) const
{
    QJsonArray list;
    for (const Device &device : devices) {
        list.append(QJsonObject{
            {QStringLiteral("id"), toHex(device.id)},
            {QStringLiteral("name"), QString::fromStdString(device.name)},
            {QStringLiteral("key"), toHex(device.key)},
            {QStringLiteral("lastSeen"), device.lastSeen},
            {QStringLiteral("address"), QString::fromStdString(device.address)},
            {QStringLiteral("terminalKey"), QString::fromStdString(device.terminalKey)},
            {QStringLiteral("mayWatch"), device.mayWatch},
            {QStringLiteral("mayLook"), device.mayLook},
            {QStringLiteral("apart"), device.apart},
            {QStringLiteral("calledHere"), QString::fromStdString(device.calledHere)},
            {QStringLiteral("far"), QString::fromStdString(device.far)},
            {QStringLiteral("farFollows"), device.farFollows},
        });
    }
    QDir().mkpath(QFileInfo(path).path());
    return writePrivate(path, QJsonDocument(QJsonObject{{QStringLiteral("pcId"), toHex(pcId)}, {QStringLiteral("devices"), list}, {QStringLiteral("secrets"), secrets}}).toJson());
}

bool writePrivate(const QString &path, const QByteArray &data)
{
    QSaveFile file(path);
    if (!file.open(QIODevice::WriteOnly))
        return false;
    file.setPermissions(QFileDevice::ReadOwner | QFileDevice::WriteOwner);
    file.write(data);
    return file.commit();
}

}  // namespace symbolon
