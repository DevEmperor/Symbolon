// The little of HTTP that a page for a browser and the talk with LocalSend need.
#pragma once

#include <QByteArray>
#include <QHash>
#include <QNetworkInterface>
#include <QString>

#include <functional>
#include <optional>

namespace symbolon {

// 0 or less if nothing more comes
using HttpSource = std::function<qint64(char *out, qint64 most)>;

struct HttpHead {
    QByteArray verb;     // of a request
    QString path;
    QString query;
    int status = 0;      // of an answer
    QHash<QByteArray, QByteArray> headers;  // names in small letters
    QByteArray rest;     // what has already come of the body
};

// What stands before the body. Nothing if the other side takes too long or says something else.
std::optional<HttpHead> readHttpHead(const HttpSource &source);

// Hands over the body piece by piece, with a length that was announced or in chunks. False if it broke off, was longer than
// `most`, or `take` did not want any more.
bool readHttpBody(const HttpHead &head, const HttpSource &source, qint64 most, const std::function<bool(QByteArrayView)> &take);
// For short ones.
std::optional<QByteArray> readHttpBody(const HttpHead &head, const HttpSource &source, qint64 most);

QByteArray httpStatus(int status);

// Nobody from outside: the same network, or this PC itself.
bool nearby(const QString &address);
// Where devices can be found by speaking to all of them at once. `onlyHere` (tests) is this PC alone.
QList<QNetworkInterface> networksAround(bool onlyHere);

}  // namespace symbolon
