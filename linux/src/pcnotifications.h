// Sends the notifications of this PC to the phones. The bus lets a program watch what others show on the desktop.
#pragma once

#include "phones.h"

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
    QStringList m_last;  // several in a row with the same words
};

}  // namespace symbolon
