// No pop-ups for a while. What arrives is still shown in the window.
#pragma once

#include <QObject>
#include <QTimer>

namespace symbolon {

class Settings;

class Quiet : public QObject {
    Q_OBJECT
    Q_PROPERTY(bool on READ on NOTIFY changed)
    Q_PROPERTY(QString text READ text NOTIFY changed)  // "until 18:30", empty if nothing is paused

public:
    explicit Quiet(Settings *settings, QObject *parent = nullptr);

    bool on() const;
    QString text() const;
    Q_INVOKABLE void pause(int minutes);   // 0 = until somebody ends it
    Q_INVOKABLE void pauseUntilMorning();  // seven o'clock
    Q_INVOKABLE void resume();

signals:
    void changed();

private:
    qint64 until() const;
    void wait();

    Settings *m_settings;
    QTimer m_timer;
};

}  // namespace symbolon
