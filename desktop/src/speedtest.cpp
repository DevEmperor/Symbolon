#include "speedtest.h"

#include <algorithm>
#include <chrono>
#include <vector>

namespace symbolon {

namespace {
using Clock = std::chrono::steady_clock;
constexpr int kLength = 1500;  // milliseconds in each direction
constexpr qsizetype kPiece = 64 * 1024;  // bytes, and a slow way takes seconds for more
const QString kWhat = QStringLiteral("what");

double since(Clock::time_point start) { return std::chrono::duration<double, std::milli>(Clock::now() - start).count(); }
double megabits(qint64 bytes, double milliseconds) { return milliseconds > 0 ? bytes * 8.0 / 1000 / milliseconds : 0; }

bool say(SecureSocket &socket, const QString &what, QJsonObject more = {})
{
    more[kWhat] = what;
    return socket.writeMessage({more, {}});
}

// Sends for a while, and says when it is over.
bool pour(SecureSocket &socket, int milliseconds)
{
    const Message piece{{{kWhat, QStringLiteral("take")}}, QByteArray(kPiece, 'x')};
    const auto start = Clock::now();
    while (since(start) < milliseconds) {
        if (!socket.writeMessage(piece))
            return false;
    }
    return say(socket, QStringLiteral("over"));
}

// Takes everything until the other one says that it is over.
qint64 drain(SecureSocket &socket, qint64 bytes = 0)
{
    while (const auto message = socket.readMessage()) {
        if (message->text("what") != QLatin1String("take"))
            return bytes;
        bytes += message->blob.size();
    }
    return -1;
}
}  // namespace

Speed measureSpeed(SecureSocket &socket)
{
    Speed speed;
    socket.setTimeout(8);
    std::vector<double> delays;
    for (int i = 0; i < 12; ++i) {
        const auto start = Clock::now();
        if (!say(socket, QStringLiteral("ping")) || !socket.readMessage())
            return speed;
        delays.push_back(since(start));
    }
    // the first ones wake up the radio of the phone
    std::ranges::sort(delays);
    speed.delay = delays[delays.size() / 2];

    auto start = Clock::now();
    if (!pour(socket, kLength))
        return speed;
    const auto taken = socket.readMessage();
    if (!taken)
        return speed;
    speed.sending = megabits(taken->body[QStringLiteral("bytes")].toInteger(), since(start));

    start = Clock::now();
    if (!say(socket, QStringLiteral("give"), {{QStringLiteral("ms"), kLength}}))
        return speed;
    const qint64 bytes = drain(socket);
    if (bytes < 0)
        return speed;
    speed.receiving = megabits(bytes, since(start));
    speed.complete = true;
    return speed;
}

void answerSpeed(SecureSocket &socket)
{
    socket.setTimeout(8);
    while (const auto question = socket.readMessage()) {
        const QString what = question->text("what");
        bool fine = false;
        if (what == QLatin1String("ping")) {
            fine = say(socket, what);
        } else if (what == QLatin1String("take")) {
            const qint64 bytes = drain(socket, question->blob.size());
            fine = bytes >= 0 && say(socket, QStringLiteral("took"), {{QStringLiteral("bytes"), bytes}});
        } else if (what == QLatin1String("give")) {
            fine = pour(socket, std::clamp(question->body[QStringLiteral("ms")].toInt(), 0, 3000));
        }
        if (!fine)
            return;
    }
}

}  // namespace symbolon
