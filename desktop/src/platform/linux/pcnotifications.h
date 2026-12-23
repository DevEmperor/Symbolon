// Sends the notifications of this PC to the phones. The bus lets a program watch what others show on the desktop.
#pragma once

#include "phones.h"

#include <QElapsedTimer>
#include <QHash>
#include <QImage>

#include <atomic>
#include <thread>

struct DBusConnection;

namespace symbolon {

class PcStatus;

class PcNotifications : public QObject {
    Q_OBJECT
public:
    PcNotifications(const Services &services, Phones *phones, PcStatus *status, QObject *parent = nullptr);
    ~PcNotifications() override;

    struct Note {
        QString app;
        QString icon;    // a name or a path
        QString title;
        QString text;
        QImage image;
        quint32 replaces = 0;  // the number of the one that it changes
    };

private:
    void adjust();  // starts or stops with the setting
    void stop();
    static void watch(PcNotifications *self, DBusConnection *bus);
    void arrived(const Note &note);

    const Services &m_services;
    Phones *const m_phones;
    PcStatus *const m_status;
    DBusConnection *m_bus = nullptr;
    std::thread m_thread;
    std::atomic<bool> m_running = false;
    int m_number = 0;
    QHash<QString, int> m_newest;                       // by program
    QHash<std::pair<QString, quint32>, int> m_numbers;  // by program and the number it has on this PC
    QStringList m_last;  // several in a row with the same words
    QElapsedTimer m_lastTime;
};

}  // namespace symbolon
