// Links, text and the clipboard, between this PC and all phones.
#pragma once

#include "clipboard.h"
#include "phones.h"

#include <QDateTime>
#include <QElapsedTimer>
#include <QTimer>
#include <QUrl>

namespace symbolon {

class Desktop;

class Share : public QObject {
    Q_OBJECT
public:
    Share(const Services &services, Phones *phones, Desktop *desktop, QObject *parent = nullptr);

    // A link opens on the phone, a phone number goes to its dialer, anything else to its clipboard.
    Q_INVOKABLE void sendText(symbolon::Phone *phone, const QString &text);
    Q_INVOKABLE void sendClipboard(symbolon::Phone *phone);

private:
    void clipboardChanged();
    void received(Phone *phone, const Message &message);
    void clipboardArrived(const Message &message);
    void readClipboard(std::function<void(QJsonObject, QByteArray)> done);
    void copy(const Clipboard::Content &content);

    const Services &m_services;
    Phones *const m_phones;
    Desktop *const m_desktop;
    QTimer m_settle;       // some programs set the clipboard several times in a row
    QByteArray m_last;     // hash of what went over the line last, in either direction
    QElapsedTimer m_lastTime;
    bool m_emptied = false;
    QDateTime m_changedAt;
    QHash<QString, QDateTime> m_sentAt;  // by phone
};

}  // namespace symbolon
