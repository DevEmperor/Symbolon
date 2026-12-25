#include "settingscopy.h"

#include "commands.h"
#include "dialogs.h"
#include "settings.h"

#include <QCoreApplication>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonDocument>
#include <QJsonObject>
#include <QSaveFile>
#include <QStandardPaths>

namespace symbolon {

namespace {
const auto kWhat = QStringLiteral("symbolon");
const auto kSettings = QStringLiteral("settings");
const auto kPictures = QStringLiteral("pictures");
constexpr qint64 kLargest = 20'000'000;
}  // namespace

SettingsCopy::SettingsCopy(const Services &services, Commands *commands, QObject *parent) : QObject(parent), m_services(services), m_commands(commands) {}

bool SettingsCopy::say(bool fine, const QString &news)
{
    m_news = news;
    m_failed = !fine;
    emit changed();
    return fine;
}

void SettingsCopy::save()
{
    const QString folder = QStandardPaths::writableLocation(QStandardPaths::DocumentsLocation);
    auto *dialog = new QFileDialog(nullptr, tr("Save the settings"), folder + QStringLiteral("/Symbolon settings.json"), tr("Settings of Symbolon (*.json)"));
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    dialog->setAcceptMode(QFileDialog::AcceptSave);
    dialog->setDefaultSuffix(QStringLiteral("json"));
    connect(dialog, &QFileDialog::fileSelected, this, &SettingsCopy::saveTo);
    openDialog(dialog);
}

void SettingsCopy::load()
{
    auto *dialog = new QFileDialog(nullptr, tr("Load the settings"), QStandardPaths::writableLocation(QStandardPaths::DocumentsLocation), tr("Settings of Symbolon (*.json)"));
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    dialog->setFileMode(QFileDialog::ExistingFile);
    connect(dialog, &QFileDialog::fileSelected, this, &SettingsCopy::loadFrom);
    openDialog(dialog);
}

bool SettingsCopy::saveTo(const QString &path)
{
    QJsonObject pictures;
    const QHash<QString, QByteArray> all = m_commands->pictures();
    for (auto it = all.begin(); it != all.end(); ++it)
        pictures[it.key()] = QString::fromLatin1(it.value().toBase64());
    const QJsonObject content{{kWhat, QStringLiteral("settings")}, {QStringLiteral("version"), QCoreApplication::applicationVersion()},
                              {kSettings, m_services.settings->copy()}, {kPictures, pictures}};
    QSaveFile file(path);
    if (!file.open(QIODevice::WriteOnly) || file.write(QJsonDocument(content).toJson()) < 0 || !file.commit())
        return say(false, tr("Nothing was saved. %1").arg(file.errorString()));
    return say(true, tr("Saved as %1").arg(QFileInfo(path).fileName()));
}

bool SettingsCopy::loadFrom(const QString &path)
{
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly))
        return say(false, tr("The file could not be read. %1").arg(file.errorString()));
    const QJsonObject content = file.size() < kLargest ? QJsonDocument::fromJson(file.readAll()).object() : QJsonObject();
    if (content[kWhat].toString() != QLatin1String("settings") || !content[kSettings].isObject())
        return say(false, tr("There are no settings of Symbolon in this file"));
    QHash<QString, QByteArray> pictures;
    const QJsonObject drawn = content[kPictures].toObject();
    for (auto it = drawn.begin(); it != drawn.end(); ++it)
        pictures[it.key()] = QByteArray::fromBase64(it.value().toString().toLatin1());
    m_commands->addPictures(pictures);
    m_services.settings->take(content[kSettings].toObject());
    m_commands->renew();
    return say(true, tr("The settings from %1 are in use").arg(QFileInfo(path).fileName()));
}

}  // namespace symbolon
