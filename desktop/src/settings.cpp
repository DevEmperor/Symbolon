#include "settings.h"

#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonDocument>
#include <QJsonObject>
#include <QSaveFile>
#include <QStandardPaths>

namespace symbolon {

namespace {
const QVariantHash kDefaults = {
    {QStringLiteral("downloadFolder"), QString()},             // empty: the download folder of the user
    {QStringLiteral("askWhereToSave"), false},
    {QStringLiteral("recentFolders"), QStringList()},          // where files were moved to, the latest first
    {QStringLiteral("openLinks"), true},
    {QStringLiteral("waitFor"), 24},                           // hours that something waits for a phone that is away, -1 for ever, 0 not at all
    {QStringLiteral("quickShare"), false},                     // can be found by phones with Quick Share in the network
    {QStringLiteral("localSend"), false},                      // and by LocalSend
    {QStringLiteral("far"), false},                            // phones may come over the internet, see far.h
    {QStringLiteral("farRelays"), QString()},                  // over these relays, empty for the public ones
    {QStringLiteral("farAsked"), false},                       // the first page has said that there is this way
    {QStringLiteral("farCopies"), false},                      // photos and folders are copied on that way as well
    {QStringLiteral("clipboardToPhone"), true},
    {QStringLiteral("clipboardFromPhone"), true},
    {QStringLiteral("showNotifications"), true},
    {QStringLiteral("quietApps"), QStringList()},              // names of apps on the phone that do not pop up here
    {QStringLiteral("hiddenApps"), QStringList()},             // and those that are not shown here at all
    {QStringLiteral("quietUntil"), 0LL},                       // no pop-ups until then
    {QStringLiteral("quietLocked"), false},                    // and none while the screen is locked
    {QStringLiteral("showLive"), true},                        // things that run on the phone, such as a delivery
    {QStringLiteral("notificationsToPhone"), false},
    {QStringLiteral("notificationsOnlyLocked"), true},
    {QStringLiteral("quietPcApps"), QStringList()},
    {QStringLiteral("seenPcApps"), QStringList()},
    {QStringLiteral("showCalls"), true},
    {QStringLiteral("pauseOnCall"), true},
    {QStringLiteral("phoneMedia"), true},
    {QStringLiteral("lowBattery"), true},
    {QStringLiteral("lowBatteryAt"), 15},
    {QStringLiteral("fullBattery"), false},
    {QStringLiteral("fullBatteryAt"), 80},
    {QStringLiteral("allowBrowsing"), true},
    {QStringLiteral("allowPower"), true},
    {QStringLiteral("allowUnlock"), false},
    {QStringLiteral("allowScreen"), true},                     // a phone still has to be let in here the first time
    {QStringLiteral("allowCamera"), true},                     // the same
    {QStringLiteral("keepAwake"), false},
    {QStringLiteral("showInDolphin"), true},
    {QStringLiteral("dolphinPlaces"), QStringList()},          // phones that have been put into its sidebar
    {QStringLiteral("commands"), QVariantList()},              // the buttons of the deck, see commands.h
    {QStringLiteral("deckPages"), QVariantList{QVariantMap{{QStringLiteral("id"), QStringLiteral("main")}, {QStringLiteral("name"), QStringLiteral("Main")}}}},
    {QStringLiteral("deckOn"), QStringList()},                 // its switches that are on
    {QStringLiteral("rules"), QVariantList()},                 // see rules.h
    // newer versions, see updater.h
    {QStringLiteral("updates"), true},                         // looks for them once a day
    {QStringLiteral("updatesLooked"), 0LL},                    // the last time
    {QStringLiteral("updateTold"), QString()},                 // the newest version the user has heard of
    {QStringLiteral("updatedFrom"), QString()},                // the old version, until the new one has started
    {QStringLiteral("settledAs"), QString()},                  // the version that has written the entries in the menus, see installation.h
    {QStringLiteral("settleAsked"), false},                    // whether it should
    // how it looks
    {QStringLiteral("theme"), QStringLiteral("clay")},         // an id from design/themes.json
    {QStringLiteral("ownTint"), QStringLiteral("204")},        // the colour of the theme "own", from the same file
    {QStringLiteral("appearance"), QStringLiteral("system")},  // or "light", "dark"
    {QStringLiteral("introduced"), false},                     // the page after the first phone has been shown
    {QStringLiteral("trayPanel"), true},                      // a click on the symbol in the tray opens the small panel, not the window
    {QStringLiteral("lessMotion"), false},
    {QStringLiteral("systemFont"), false},
    {QStringLiteral("homeOrder"), QStringList()},              // cards of the first page, as far as the user has moved them
    {QStringLiteral("homeHidden"), QStringList()},
    {QStringLiteral("quickActions"), QStringList()},           // the buttons below the pair, empty for the usual four
    {QStringLiteral("hiddenPages"), QStringList()},           // pages that are not in the sidebar, see Places.qml
    {QStringLiteral("clipHistory"), true},
    {QStringLiteral("clipCount"), 50},
    {QStringLiteral("clipPausedUntil"), qlonglong(0)},         // in milliseconds, -1 = until it goes on by hand
    // the screen of the phone on this PC
    {QStringLiteral("mirrorQuality"), QStringLiteral("balanced")},  // or "light", "sharp"
    {QStringLiteral("mirrorSound"), true},
    // its camera and its microphone
    {QStringLiteral("cameraQuality"), QStringLiteral("fhd")},  // or "hd", "uhd"
    {QStringLiteral("cameraSmooth"), false},                   // sixty pictures a second
    {QStringLiteral("cameraFront"), false},
    {QStringLiteral("cameraFill"), true},                      // no black next to an upright picture
    {QStringLiteral("cameraTurn"), 0},
    {QStringLiteral("cameraMirror"), true},                    // the front camera in the window, not for others
    {QStringLiteral("cameraOffer"), false},                    // other programs can always choose it, and it starts when they do
    {QStringLiteral("microphoneClear"), true},                 // without echo and noise
    {QStringLiteral("pinnedApps"), QStringList()},             // apps of the phone that come first
    {QStringLiteral("appWindows"), QVariantMap()},             // by app: width, height and zoom of its window
    {QStringLiteral("appSound"), true},                        // the phone plays here while an app has a window
    {QStringLiteral("mirrorAbove"), false},                    // the window with its screen stays in front of the others
    {QStringLiteral("mirrorDark"), false},                     // and the screen of the phone itself goes dark meanwhile
    {QStringLiteral("helperByItself"), true},                  // starts the helper again over the Wi-Fi or the cable, see phonehelper.h
    {QStringLiteral("helperHint"), true},                      // says on the page with the apps that there is one
    // its photos
    {QStringLiteral("showNewPhotos"), false},                  // a pop-up for each that is taken
    {QStringLiteral("copyScreenshots"), false},                // to the clipboard of this PC
    {QStringLiteral("backups"), QVariantMap()},                // by phone: on, folder, videos, last
    {QStringLiteral("syncs"), QVariantMap()},                  // by phone, see foldersync.h
    {QStringLiteral("copies"), QVariantMap()},                 // by phone: when its contacts, messages and calls were saved here
};

// What a copy of the settings leaves out: how things stand at the moment, and what belongs to a paired phone or to this installation
const QStringList kOnlyHere = {
    QStringLiteral("quietUntil"), QStringLiteral("clipPausedUntil"), QStringLiteral("deckOn"), QStringLiteral("updatesLooked"), QStringLiteral("updateTold"),
    QStringLiteral("updatedFrom"), QStringLiteral("settledAs"), QStringLiteral("settleAsked"), QStringLiteral("introduced"), QStringLiteral("dolphinPlaces"),
    QStringLiteral("backups"), QStringLiteral("syncs"), QStringLiteral("copies"),
};
}  // namespace

Settings::Settings(const QString &path, QObject *parent) : QQmlPropertyMap(this, parent), m_path(path)
{
    insert(kDefaults);
    QFile file(path);
    if (file.open(QIODevice::ReadOnly)) {
        const QJsonObject saved = QJsonDocument::fromJson(file.readAll()).object();
        for (auto it = kDefaults.begin(); it != kDefaults.end(); ++it) {
            QVariant value = saved.value(it.key()).toVariant();
            if (value.isValid() && value.convert(it.value().metaType()))
                insert(it.key(), value);
        }
    }
    freeze();
    connect(this, &QQmlPropertyMap::valueChanged, this, [this](const QString &key) {
        save();
        emit changed(key);
    });
}

void Settings::set(const QString &key, const QVariant &value)
{
    if (this->value(key) == value)
        return;
    insert(key, value);
    save();
    emit changed(key);
}

void Settings::setListed(const QString &key, const QString &entry, bool listed)
{
    QStringList list = value(key).toStringList();
    list.removeAll(entry);
    if (listed)
        list.append(entry);
    set(key, list);
}

QJsonObject Settings::copy() const
{
    QJsonObject object;
    for (auto it = kDefaults.begin(); it != kDefaults.end(); ++it) {
        if (!kOnlyHere.contains(it.key()) && value(it.key()) != it.value())
            object[it.key()] = QJsonValue::fromVariant(value(it.key()));
    }
    return object;
}

void Settings::take(const QJsonObject &copy)
{
    for (auto it = kDefaults.begin(); it != kDefaults.end(); ++it) {
        if (kOnlyHere.contains(it.key()))
            continue;
        // somebody may have written in the file
        const QJsonValue found = copy.value(it.key());
        QVariant given = found.toVariant();
        const bool fits = found.type() == QJsonValue::fromVariant(it.value()).type() && given.convert(it.value().metaType());
        set(it.key(), fits ? given : it.value());
    }
}

QString Settings::downloadFolder() const
{
    const QString chosen = text("downloadFolder");
    if (!chosen.isEmpty())
        return chosen;
    const QString usual = QStandardPaths::writableLocation(QStandardPaths::DownloadLocation);
    return usual.isEmpty() ? QDir::homePath() : usual;
}

QString Settings::folder() const { return QFileInfo(m_path).absolutePath(); }

void Settings::save() const
{
    QJsonObject object;
    for (auto it = kDefaults.begin(); it != kDefaults.end(); ++it) {
        if (value(it.key()) != it.value())
            object[it.key()] = QJsonValue::fromVariant(value(it.key()));
    }
    QDir().mkpath(folder());
    QSaveFile file(m_path);
    if (file.open(QIODevice::WriteOnly)) {
        file.write(QJsonDocument(object).toJson());
        file.commit();
    }
}

}  // namespace symbolon
