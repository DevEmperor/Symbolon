// Links, text and the clipboard, between this PC and all phones.
#pragma once

#include "clipboard.h"
#include "clips.h"
#include "phones.h"

#include <QDateTime>
#include <QElapsedTimer>
#include <QTimer>
#include <QUrl>

namespace symbolon {

class Desktop;

// One that may be opened with a click: no other program starts with it than a browser, a mail program or a map.
bool isLink(const QString &text);

class Share : public QObject {
    Q_OBJECT
public:
    Share(const Services &services, Phones *phones, Desktop *desktop, QObject *parent = nullptr);

    // A link opens on the phone, a phone number goes to its dialer, anything else to its clipboard.
    Q_INVOKABLE void sendText(symbolon::Phone *phone, const QString &text);
    Q_INVOKABLE void sendClipboard(symbolon::Phone *phone);
    // Something out of the history goes to the clipboard of the phone.
    Q_INVOKABLE void sendClip(symbolon::Phone *phone, const QString &id);

    Clips *clips() const { return m_clips.get(); }
    // Whether something that was copied on the other side takes the place of what is here. Both are ages in milliseconds. If the own
    // one is not known (-1), only something fresh does. The app has the same rule.
    static bool newer(qint64 age, qint64 own);
    void copy(const Clipboard::Content &content);
    // A picture that came from a phone, as a file and as a PNG. It does not go back there.
    void copyPicture(const QString &file, const QByteArray &png);

private:
    void clipboardChanged();
    void received(Phone *phone, const Message &message);
    void clipboardArrived(Phone *phone, const Message &message);
    void readClipboard(std::function<void(QJsonObject, QByteArray)> done);

    const Services &m_services;
    Phones *const m_phones;
    Desktop *const m_desktop;
    std::unique_ptr<Clips> m_clips;
    QTimer m_settle;       // some programs set the clipboard several times in a row
    QByteArray m_last;     // hash of what went over the line last, in either direction
    QElapsedTimer m_lastTime;
    bool m_emptied = false;
    QDateTime m_changedAt;  // something was copied on this PC, and nothing has come from a phone since then
    QDateTime m_since;      // when that was copied which is on the clipboard now, on whichever side
    QHash<QString, QDateTime> m_sentAt;  // by phone
};

}  // namespace symbolon
