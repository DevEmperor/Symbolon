// Holds everything together: tray icon, window, pairing, and the features that talk to the phones.
#pragma once

#include "phones.h"
#include "settings.h"
#include "store.h"

#include <QColor>
#include <QElapsedTimer>
#include <QObject>
#include <QPointer>
#include <QTimer>
#include <QVariantList>

#include <atomic>
#include <memory>

class QAction;
class QMenu;
class QQmlApplicationEngine;
class QSystemTrayIcon;

namespace symbolon {

class AppCast;
class Checkup;
class Shortcuts;
class Commands;
class Desktop;
class Dolphin;
class Engine;
class Far;
class Installation;
class Laser;
class Look;
class Notes;
class Notifier;
class PcNotifications;
class PcStatus;
class Quiet;
class Players;
class Power;
class Rules;
class SettingsCopy;
class Share;
class ShellDesks;
class Sound;
class Updater;
class WebShare;
class LocalSend;
class QuickShare;

struct Options {
    QString storePath;
    QString logPath;      // write events to this file instead of moving the real pointer
    quint16 port = 0;
    bool background = false;
    bool again = false;      // it has crashed, and this is the new start
    bool acceptAll = false;  // confirm pairings without asking; only together with logPath
};

class App : public QObject {
    Q_OBJECT
    Q_PROPERTY(QObjectList phones READ phones NOTIFY phonesChanged)
    Q_PROPERTY(symbolon::Phone *current READ current WRITE setCurrent NOTIFY currentChanged)
    Q_PROPERTY(bool steering READ steering NOTIFY changed)
    Q_PROPERTY(bool pairingOpen READ pairingOpen NOTIFY changed)
    Q_PROPERTY(QString pairingName READ pairingName NOTIFY changed)
    Q_PROPERTY(QString pairingCode READ pairingCode NOTIFY changed)
    Q_PROPERTY(bool pairingAccepted READ pairingAccepted NOTIFY changed)
    Q_PROPERTY(QString pairingText READ pairingText NOTIFY changed)
    Q_PROPERTY(QString pcName READ pcName CONSTANT)
    Q_PROPERTY(QString version READ version CONSTANT)
    Q_PROPERTY(QString address READ address NOTIFY changed)
    Q_PROPERTY(bool trayAtTop READ trayAtTop CONSTANT)
    Q_PROPERTY(bool canKeepAbove READ canKeepAbove CONSTANT)
    Q_PROPERTY(QString usualFolder READ usualFolder CONSTANT)
    Q_PROPERTY(bool dolphin READ dolphin CONSTANT)
    Q_PROPERTY(QString error READ error NOTIFY changed)
    Q_PROPERTY(bool paused READ paused WRITE setPaused NOTIFY changed)
    Q_PROPERTY(bool autostart READ autostart WRITE setAutostart NOTIFY changed)
    Q_PROPERTY(QString page READ page WRITE setPage NOTIFY pageChanged)
    Q_PROPERTY(bool dark READ dark NOTIFY paletteChanged)
    Q_PROPERTY(QColor accent READ accent NOTIFY paletteChanged)
    Q_PROPERTY(symbolon::Phone *mirrored READ mirrored NOTIFY mirrorChanged)  // whose screen has a window of its own

public:
    explicit App(Options options, QObject *parent = nullptr);
    ~App() override;

    void begin();

    QObjectList phones() const;
    Phone *current() const { return m_current; }
    void setCurrent(Phone *phone);
    bool steering() const { return m_steering; }
    bool pairingOpen() const { return m_pairingOpen; }
    QString pairingName() const { return m_pairingName; }
    QString pairingCode() const { return m_pairingCode; }
    bool pairingAccepted() const { return m_pairingAccepted; }
    QString pairingText() const;  // of the QR code
    QString pcName() const;
    QString version() const;
    QString address() const;
    QStringList addresses() const;
    QString usualFolder() const;
    bool dolphin() const;  // whether it can show the phone
    QString error() const { return m_error; }
    bool paused() const { return m_paused; }
    void setPaused(bool paused);
    bool autostart() const;
    void setAutostart(bool on);
    QString page() const { return m_page; }
    void setPage(const QString &page);
    bool dark() const;
    QColor accent() const;
    Phone *mirrored() const { return m_mirrored; }
    AppCast *lastApp() const { return m_appWindows.empty() ? nullptr : m_appWindows.back().cast; }  // the window opened last

