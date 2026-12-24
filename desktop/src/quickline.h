// An encrypted connection to a device with Quick Share, for one thread.
//
// Nobody has published how Quick Share works. This follows what the makers of NearDrop have found out and written down
// (github.com/grishka/NearDrop, PROTOCOL.md) and was compared with rquickshare. The names of the messages are the ones in the
// protobuf files of Chromium, and the numbers beside them are their fields.
#pragma once

#include "crypto.h"
#include "protobuf.h"

#include <QElapsedTimer>
#include <QHash>
#include <QString>

#include <functional>

namespace symbolon {

class QuickLine {
public:
    // What comes in. The bytes of a file follow each other, everything else comes whole.
    struct Event {
        enum { Nothing, Piece, Bytes, Cancelled, Bye, Gone } what = Nothing;
        int type = 0;          // if the bytes are a setup frame
        qint64 id = 0;         // of a payload
        qint64 at = 0;
        bool last = false;
        QByteArray data;
    };
    enum SetupType { Introduction = 1, Response = 2, PairedKeyEncryption = 3, PairedKeyResult = 4, Cancel = 6 };
    enum Answer { Accept = 1, Reject = 2, NotEnoughSpace = 3, UnsupportedType = 4, TimedOut = 5 };

    // `stop` is asked again and again while it waits. The line itself belongs to somebody else.
    QuickLine(int line, std::function<bool()> stop);

    // The exchange of keys. The one who calls says who it is, the one who is called gets to know that.
    bool greet(const QByteArray &endpoint, const QByteArray &about, const QString &name);
    bool welcome(QByteArray &about);
    const QString &pin() const { return m_pin; }
    View sharedKey() const { return m_shared; }

    Event next(int ms);
    bool sendSetup(SetupType type, int field = 0, const ProtoWriter &body = {});
    bool sendAnswer(Answer answer);
    // Devices of the same Google account know each other with this. This PC has none, so it only says that it does not know the
    // other one, unless that one has scanned its code: then a signature shows who it is.
    bool sendPairing(const QByteArray &signature = {});
    bool sendResult();
    bool sendBytes(qint64 id, const QByteArray &data);
    bool sendPiece(qint64 id, qint64 total, qint64 at, QByteArrayView data, bool last);
    // Says goodbye and waits until the other side has got everything. False if that is not certain.
    bool finish();

private:
    bool put(const QByteArray &frame);        // as it is
    bool send(const ProtoWriter &frame);      // an OfflineFrame, encrypted
    std::optional<QByteArray> get(int ms);    // as it is
    std::optional<QByteArray> unseal(const QByteArray &frame);
    bool alert(int why);
    bool agree(const KeyPair &own, const ProtoReader &other, const QByteArray &first, const QByteArray &second, bool server);
    bool payload(int kind, qint64 id, qint64 total, qint64 at, QByteArrayView data, bool last);

    const int m_line;
    const std::function<bool()> m_stop;
    QByteArray m_in;
    bool m_over = false;
    Bytes m_shared;
    QString m_pin;
    Bytes m_sealKey, m_signKey, m_openKey, m_checkKey;
    qint32 m_sent = 0;
    qint32 m_received = 0;
    QElapsedTimer m_lastSent;
    QElapsedTimer m_lastHeard;
    QHash<qint64, QByteArray> m_parts;
};

}  // namespace symbolon
