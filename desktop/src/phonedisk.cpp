#include "phonedisk.h"

#include <QCoreApplication>
#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QFileInfo>

namespace symbolon {

namespace {
QJsonObject wrong(const QString &reason) { return {{QStringLiteral("ok"), false}, {QStringLiteral("error"), reason}}; }
}  // namespace

PhoneDisk::PhoneDisk(ChannelServer *channel, const Id &phone) : m_channel(channel), m_phone(phone) {}

PhoneDisk::~PhoneDisk() { close(); }

PhoneDisk::Use::~Use()
{
    if (!lease)
        return;
    const std::scoped_lock lock(lease->mutex);
    lease->busy = false;
    lease->wake.notify_all();
}

void PhoneDisk::close()
{
    const std::scoped_lock outer(m_leaseMutex);
    if (!m_lease)
        return;
    {
        const std::scoped_lock lock(m_lease->mutex);
        m_lease->over = true;
        if (m_lease->socket)
            m_lease->socket->shutdown();
        m_lease->wake.notify_all();
    }
    m_lease.reset();
}

QString PhoneDisk::lost()
{
    close();
    return QCoreApplication::translate("Files", "The connection was lost");
}

std::unique_ptr<PhoneDisk::Use> PhoneDisk::open(QString &error)
{
    {
        const std::scoped_lock outer(m_leaseMutex);
        if (m_lease) {
            const std::scoped_lock lock(m_lease->mutex);
            if (m_lease->socket && !m_lease->over) {
                m_lease->busy = true;
                return std::make_unique<Use>(m_lease);
            }
        }
    }
    const auto lease = std::make_shared<Lease>();
    {
        const std::scoped_lock outer(m_leaseMutex);
        m_lease = lease;
    }
    m_channel->openStream(
        m_phone,
        [lease](SecureSocket &socket) {
            std::unique_lock lock(lease->mutex);
            lease->answered = true;
            lease->socket = &socket;
            lease->wake.notify_all();
            lease->wake.wait(lock, [&lease] { return lease->over && !lease->busy; });
            lease->socket = nullptr;
        },
        [lease] {
            const std::scoped_lock lock(lease->mutex);
            lease->answered = true;
            lease->wake.notify_all();
        });
    std::unique_ptr<Use> use;
    {
        std::unique_lock lock(lease->mutex);
        lease->wake.wait_for(lock, std::chrono::seconds(25), [&lease] { return lease->answered || lease->over; });
        if (lease->socket && !lease->over) {
            lease->busy = true;
            use = std::make_unique<Use>(lease);
        }
    }
    if (!use) {
        close();
        error = QCoreApplication::translate("Files", "The phone did not answer");
        return nullptr;
    }
    std::optional<Message> answer;
    if ((*use)->writeMessage({{{QStringLiteral("kind"), QStringLiteral("browse")}}, {}}))
        answer = (*use)->readMessage();
    if (!answer || !answer->body[QStringLiteral("ok")].toBool()) {
        error = lost();
        if (answer)
            error = answer->text("error");
        return nullptr;
    }
    return use;
}

QJsonObject PhoneDisk::ask(const QJsonObject &body, QByteArray *blob)
{
    const std::scoped_lock lock(m_question);
    return question(body, blob);
}

QJsonObject PhoneDisk::question(const QJsonObject &body, QByteArray *blob)
{
    for (int attempt = 0;; ++attempt) {
        QString error;
        const auto socket = open(error);
        if (!socket)
            return wrong(error);
        if ((*socket)->writeMessage({body, {}})) {
            if (const auto answer = (*socket)->readMessage()) {
                if (blob)
                    *blob = answer->blob;
                return answer->body;
            }
        }
        // the line may have died while nobody was asking anything
        error = lost();
        if (attempt > 0)
            return wrong(error);
    }
}

QString PhoneDisk::read(const QString &path, qint64 offset, qint64 length, const std::function<bool(View)> &sink, const std::function<void(qint64)> &begin)
{
    const std::scoped_lock lock(m_question);
    QJsonObject body{{QStringLiteral("op"), QStringLiteral("read")}, {QStringLiteral("path"), path}, {QStringLiteral("offset"), offset}};
    if (length >= 0)
        body[QStringLiteral("length")] = length;
    const QJsonObject answer = question(body, nullptr);
    if (!answer[QStringLiteral("ok")].toBool())
        return answer[QStringLiteral("error")].toString();
    if (begin)
        begin(answer[QStringLiteral("size")].toInteger());
    qint64 left = answer[QStringLiteral("length")].toInteger();
    if (left <= 0)
        return {};
    QString error;
    const auto socket = open(error);
    if (!socket)
        return error;
    while (left > 0) {
        const auto piece = (*socket)->read();
        if (!piece || piece->empty() || !sink(*piece))
            return lost();
        left -= static_cast<qint64>(piece->size());
    }
    return {};
}

QString PhoneDisk::save(const QString &path, const QString &to, qint64 time, const std::function<bool(qint64)> &progress)
{
    QDir().mkpath(QFileInfo(to).path());
    QFile file(to + QStringLiteral(".part"));
    if (!file.open(QIODevice::WriteOnly))
        return QCoreApplication::translate("Transfer", "The folder %1 cannot be written").arg(QFileInfo(to).path());
    bool written = true;
    qint64 size = 0;
    QString error = read(path, 0, -1, [&](View piece) {
        const auto length = static_cast<qint64>(piece.size());
        written = file.write(reinterpret_cast<const char *>(piece.data()), length) == length;
        return written && progress(length);
    }, [&size](qint64 whole) { size = whole; });
    if (!written || !file.flush())
        error = QCoreApplication::translate("Transfer", "There is not enough space on the PC");
    else if (error.isEmpty() && file.size() != size)
        error = lost();
    if (time > 0)
        file.setFileTime(QDateTime::fromMSecsSinceEpoch(time), QFileDevice::FileModificationTime);
    file.close();
    if (error.isEmpty() && !file.rename(to))
        error = QCoreApplication::translate("Transfer", "The folder %1 cannot be written").arg(QFileInfo(to).path());
    if (!error.isEmpty())
        file.remove();
    return error;
}

QString PhoneDisk::write(const QString &path, qint64 size, qint64 time, const std::function<QByteArray()> &source, const QJsonObject &more, QJsonObject *answered)
{
    QJsonObject body{{QStringLiteral("op"), QStringLiteral("write")}, {QStringLiteral("path"), path}, {QStringLiteral("size"), size}, {QStringLiteral("time"), time}};
    for (auto it = more.begin(); it != more.end(); ++it)
        body[it.key()] = it.value();
    const std::scoped_lock lock(m_question);
    QString error;
    const auto socket = open(error);
    if (!socket)
        return error;
    if (!(*socket)->writeMessage({body, {}}))
        return lost();
    for (qint64 left = size; left > 0;) {
        const QByteArray piece = source();
        if (piece.isEmpty() || piece.size() > left || !(*socket)->write({reinterpret_cast<const uint8_t *>(piece.constData()), static_cast<size_t>(piece.size())}))
            return lost();
        left -= piece.size();
    }
    const auto answer = (*socket)->readMessage();
    if (!answer)
        return lost();
    if (answered)
        *answered = answer->body;
    return answer->body[QStringLiteral("ok")].toBool() ? QString() : answer->text("error");
}

}  // namespace symbolon
