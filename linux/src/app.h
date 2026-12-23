// The tray icon and the small window: pairing, paired phones, a few switches.
#pragma once

#include "store.h"

#include <QColor>
#include <QObject>
#include <QStringList>
#include <QTimer>
#include <QVariantList>

#include <memory>

class QAction;
class QMenu;
class QQmlApplicationEngine;
class QSystemTrayIcon;

namespace symbolon {

class Desktop;
class Engine;

struct Options {
    QString storePath;
    QString logPath;      // write events to this file instead of moving the real pointer
    quint16 port = 0;
    bool background = false;
    bool acceptAll = false;  // confirm pairings without asking; only together with logPath
};

class App : public QObject {
    Q_OBJECT
    Q_PROPERTY(bool connected READ connected NOTIFY changed)
    Q_PROPERTY(QString phoneName READ phoneName NOTIFY changed)
    Q_PROPERTY(bool pairingOpen READ pairingOpen NOTIFY changed)
    Q_PROPERTY(QString pairingName READ pairingName NOTIFY changed)
    Q_PROPERTY(QString pairingCode READ pairingCode NOTIFY changed)
    Q_PROPERTY(bool pairingAccepted READ pairingAccepted NOTIFY changed)
    Q_PROPERTY(QString pcName READ pcName CONSTANT)
    Q_PROPERTY(QString address READ address NOTIFY changed)
    Q_PROPERTY(QString error READ error NOTIFY changed)
    Q_PROPERTY(bool paused READ paused WRITE setPaused NOTIFY changed)
    Q_PROPERTY(bool autostart READ autostart WRITE setAutostart NOTIFY changed)
    Q_PROPERTY(QVariantList devices READ devices NOTIFY changed)
    Q_PROPERTY(bool dark READ dark NOTIFY paletteChanged)
    Q_PROPERTY(QColor accent READ accent NOTIFY paletteChanged)

public:
    explicit App(Options options, QObject *parent = nullptr);
    ~App() override;

    void begin();

    bool connected() const { return m_connected; }
    QString phoneName() const { return m_phoneName; }
    bool pairingOpen() const { return m_pairingOpen; }
    QString pairingName() const { return m_pairingName; }
    QString pairingCode() const { return m_pairingCode; }
    bool pairingAccepted() const { return m_pairingAccepted; }
    QString pcName() const;
    QString address() const;
    QString error() const { return m_error; }
    bool paused() const { return m_paused; }
    void setPaused(bool paused);
    bool autostart() const;
    void setAutostart(bool on);
    QVariantList devices() const;
    bool dark() const;
    QColor accent() const;

    Q_INVOKABLE void openPairing();
    Q_INVOKABLE void closePairing();
    Q_INVOKABLE void answerPairing(bool accept);
    Q_INVOKABLE void forget(const QString &id);
    Q_INVOKABLE void windowClosed();

    // Pictures of every state of the window, without a visible window (QT_QPA_PLATFORM=offscreen).
    void grabStates(const QString &directory);

public slots:
    void showWindow();

signals:
    void changed();
    void paletteChanged();

protected:
    bool eventFilter(QObject *object, QEvent *event) override;

private:
    void createTray();
    void updateTray();
    void loadWindow();

    Options m_options;
    Store m_store;
    std::unique_ptr<Engine> m_engine;
    std::unique_ptr<Desktop> m_desktop;
    std::unique_ptr<QQmlApplicationEngine> m_window;
    std::unique_ptr<QMenu> m_menu;
    QSystemTrayIcon *m_tray = nullptr;
    QAction *m_statusAction = nullptr;
    QAction *m_pauseAction = nullptr;
    QTimer m_pairingTimeout;

    bool m_connected = false;
    bool m_pairingOpen = false;
    bool m_pairingAccepted = false;
    bool m_paused = false;
    QString m_phoneName;
    QString m_pairingName;
    QString m_pairingCode;
    QString m_error;
};

}  // namespace symbolon
