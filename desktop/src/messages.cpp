#include "messages.h"

#include "dialogs.h"
#include "texts.h"

#include <QBuffer>
#include <QClipboard>
#include <QDateTime>
#include <QFile>
#include <QFileInfo>
#include <QGuiApplication>
#include <QImageReader>
#include <QJsonArray>
#include <QLocale>
#include <QMimeData>
#include <QMimeDatabase>
#include <QPainter>
#include <QStandardPaths>

#include <algorithm>
#include <utility>

namespace symbolon {

namespace {
QString digits(const QString &number)
{
    QString result;
    for (const QChar c : number) {
        if (c.isDigit())
            result += c;
    }
    return result;
}

// The same person with and without the code of the country.
bool sameNumber(const QString &a, const QString &b)
{
    const QString left = digits(a);
    const QString right = digits(b);
    if (left.size() < 7 || right.size() < 7)
        return left == right && a.trimmed().compare(b.trimmed(), Qt::CaseInsensitive) == 0;
    return left.right(8) == right.right(8);
}

constexpr int kMostFiles = 10;
// Sharper than any network carries. The phone makes them as small as its own network wants them
constexpr int kLongestEdge = 2560;
constexpr int kUsualLimit = 300 * 1024;
}  // namespace

Messages::Messages(Phone *phone) : Feature(phone)
{
    connect(this, &Messages::threadChanged, this, &Messages::simChanged);
    connect(this, &Messages::messagesChanged, this, &Messages::simChanged);
    connect(phone, &Phone::changed, this, &Messages::simChanged);
    connect(this, &Messages::threadChanged, this, &Messages::attachedChanged);
    connect(this, &Messages::attachedChanged, this, &Messages::togetherChanged);
    connect(this, &Messages::messagesChanged, this, &Messages::togetherChanged);
    connect(qGuiApp, &QGuiApplication::focusWindowChanged, this, [this](const QWindow *window) {
        if (window && countUnread())
            emit threadsChanged();
    });
}

void Messages::watch(bool on)
{
    m_watched = on;
    if (on)
        connected();
}

void Messages::connected()
{
    if (!m_watched)
        return;
    send(QStringLiteral("sms-threads"));
    if (m_thread > 0)
        send(QStringLiteral("sms-messages"), {{QStringLiteral("thread"), m_thread}});
    // the ones that were still on their way when the connection was lost
    for (auto it = m_pictures.cbegin(); it != m_pictures.cend(); ++it) {
        if (it.value().toString().isEmpty())
            send(QStringLiteral("sms-picture"), {{QStringLiteral("part"), it.key().toLongLong()}});
    }
}

void Messages::disconnected()
{
    m_loadingOlder = false;
    if (m_sending) {
        m_sending = false;
        m_error = tr("The connection was lost. The phone may have sent the message all the same.");
        giveBack();
        emit sendingChanged();
    }
}

void Messages::show(qint64 thread, const QString &name, const QStringList &to)
{
    m_thread = thread;
    m_name = name;
    m_to = to;
    m_messages.clear();
    m_pictures.clear();
    m_more = false;
    m_loadingOlder = false;
    m_error.clear();
    emit threadChanged();
    emit draftChanged();
    emit messagesChanged();
    emit picturesChanged();
    emit sendingChanged();
    if (countUnread())
        emit threadsChanged();
    if (thread > 0)
        send(QStringLiteral("sms-messages"), {{QStringLiteral("thread"), thread}});
}

bool Messages::countUnread()
{
    bool changed = false;
    for (QVariant &value : m_threads) {
        QVariantMap entry = value.toMap();
        const qint64 id = entry[QStringLiteral("id")].toLongLong();
        const qint64 latest = entry[QStringLiteral("latest")].toLongLong();
        if (m_watched && id == m_thread && QGuiApplication::focusWindow())
            m_seen[id] = latest;
        const bool unread = entry[QStringLiteral("unreadThere")].toBool() && m_seen.value(id) < latest;
        if (entry[QStringLiteral("unread")].toBool() == unread)
            continue;
        entry[QStringLiteral("unread")] = unread;
        value = entry;
        changed = true;
    }
    return changed;
}

void Messages::open(double thread)
{
    for (const QVariant &value : std::as_const(m_threads)) {
        const QVariantMap entry = value.toMap();
        if (entry[QStringLiteral("id")].toDouble() == thread)
            return show(static_cast<qint64>(thread), entry[QStringLiteral("name")].toString(), entry[QStringLiteral("to")].toStringList());
    }
}

void Messages::close() { show(0, {}, {}); }

QVariantMap Messages::threadWith(const QStringList &numbers) const
{
    for (const QVariant &value : m_threads) {
        const QVariantMap entry = value.toMap();
        const QStringList to = entry[QStringLiteral("to")].toStringList();
        if (to.size() == numbers.size() && std::ranges::all_of(numbers, [&to](const QString &number) { return std::ranges::any_of(to, [&number](const QString &other) { return sameNumber(number, other); }); }))
            return entry;
    }
    return {};
}

void Messages::write(const QString &number, const QString &name)
{
    if (const QVariantMap known = threadWith({number}); !known.isEmpty())
        open(known[QStringLiteral("id")].toDouble());
    else
        show(-1, name.isEmpty() ? number : name, {number});
}

void Messages::addPerson(const QString &number, const QString &name)
{
    if (m_to.isEmpty() || std::ranges::any_of(m_to, [&number](const QString &other) { return sameNumber(number, other); }))
        return;
    // what has been prepared goes along
    const QString before = key();
    const QString written = m_drafts.take(before);
    const QList<Attachment> files = m_attached.take(before);
    const QStringList everybody = m_to + QStringList{number};
    if (const QVariantMap known = threadWith(everybody); !known.isEmpty())
        open(known[QStringLiteral("id")].toDouble());
    else
        show(-1, m_name + QStringLiteral(", ") + (name.isEmpty() ? number : name), everybody);
    if (!files.isEmpty()) {
        m_attached[key()] += files;
        emit attachedChanged();
    }
    if (!written.isEmpty())
        setDraft(written);
}

// --- what goes out with the text ------------------------------------------------------------------------------

QVariantList Messages::attached() const
{
    QVariantList list;
    for (const Attachment &file : m_attached.value(key()))
        list.append(QVariantMap{{QStringLiteral("id"), file.id}, {QStringLiteral("name"), file.name}, {QStringLiteral("kind"), file.kind}, {QStringLiteral("thumb"), file.thumb}});
    return list;
}

bool Messages::together() const
{
    if (const auto chosen = m_together.constFind(key()); chosen != m_together.cend())
        return *chosen;
    for (const QVariant &message : m_messages) {
        const QVariantMap entry = message.toMap();
        if (entry[QStringLiteral("mine")].toBool())
            return entry[QStringLiteral("id")].toString().startsWith(u'm');
    }
    return false;
}

void Messages::setTogether(bool on)
{
    m_together[key()] = on;
    emit togetherChanged();
}

void Messages::problem(const QString &text)
{
    m_error = text;
    emit sendingChanged();
}

bool Messages::cannotAttach()
{
    if (m_to.isEmpty())
        return true;
    if (m_phone->sims().value(QStringLiteral("mms"), kUsualLimit).toInt() == 0) {
        problem(tr("This phone cannot send picture messages"));
        return true;
    }
    if (m_attached.value(key()).size() >= kMostFiles) {
        problem(tr("A message cannot hold more than %1 files").arg(kMostFiles));
        return true;
    }
    return false;
}

void Messages::add(const QString &name, const QString &kind, const QByteArray &data, const QImage &picture)
{
    QString thumb;
    if (!picture.isNull()) {
        QByteArray small;
        QBuffer buffer(&small);
        buffer.open(QIODevice::WriteOnly);
        picture.scaled(160, 160, Qt::KeepAspectRatioByExpanding, Qt::SmoothTransformation).save(&buffer, "PNG");
        thumb = dataUrl(small);
    }
    m_attached[key()].append({QString::number(m_nextId++), name, kind, thumb, data});
    m_error.clear();
    emit sendingChanged();
    emit attachedChanged();
}

namespace {
// Without what a camera has written into the file, such as the place
QByteArray jpegOf(QImage picture)
{
    if (std::max(picture.width(), picture.height()) > kLongestEdge)
        picture = picture.scaled(kLongestEdge, kLongestEdge, Qt::KeepAspectRatio, Qt::SmoothTransformation);
    if (picture.hasAlphaChannel()) {
        QImage flat(picture.size(), QImage::Format_RGB32);
        flat.fill(Qt::white);
        QPainter(&flat).drawImage(0, 0, picture);
        picture = flat;
    }
    QByteArray data;
    QBuffer buffer(&data);
    buffer.open(QIODevice::WriteOnly);
    picture.save(&buffer, "JPEG", 90);
    return data;
}
}  // namespace

void Messages::attach(const QList<QUrl> &files)
{
    const int limit = m_phone->sims().value(QStringLiteral("mms"), kUsualLimit).toInt();
    for (const QUrl &url : files) {
        if (cannotAttach())
            return;
        const QString path = url.toLocalFile();
        const QString name = QFileInfo(path).fileName();
        QString kind = QMimeDatabase().mimeTypeForFile(path).name();
        const bool still = kind.startsWith(QLatin1String("image/")) && kind != QLatin1String("image/gif");
        QImageReader reader(path);
        reader.setAutoTransform(true);
        if (still) {
            if (const QSize size = reader.size(); size.isValid() && std::max(size.width(), size.height()) > kLongestEdge)
                reader.setScaledSize(size.scaled(kLongestEdge, kLongestEdge, Qt::KeepAspectRatio));
            const QImage picture = reader.read();
            if (picture.isNull())
                problem(tr("“%1” cannot be read").arg(name));
            else
                add(QFileInfo(path).completeBaseName() + QStringLiteral(".jpg"), QStringLiteral("image/jpeg"), jpegOf(picture), picture);
            continue;
        }
        if (kind == QLatin1String("text/vcard"))
            kind = QStringLiteral("text/x-vCard");
        QFile file(path);
        if (!kind.startsWith(QLatin1String("image/")) && !kind.startsWith(QLatin1String("video/")) && !kind.startsWith(QLatin1String("audio/")) && kind != QLatin1String("text/x-vCard"))
            problem(tr("A message can hold pictures, videos, sound and contacts, but not “%1”").arg(name));
        else if (file.size() > limit)
            problem(tr("“%1” is too large, a message holds %2 KB").arg(name).arg(limit / 1024));
        else if (!file.open(QIODevice::ReadOnly))
            problem(tr("“%1” cannot be read").arg(name));
        else
            add(name, kind, file.readAll(), kind == QLatin1String("image/gif") ? reader.read() : QImage());
    }
}

void Messages::chooseFiles()
{
    if (cannotAttach())
        return;
    auto *dialog = new QFileDialog(nullptr, tr("Add to the message"), QStandardPaths::writableLocation(QStandardPaths::PicturesLocation));
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    dialog->setFileMode(QFileDialog::ExistingFiles);
    connect(dialog, &QFileDialog::accepted, this, [this, dialog] { attach(dialog->selectedUrls()); });
    openDialog(dialog);
}

bool Messages::paste()
{
    const QMimeData *content = QGuiApplication::clipboard()->mimeData();
    if (!content)
        return false;
    if (const QList<QUrl> urls = content->urls(); !urls.isEmpty() && std::ranges::all_of(urls, &QUrl::isLocalFile)) {
        attach(urls);
        return true;
    }
    const QImage picture = content->hasText() ? QImage() : content->imageData().value<QImage>();
    if (picture.isNull())
        return false;
    if (!cannotAttach())
        add(tr("Picture") + QStringLiteral(".jpg"), QStringLiteral("image/jpeg"), jpegOf(picture), picture);
    return true;
}

void Messages::detach(const QString &id)
{
    m_attached[key()].removeIf([&id](const Attachment &file) { return file.id == id; });
    emit attachedChanged();
}

void Messages::save(double part) { send(QStringLiteral("sms-save"), {{QStringLiteral("part"), static_cast<qint64>(part)}}); }

void Messages::loadOlder()
{
    if (!m_more || m_loadingOlder || m_messages.isEmpty())
        return;
    m_loadingOlder = true;
    send(QStringLiteral("sms-messages"), {{QStringLiteral("thread"), m_thread}, {QStringLiteral("before"), m_messages.last().toMap()[QStringLiteral("time")].toLongLong()}});
}

void Messages::wantPicture(double part)
{
    const QString key = QString::number(static_cast<qint64>(part));
    if (m_pictures.contains(key))
        return;
    m_pictures[key] = QString();
    send(QStringLiteral("sms-picture"), {{QStringLiteral("part"), static_cast<qint64>(part)}});
}

void Messages::searchContacts(const QString &text) { send(QStringLiteral("contacts"), {{QStringLiteral("query"), text}}); }

void Messages::sendText(const QString &text)
{
    const QList<Attachment> files = m_attached.value(key());
    if ((text.trimmed().isEmpty() && files.isEmpty()) || m_to.isEmpty() || m_sending)
        return;
    m_sending = m_phone->connected();
    m_error = m_sending ? QString() : tr("The phone is not connected");
    emit sendingChanged();
    if (!m_sending)
        return;
    QJsonArray parts;
    for (const Attachment &file : files) {
        send(QStringLiteral("sms-part"), {{QStringLiteral("id"), file.id}, {QStringLiteral("name"), file.name}, {QStringLiteral("kind"), file.kind}}, file.data);
        parts.append(file.id);
    }
    send(QStringLiteral("sms-send"), {{QStringLiteral("to"), QJsonArray::fromStringList(m_to)}, {QStringLiteral("text"), text}, {QStringLiteral("sim"), sim()},
                                      {QStringLiteral("parts"), parts}, {QStringLiteral("group"), mms()}});
    m_sentTo = key();
    m_sentText = text;
    m_sentFiles = files;
    m_attached.remove(key());
    emit attachedChanged();
    setDraft({});
}

void Messages::setDraft(const QString &text)
{
    if (text == draft() || m_to.isEmpty())
        return;
    if (text.isEmpty())
        m_drafts.remove(m_to.join(u';'));
    else
        m_drafts[m_to.join(u';')] = text;
    emit draftChanged();
}

int Messages::sim() const
{
    const QVariantMap all = m_phone->sims();
    const QVariantList cards = all[QStringLiteral("sims")].toList();
    const auto there = [&cards](int sim) { return std::ranges::any_of(cards, [sim](const QVariant &card) { return card.toMap()[QStringLiteral("id")].toInt() == sim; }); };
    if (const int chosen = m_sims.value(m_to.join(u';'), -1); there(chosen))
        return chosen;
    for (const QVariant &message : m_messages) {
        if (const int sim = message.toMap().value(QStringLiteral("sim"), -1).toInt(); there(sim))
            return sim;
    }
    return all.value(QStringLiteral("sms"), -1).toInt();
}

void Messages::setSim(int sim)
{
    if (m_to.isEmpty())
        return;
    m_sims[m_to.join(u';')] = sim;
    emit simChanged();
}

void Messages::giveBack()
{
    QString &draft = m_drafts[m_sentTo];
    draft = draft.isEmpty() || m_sentText.isEmpty() ? m_sentText + draft : m_sentText + u'\n' + draft;
    if (!m_sentFiles.isEmpty())
        m_attached[m_sentTo] = std::exchange(m_sentFiles, {}) + m_attached.value(m_sentTo);
    emit attachedChanged();
    emit draftChanged();
}

bool Messages::received(const Message &message)
{
    const QString type = message.type();
    if (type == QLatin1String("sms-threads")) {
        m_threads.clear();
        for (const QJsonValue value : message.body[QStringLiteral("threads")].toArray()) {
            QVariantMap entry = value.toObject().toVariantMap();
            entry[QStringLiteral("time")] = timeText(value[QStringLiteral("time")].toInteger());
            entry[QStringLiteral("latest")] = value[QStringLiteral("time")].toInteger();
            entry[QStringLiteral("unreadThere")] = entry.value(QStringLiteral("unread"));
            m_threads.append(entry);
        }
        countUnread();
        m_loaded = true;
        emit threadsChanged();
        // the new conversation has got its number
        if (m_thread == -1 && !m_to.isEmpty()) {
            if (const QVariantMap known = threadWith(m_to); !known.isEmpty()) {
                const QString before = key();
                const QString written = draft();
                const QList<Attachment> files = m_attached.take(before);
                setDraft({});
                open(known[QStringLiteral("id")].toDouble());
                // the phone may write the numbers in another way
                if (m_sentTo == before)
                    m_sentTo = key();
                if (const auto chosen = m_together.constFind(before); chosen != m_together.cend())
                    m_together[key()] = bool(*chosen);
                if (!files.isEmpty())
                    m_attached[key()] = files;
                emit attachedChanged();
                if (!written.isEmpty())
                    setDraft(written);
            }
        }
    } else if (type == QLatin1String("sms-messages")) {
        messagesArrived(message);
    } else if (type == QLatin1String("sms-picture")) {
        m_pictures[QString::number(message.body[QStringLiteral("part")].toInteger())] = dataUrl(message.blob);
        emit picturesChanged();
    } else if (type == QLatin1String("sms-changed")) {
        connected();
    } else if (type == QLatin1String("sms-sent")) {
        m_sending = false;
        const bool ok = message.body[QStringLiteral("ok")].toBool();
        m_error = ok ? QString() : message.text("error");
        if (!ok)
            giveBack();
        m_sentFiles.clear();
        emit sendingChanged();
    } else if (type == QLatin1String("contacts")) {
        m_contacts = message.body[QStringLiteral("contacts")].toArray().toVariantList();
        emit contactsChanged();
    } else {
        return false;
    }
    return true;
}

void Messages::messagesArrived(const Message &message)
{
    if (message.body[QStringLiteral("thread")].toInteger() != m_thread)
        return;
    QVariantList list;
    for (const QJsonValue value : message.body[QStringLiteral("messages")].toArray()) {
        QVariantMap entry = value.toObject().toVariantMap();
        const qint64 time = value[QStringLiteral("time")].toInteger();
        const QDateTime when = QDateTime::fromMSecsSinceEpoch(time);
        entry[QStringLiteral("time")] = time;
        entry[QStringLiteral("clock")] = QLocale().toString(when.time(), QLocale::ShortFormat);
        entry[QStringLiteral("day")] = when.date() == QDate::currentDate() ? tr("Today") : timeText(time);
        list.prepend(entry);
    }
    const bool more = message.body[QStringLiteral("more")].toBool();
    if (message.body[QStringLiteral("older")].toBool()) {
        m_loadingOlder = false;
        m_messages += list;
        m_more = more;
    } else if (!m_messages.isEmpty() && !list.isEmpty()) {
        // a fresh first page; older ones that have been loaded stay
        const qint64 oldest = list.last().toMap()[QStringLiteral("time")].toLongLong();
        QVariantList rest;
        for (const QVariant &old : std::as_const(m_messages)) {
            if (old.toMap()[QStringLiteral("time")].toLongLong() < oldest)
                rest.append(old);
        }
        if (rest.isEmpty())
            m_more = more;
        m_messages = list + rest;
    } else {
        m_messages = list;
        m_more = more;
    }
    emit messagesChanged();
}

}  // namespace symbolon