    Services &services() { return m_services; }
    Phones *phoneList() { return m_phones.get(); }
    Settings *settings() { return m_settings.get(); }
    Share *share() { return m_share.get(); }
    Commands *commands() { return m_commands.get(); }
    Notes *notes() { return m_notes.get(); }
    WebShare *web() { return m_web.get(); }
    LocalSend *localSend() { return m_localSend.get(); }
    QuickShare *quickShare() { return m_quickShare.get(); }

    Q_INVOKABLE void openPairing();
    Q_INVOKABLE void closePairing();
    Q_INVOKABLE void answerPairing(bool accept);
    Q_INVOKABLE void forget(const QString &id);
    // Disconnects a phone until it is connected again by hand, here or after a restart.
    Q_INVOKABLE void setApart(const QString &id, bool apart);
    // What the phone is called on this PC. Empty: as it calls itself.
    Q_INVOKABLE void callPhone(const QString &id, const QString &name);
    Q_INVOKABLE void windowClosed();
    // The screen of the current phone in a window of its own, and back into the main window, or away.
    Q_INVOKABLE void openMirror();
    Q_INVOKABLE void closeMirror(bool back);
    // An app of a phone in a window of its own.
    void openApp(Phone *phone, const QString &id, const QString &name, const QString &icon);
    Q_INVOKABLE void closeApp(QObject *cast);
    // The same by its name or id, as soon as the phone is connected.
    void openAppSoon(Phone *phone, const QString &what);
    // An app in the application menu of this PC.
    Q_INVOKABLE bool inMenu(symbolon::Phone *phone, const QString &app) const;
    Q_INVOKABLE void putInMenu(symbolon::Phone *phone, const QString &app, const QString &name, bool on);
    // In front of all other windows. Not every desktop lets a program do that.
    Q_INVOKABLE void keepAbove(QObject *window, bool on);
    bool canKeepAbove() const;
    // The question that leads to the helper which the phone needs for that.
    Q_INVOKABLE void askForHelper(symbolon::Phone *phone);
    // The small panel next to the tray, or where the mouse has clicked on it.
    Q_INVOKABLE void openPanel(bool atMouse = true);
    Q_INVOKABLE void closePanel();
    bool trayAtTop() const;
    Q_INVOKABLE void copyText(const QString &text);
    // The programs of this PC: maps with id and name.
    Q_INVOKABLE QVariantList programs() const;
    // Types what is on the clipboard of this PC on the phone.
    Q_INVOKABLE void pasteTo(symbolon::Phone *phone);
    Q_INVOKABLE void chooseDownloadFolder();
    // Takes the program out of the menus and away from this PC, and ends it. See installation.h
    Q_INVOKABLE void leave();
    // "Last connected at 14:05", on another day "Last connected on 3 December", with the year if it was another one
    Q_INVOKABLE QString lastSeen(const QString &id) const;
    // Tests only: a picture of the window.
    QString shoot(const QString &page, const QString &file, int width, int height);
    QObject *mainWindow() const;
    QObject *shownPage() const;
    // Tests only: the left button of the mouse in the window. `what` is "press", "move" or "release", or "right" for a click with the other one.
    bool mouse(const QString &what, const QPointF &at);

public slots:
    void showWindow();
    void fetchWindow();   // the user wants it now: also in front of other programs
    void toggleWindow();  // closes it if it is the one in use
    void pickClip();      // the history of the clipboard, where Enter copies and closes the window again
    void showPage(const QString &page);

signals:
    void changed();
    void phonesChanged();
    void currentChanged();
    void pageChanged();
    void paletteChanged();
    void mirrorChanged();
    void helperWanted();

protected:
    bool eventFilter(QObject *object, QEvent *event) override;

private:
    void connectEngine();
    // Runs in the thread of the connection.
    void servePhoneStream(const Id &phone, const Message &request, SecureSocket &socket);
    void settingChanged(const QString &key);
    void renewPairingSecret();
    void greet(Phone *phone);
    void knock();
    void perform(const QString &kind, const QString &value);  // see Commands::Deed
    void createTray();
    void updateTray();
    void updateIcon();
    std::unique_ptr<QQmlApplicationEngine> load(const QString &name, QObject *cast = nullptr);
    void closeAppsOf(const Phone *phone);
    void saveDevices();
    bool occupied() const;
    void restart();

