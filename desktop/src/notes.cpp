#include "notes.h"

#include "store.h"
#include "texts.h"

#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QRandomGenerator>
#include <QRegularExpression>

#include <algorithm>

namespace symbolon {

namespace {
constexpr qsizetype kMostText = 20'000;
constexpr qsizetype kMostNotes = 1000;
constexpr qint64 kForget = 60LL * 24 * 3600 * 1000;  // a phone that was away for longer brings a deleted note back

const QRegularExpression &tickLine()
{
    static const QRegularExpression line(QStringLiteral("^\\s*[-*]\\s*\\[( |x|X)\\]\\s?(.*)$"));
    return line;
}
}  // namespace

Notes::Notes(Settings *settings, Phones *phones, QObject *parent) : QObject(parent), m_settings(settings), m_phones(phones)
{
    m_soon.setSingleShot(true);
    m_soon.setInterval(800);
    connect(&m_soon, &QTimer::timeout, this, &Notes::save);
    connect(this, &Notes::changed, this, [this] { m_list.forget(); });
    load();
    // everything once, and after that only what changes
    connect(phones, &Phones::connected, this, [this](Phone *phone) { tell(phone, m_notes.keys()); });
    connect(phones, &Phones::received, this, [this](Phone *phone, const Message &message) {
        if (message.type() != QLatin1String("notes"))
            return;
        if (const QStringList news = merge(message.body[QStringLiteral("notes")].toArray()); !news.isEmpty()) {
            m_soon.start();
            tell(nullptr, news, phone);
            emit changed();
        }
    });
}

Notes::~Notes()
{
    if (m_soon.isActive())
        save();
}

QJsonObject Notes::write(const QString &id, const Note &note)
{
    QJsonObject body{{QStringLiteral("id"), id}, {QStringLiteral("time"), note.time}};
    if (note.gone) {
        body[QStringLiteral("gone")] = true;
    } else {
        body[QStringLiteral("text")] = note.text;
        body[QStringLiteral("hue")] = note.hue;
        body[QStringLiteral("pinned")] = note.pinned;
        body[QStringLiteral("made")] = note.made;
    }
    return body;
}

QStringList Notes::merge(const QJsonArray &notes)
{
    QStringList news;
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    for (const QJsonValue value : notes) {
        const QString id = value[QStringLiteral("id")].toString();
        // a clock that runs ahead does not win for ever
        const qint64 time = std::min(value[QStringLiteral("time")].toInteger(), now + 60'000);
        const bool known = m_notes.contains(id);
        if (id.isEmpty() || id.size() > 64 || time <= 0 || (known && m_notes[id].time >= time) || (!known && m_notes.size() >= kMostNotes))
            continue;
        const Note note{value[QStringLiteral("text")].toString().left(kMostText), value[QStringLiteral("hue")].toString().left(16), value[QStringLiteral("pinned")].toBool(),
                        value[QStringLiteral("gone")].toBool(), std::min(value[QStringLiteral("made")].toInteger(time), time), time};
        m_notes[id] = note;
        news += id;
    }
    return news;
}

void Notes::tell(Phone *to, const QStringList &ids, const Phone *except) const
{
    // in parts, a message has a largest size
    for (qsizetype from = 0; from < ids.size(); from += 100) {
        QJsonArray list;
        for (const QString &id : ids.mid(from, 100))
            list.append(write(id, m_notes[id]));
        const QJsonObject body{{QStringLiteral("notes"), list}};
        for (Phone *phone : m_phones->all()) {
            if (phone->connected() && phone != except && (!to || phone == to))
                phone->send(QStringLiteral("notes"), body);
        }
    }
}

void Notes::load()
{
    QFile file(this->file());
    if (file.open(QIODevice::ReadOnly))
        merge(QJsonDocument::fromJson(file.readAll()).array());
    const qint64 old = QDateTime::currentMSecsSinceEpoch() - kForget;
    m_notes.removeIf([old](const auto &entry) { return entry.value().gone && entry.value().time < old; });
}

void Notes::save()
{
    m_soon.stop();
    QJsonArray list;
    for (auto it = m_notes.cbegin(); it != m_notes.cend(); ++it)
        list.append(write(it.key(), it.value()));
    QDir().mkpath(m_settings->folder());
    writePrivate(file(), QJsonDocument(list).toJson(QJsonDocument::Compact));
}

void Notes::change(const QString &id, const std::function<void(Note &)> &how)
{
    Note &note = m_notes[id];
    how(note);
    // later than the last change, whatever the clocks say
    note.time = std::max(QDateTime::currentMSecsSinceEpoch(), note.time + 1);
    m_soon.start();
    tell(nullptr, {id});
    emit changed();
}

QVariantList Notes::list() const { return m_list.get([this] { return describe(); }); }

QVariantList Notes::describe() const
{
    QStringList ids;
    for (auto it = m_notes.cbegin(); it != m_notes.cend(); ++it) {
        if (!it.value().gone)
            ids += it.key();
    }
    std::ranges::sort(ids, [this](const QString &a, const QString &b) {
        const auto first = m_notes.constFind(a), second = m_notes.constFind(b);
        const Note &one = *first;
        const Note &two = *second;
        return one.pinned != two.pinned ? one.pinned : one.made != two.made ? one.made > two.made : a < b;
    });
    QVariantList list;
    for (const QString &id : std::as_const(ids)) {
        const Note note = m_notes[id];
        QVariantList lines;
        for (const QString &line : note.text.split(u'\n')) {
            const auto tick = tickLine().match(line);
            lines.append(QVariantMap{{QStringLiteral("text"), tick.hasMatch() ? tick.captured(2) : line}, {QStringLiteral("check"), tick.hasMatch()},
                                     {QStringLiteral("done"), tick.hasMatch() && tick.captured(1) != QLatin1String(" ")}});
        }
        list.append(QVariantMap{{QStringLiteral("id"), id}, {QStringLiteral("text"), note.text}, {QStringLiteral("hue"), note.hue}, {QStringLiteral("pinned"), note.pinned},
                                {QStringLiteral("when"), timeText(note.time)}, {QStringLiteral("lines"), lines}});
    }
    return list;
}

QString Notes::add(const QString &text, const QString &hue)
{
    if (text.trimmed().isEmpty())
        return {};
    const QString id = QStringLiteral("%1").arg(QRandomGenerator::system()->generate64(), 16, 16, QLatin1Char('0'));
    change(id, [&](Note &note) {
        note.text = text.trimmed().left(kMostText);
        note.hue = hue;
        note.made = QDateTime::currentMSecsSinceEpoch();
    });
    return id;
}

void Notes::write(const QString &id, const QString &text)
{
    if (!m_notes.contains(id) || m_notes[id].text == text)
        return;
    if (text.trimmed().isEmpty())
        return remove(id);
    change(id, [&](Note &note) {
        note.text = text.left(kMostText);
        note.gone = false;
    });
}

void Notes::paint(const QString &id, const QString &hue)
{
    if (m_notes.contains(id) && m_notes[id].hue != hue)
        change(id, [&](Note &note) { note.hue = hue; });
}

void Notes::pin(const QString &id, bool on)
{
    if (m_notes.contains(id))
        change(id, [&](Note &note) { note.pinned = on; });
}

void Notes::tick(const QString &id, int line)
{
    if (!m_notes.contains(id))
        return;
    QStringList lines = m_notes[id].text.split(u'\n');
    if (line < 0 || line >= lines.size() || !tickLine().match(lines[line]).hasMatch())
        return;
    const qsizetype box = lines[line].indexOf(u'[') + 1;
    lines[line][box] = lines[line][box] == u' ' ? u'x' : u' ';
    change(id, [&](Note &note) { note.text = lines.join(u'\n'); });
}

void Notes::remove(const QString &id)
{
    if (!m_notes.contains(id) || m_notes[id].gone)
        return;
    m_removed = id;
    // the text stays here until it is forgotten, for "restore"; the phones only hear that it is gone
    change(id, [](Note &note) { note.gone = true; });
}

void Notes::restore()
{
    if (const QString id = std::exchange(m_removed, {}); m_notes.contains(id) && m_notes[id].gone && !m_notes[id].text.isEmpty())
        change(id, [](Note &note) { note.gone = false; });
}

}  // namespace symbolon
