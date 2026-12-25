#include "updater.h"

#include "crypto.h"
#include "installation.h"
#include "notifier.h"
#include "settings.h"
#include "transfers.h"

#include <QCoreApplication>
#include <QDateTime>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QNetworkReply>
#include <QRegularExpression>
#include <QVersionNumber>

namespace symbolon {

namespace {
const QString kSource = QStringLiteral("https://github.com/DevEmperor/Symbolon/releases");
#ifdef Q_OS_LINUX
const QString kSystem = QStringLiteral("linux-x86_64");
#else
const QString kSystem;
#endif
constexpr qint64 kDay = 24 * 60 * 60;
constexpr qint64 kMostOfNews = 200'000;
const auto kNote = QStringLiteral("update");
const auto kTold = QStringLiteral("updateTold");

View viewOf(const QByteArray &data) { return {reinterpret_cast<const uint8_t *>(data.constData()), size_t(data.size())}; }
}  // namespace

Updater::Updater(const Services &services, Around around, QObject *parent) : QObject(parent), m_services(services), m_around(std::move(around)), m_source(kSource)
{
    QFile key(QStringLiteral(":/data/release-key.pem"));
    if (key.open(QIODevice::ReadOnly))
        m_key = key.readAll();
    if (services.dryRun) {
        // the tests have releases of their own, and never ask the real ones by themselves
        if (const QString test = qEnvironmentVariable("SYMBOLON_TEST_RELEASES"); !test.isEmpty()) {
            m_source = test;
            QFile file(qEnvironmentVariable("SYMBOLON_TEST_RELEASE_KEY"));
            if (file.open(QIODevice::ReadOnly))
                m_key = file.readAll();
        }
    }
    m_idle.setInterval(2000);
    connect(&m_idle, &QTimer::timeout, this, &Updater::restartWhenIdle);

    // the first start of a new version
    if (const QString before = services.settings->value(QStringLiteral("updatedFrom")).toString(); !before.isEmpty()) {
        services.settings->set(QStringLiteral("updatedFrom"), QString());
        if (newer(QCoreApplication::applicationVersion(), before)) {
            QTimer::singleShot(0, this, [this] {
                Notifier::Note note;
                note.id = kNote;
                note.title = tr("Symbolon %1 is running").arg(QCoreApplication::applicationVersion());
                note.body = tr("The update is complete");
                note.transient = true;
                note.actions = {{QStringLiteral("default"), tr("What is new")}, {QStringLiteral("news"), tr("What is new")}};
                note.activated = [this](const QString &, const QString &) { m_around.showNews(); };
                m_services.notifier->show(note);
            });
        }
    }

    // a PC that sleeps in between does not count the time, so it looks at the clock
    connect(&m_timer, &QTimer::timeout, this, [this, first = true]() mutable {
        m_timer.setInterval(30 * 60 * 1000);
        // one that was found before this start is still there
        const bool known = std::exchange(first, false) && !m_release && newer(m_services.settings->value(kTold).toString(), QCoreApplication::applicationVersion());
        if (m_services.settings->on("updates") && (known || std::abs(QDateTime::currentSecsSinceEpoch() - looked()) >= kDay))
            look(false);
    });
    connect(services.settings, &Settings::changed, this, [this](const QString &key) {
        if (key == QLatin1String("updates") && m_services.settings->on("updates"))
            m_timer.start(m_services.dryRun ? 50 : 3000);
    });
    if (!services.dryRun)
        m_timer.start(60'000);
}

Updater::~Updater() { cancel(); }

QVariantList Updater::history() const
{
    constexpr qsizetype most = 8;
    static const QRegularExpression heading(QStringLiteral("^## (\\S+) \\((.+)\\)$"));
    QFile file(QStringLiteral(":/CHANGELOG.md"));
    if (!file.open(QIODevice::ReadOnly))
        return {};
    QVariantList versions;
    if (m_release && !m_release->notes.isEmpty())
        versions.append(QVariantMap{{QStringLiteral("version"), m_release->version}, {QStringLiteral("notes"), m_release->notes}, {QStringLiteral("offered"), true}});
    QVariantMap version;
    QStringList notes;
    bool ended = false;  // only the first list of each version is meant for this
    const auto keep = [&] {
        if (!notes.isEmpty())
            versions.append(QVariantMap{{QStringLiteral("version"), version[QStringLiteral("version")]}, {QStringLiteral("date"), version[QStringLiteral("date")]}, {QStringLiteral("notes"), notes}, {QStringLiteral("offered"), false}});
        notes.clear();
        ended = false;
    };
    for (const QString &line : QString::fromUtf8(file.readAll()).split(u'\n')) {
        if (const auto found = heading.match(line); found.hasMatch()) {
            keep();
            if (versions.size() >= most)
                break;
            version = {{QStringLiteral("version"), found.captured(1)}, {QStringLiteral("date"), found.captured(2)}};
        } else if (line.startsWith(QLatin1String("- ")) && !ended && !version.isEmpty()) {
            notes += line.sliced(2);
        } else if (!notes.isEmpty()) {
            ended = true;
        }
    }
    keep();
    return versions;
}

bool Updater::able() { return Installation::portable(); }
qint64 Updater::looked() const { return m_services.settings->value(QStringLiteral("updatesLooked")).toLongLong(); }

bool Updater::newer(const QString &version, const QString &than) { return QVersionNumber::fromString(version) > QVersionNumber::fromString(than); }

std::optional<Updater::Release> Updater::read(const QByteArray &file, const QByteArray &key, const QString &system)
{
    const QJsonObject outside = QJsonDocument::fromJson(file).object();
    const QByteArray text = outside[QStringLiteral("signed")].toString().toUtf8();
    const QByteArray signature = QByteArray::fromBase64(outside[QStringLiteral("signature")].toString().toLatin1());
    // the first line keeps a signature from being used for anything else
    const QByteArray whole = "Symbolon release\n" + text;
    if (text.isEmpty() || !verifyRsa(key.toStdString(), viewOf(whole), viewOf(signature)))
        return {};
    const QJsonObject news = QJsonDocument::fromJson(text).object();
    Release release;
    release.version = news[QStringLiteral("version")].toString();
    for (const QJsonValue note : news[QStringLiteral("notes")].toArray())
        release.notes += note.toString();
    const QJsonObject mine = news[QStringLiteral("files")][system].toObject();
    release.file = mine[QStringLiteral("name")].toString();
    release.size = mine[QStringLiteral("size")].toInteger();
    release.sha256 = QByteArray::fromHex(mine[QStringLiteral("sha256")].toString().toLatin1());
    static const QRegularExpression number(QStringLiteral("\\A[0-9]+\\.[0-9]+\\.[0-9]+\\z"));
    static const QRegularExpression name(QStringLiteral("\\A[A-Za-z0-9][A-Za-z0-9._-]*\\z"));
    if (!number.match(release.version).hasMatch() || !name.match(release.file).hasMatch() || release.size <= 0 || release.sha256.size() != 32)
        return {};
    return release;
}

void Updater::set(const QString &state, const QString &problem)
{
    m_state = state;
    m_problem = problem;
    emit changed();
}

QNetworkReply *Updater::get(const QString &path)
{
    QNetworkRequest request{QUrl(m_source + path)};
    request.setHeader(QNetworkRequest::UserAgentHeader, QStringLiteral("Symbolon"));
    request.setTransferTimeout(30'000);
    return m_network.get(request);
}

void Updater::look(bool asked)
{
    if (!m_state.isEmpty() && m_state != QLatin1String("failed"))
        return;
    m_reply = get(QStringLiteral("/latest/download/release.json"));
    m_reply->setProperty("asked", asked);
    connect(m_reply, &QNetworkReply::finished, this, &Updater::arrived);
    connect(m_reply, &QNetworkReply::downloadProgress, m_reply, [reply = m_reply.get()](qint64 there) {
        if (there > kMostOfNews)
            reply->abort();
    });
    set(QStringLiteral("looking"));
}

void Updater::arrived()
{
    QNetworkReply *reply = m_reply;
    if (!reply)
        return;
    reply->deleteLater();
    m_reply = nullptr;
    const bool asked = reply->property("asked").toBool();
    if (reply->error() != QNetworkReply::NoError)
        // on its own, it simply tries again later
        return asked ? set(QStringLiteral("failed"), tr("GitHub could not be reached: %1").arg(reply->errorString())) : set({});
    const std::optional<Release> release = read(reply->readAll(), m_key, kSystem);
    if (!release)
        return asked ? set(QStringLiteral("failed"), tr("The answer was not signed by the developer of Symbolon, so it is ignored")) : set({});
    m_services.settings->set(QStringLiteral("updatesLooked"), QDateTime::currentSecsSinceEpoch());
    m_release.reset();
    if (newer(release->version, QCoreApplication::applicationVersion()))
        m_release = release;
    set({});
    if (!m_release || m_services.settings->value(kTold).toString() == m_release->version)
        return;
    m_services.settings->set(kTold, m_release->version);
    if (!asked)
        tell();
}

void Updater::tell()
{
    Notifier::Note note;
    note.id = kNote;
    note.title = tr("Symbolon %1 is available").arg(m_release->version);
    note.body = tr("Click here to see what is new");
    note.actions = {{QStringLiteral("default"), tr("What is new")}, {QStringLiteral("update"), able() ? tr("Update") : tr("Open the download page")}, {QStringLiteral("later"), tr("Later")}};
    note.activated = [this](const QString &action, const QString &) {
        if (action == QLatin1String("default"))
            m_around.showNews();
        else if (action == QLatin1String("update"))
            able() ? update() : openPage();
    };
    m_services.notifier->show(note);
}

void Updater::update()
{
    if (!m_release || !able() || (!m_state.isEmpty() && m_state != QLatin1String("failed")))
        return;
    m_services.notifier->close(kNote);
    // next to the program, so that it can take its place in one step
    m_file.setFileName(QFileInfo(Installation::program()).path() + QStringLiteral("/.symbolon-update"));
    if (!m_file.open(QIODevice::WriteOnly | QIODevice::Truncate))
        return set(QStringLiteral("failed"), tr("%1 cannot be written: %2").arg(m_file.fileName(), m_file.errorString()));
    m_hash.reset();
    m_progress = 0;
    m_reply = get(QStringLiteral("/download/v%1/%2").arg(m_release->version, m_release->file));
    connect(m_reply, &QNetworkReply::readyRead, this, [this] {
        const QByteArray piece = m_reply->readAll();
        m_hash.addData(piece);
        if (m_file.write(piece) != piece.size() || m_file.pos() > m_release->size)
            return m_reply->abort();
        if (const double now = double(m_file.pos()) / double(m_release->size); now - m_progress > 0.005) {
            m_progress = now;
            emit changed();
        }
    });
    connect(m_reply, &QNetworkReply::finished, this, &Updater::loaded);
    set(QStringLiteral("loading"));
}

void Updater::loaded()
{
    QNetworkReply *reply = m_reply;
    if (!reply)
        return;
    reply->deleteLater();
    m_reply = nullptr;
    QString problem;
    if (m_file.error() != QFileDevice::NoError || !m_file.flush())
        problem = tr("%1 cannot be written: %2").arg(m_file.fileName(), m_file.errorString());
    else if (reply->error() != QNetworkReply::NoError && m_file.pos() <= m_release->size)
        problem = tr("The download was interrupted: %1").arg(reply->errorString());
    else if (m_file.pos() != m_release->size || m_hash.result() != m_release->sha256)
        problem = tr("The download is not the file that the developer of Symbolon has signed, so it was deleted");
    m_file.close();
    if (problem.isEmpty())
        problem = Installation::replace(m_file.fileName(), m_release->version);
    if (!problem.isEmpty()) {
        m_file.remove();
        return set(QStringLiteral("failed"), problem);
    }
    m_services.settings->set(QStringLiteral("updatedFrom"), QCoreApplication::applicationVersion());
    set(QStringLiteral("ready"));
    m_idle.start();
    QTimer::singleShot(0, this, &Updater::restartWhenIdle);
}

void Updater::restartWhenIdle()
{
    if (m_state == QLatin1String("ready") && !m_around.busy())
        restart();
}

void Updater::restart()
{
    if (m_state != QLatin1String("ready"))
        return;
    m_idle.stop();
    m_around.restart();
}

void Updater::cancel()
{
    if (QNetworkReply *reply = m_reply) {
        m_reply = nullptr;
        reply->disconnect(this);
        reply->abort();
        reply->deleteLater();
    }
    if (m_file.isOpen()) {
        m_file.close();
        m_file.remove();
    }
    if (m_state == QLatin1String("loading") || m_state == QLatin1String("looking"))
        set({});
}

void Updater::openPage()
{
    const QUrl page(kSource + (m_release ? QStringLiteral("/tag/v") + m_release->version : QStringLiteral("/latest")));
    if (m_services.dryRun)
        m_services.note(QStringLiteral("open ") + page.toString());
    else
        openWithDesktop(page);
}

}  // namespace symbolon