    Options m_options;
    Store m_store;
    Services m_services;
    std::unique_ptr<Settings> m_settings;
    std::unique_ptr<Look> m_look;
    Quiet *m_quiet = nullptr;
    std::unique_ptr<Notifier> m_notifier;
    std::unique_ptr<ShellDesks> m_shells;  // the threads of the connections use them
    std::unique_ptr<ChannelServer> m_channel;
    std::unique_ptr<Phones> m_phones;
    std::unique_ptr<Engine> m_engine;
    std::unique_ptr<Desktop> m_desktop;
    std::unique_ptr<Power> m_power;
    std::unique_ptr<PcStatus> m_pcStatus;
    std::unique_ptr<Share> m_share;
    std::unique_ptr<Notes> m_notes;
    std::unique_ptr<Players> m_players;
    std::unique_ptr<Sound> m_sound;
    std::unique_ptr<PcNotifications> m_pcNotifications;
    std::unique_ptr<Commands> m_commands;
    std::unique_ptr<Rules> m_rules;
    std::unique_ptr<Checkup> m_checkup;
    std::unique_ptr<Far> m_far;
    std::unique_ptr<WebShare> m_web;
    std::unique_ptr<LocalSend> m_localSend;
    std::unique_ptr<QuickShare> m_quickShare;
    std::unique_ptr<Laser> m_laser;
    std::unique_ptr<Dolphin> m_dolphin;
    Installation *m_installation = nullptr;
    Updater *m_updater = nullptr;
    SettingsCopy *m_settingsCopy = nullptr;
    std::mutex m_folderMutex;
    QString m_downloadFolder;  // for the threads that receive files
    std::atomic<bool> m_allowBrowsing = false;
    std::unique_ptr<QQmlApplicationEngine> m_window;
    std::unique_ptr<QQmlApplicationEngine> m_mirrorWindow;
    struct AppWindow {
        Phone *phone;
        AppCast *cast;
        std::unique_ptr<QQmlApplicationEngine> engine;
    };
    std::vector<AppWindow> m_appWindows;
    std::unique_ptr<QQmlApplicationEngine> m_panel;
    QElapsedTimer m_panelClosed;
    QPointer<Phone> m_mirrored;
    std::unique_ptr<QMenu> m_menu;
    QSystemTrayIcon *m_tray = nullptr;
    QAction *m_statusAction = nullptr;
    QAction *m_quietAction = nullptr;
    QAction *m_pauseAction = nullptr;
    QList<QAction *> m_phoneActions;
    QColor m_menuLine;  // the colour in which the icons of the menu are painted
    Shortcuts *m_shortcuts = nullptr;
    QTimer m_pairingTimeout;
    QTimer m_addressTimer;
    QStringList m_shownAddresses;
    QByteArray m_pairingSecret;
    QTimer m_knockTimer;
    QTimer m_leftovers;  // runs after a page or a window is gone, and then gives its memory back to the system

    QPointer<Phone> m_current;
    bool m_steering = false;
    bool m_pairingOpen = false;
    bool m_pairingAccepted = false;
    bool m_paused = false;
    QString m_pairingName;
    QString m_pairingCode;
    QString m_error;
    QString m_page = QStringLiteral("overview");
};

}  // namespace symbolon
