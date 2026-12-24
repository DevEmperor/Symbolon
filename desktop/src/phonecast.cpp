#include "phonecast.h"

#include "notifier.h"
#include "recorder.h"
#include "soundpipe.h"

#include <QDateTime>
#include <QDesktopServices>
#include <QDir>
#include <QUrl>

namespace symbolon {

namespace {
QString explain(const QString &reason, PhoneCast::Kind kind)
{
    if (reason == QLatin1String("refused"))
        return PhoneCast::tr("Nobody agreed on the phone");
    if (reason == QLatin1String("off"))
        return PhoneCast::tr("This is switched off in the settings of Symbolon on the phone");
    if (reason == QLatin1String("stopped"))
        return PhoneCast::tr("It was stopped on the phone");
    if (reason == QLatin1String("locked"))
        return kind == PhoneCast::Kind::Screen ? PhoneCast::tr("The phone was locked, and Android then ends it") : PhoneCast::tr("The phone was locked");
    if (reason == QLatin1String("background"))
        return PhoneCast::tr("Android did not allow it. Open Symbolon on the phone and try again");
    if (reason == QLatin1String("busy"))
        return PhoneCast::tr("Another app is using it on the phone");
    if (reason == QLatin1String("replaced"))
        return PhoneCast::tr("Another PC has taken over");
    if (reason == QLatin1String("lost"))
        return PhoneCast::tr("The connection was interrupted");
    return PhoneCast::tr("It did not work on the phone");
}
}  // namespace

PhoneCast::PhoneCast(Phone *phone, Kind kind) : Feature(phone), m_kind(kind)
{
    m_second.setInterval(1000);
    connect(&m_second, &QTimer::timeout, this, [this] {
        m_fps = std::exchange(m_count, 0);
        emit ticked();
    });
}

PhoneCast::~PhoneCast()
{
    if (m_stream) {
        disconnect(m_stream.get(), nullptr, this, nullptr);
        m_recorder.reset();
        m_pipe.reset();
        listen();
        m_stream->stop();
    }
}

QSize PhoneCast::size() const { return {m_format.value(QStringLiteral("width")).toInt(), m_format.value(QStringLiteral("height")).toInt()}; }

QVariantMap PhoneCast::usual() const
{
    if (m_kind != Kind::Screen)
        return {};
    const QString quality = m_services.settings->text("mirrorQuality");
    const auto of = [this](int size, int rate, int fps) {
        return QVariantMap{{QStringLiteral("size"), size}, {QStringLiteral("rate"), rate}, {QStringLiteral("fps"), fps}, {QStringLiteral("sound"), m_services.settings->on("mirrorSound")}};
    };
    return quality == QLatin1String("light") ? of(1024, 3'000'000, 30) : quality == QLatin1String("sharp") ? of(2560, 20'000'000, 60) : of(1600, 8'000'000, 60);
}

void PhoneCast::start(const QVariantMap &wishes)
{
    if (m_stream || !m_phone->connected())
        return;
    QVariantMap all = usual();
    all.insert(wishes);
    QJsonObject request = QJsonObject::fromVariantMap(all);
    request[QStringLiteral("kind")] = m_kind == Kind::Screen ? QStringLiteral("screen") : m_kind == Kind::Camera ? QStringLiteral("camera") : QStringLiteral("microphone");
    m_stream = CastStream::open(m_services.channel, m_phone->id(), request);
    m_state = QStringLiteral("asking");
    m_problem.clear();
    m_format.clear();
    m_paused = false;
    // what an earlier one still has to say is of no interest any more
    connect(m_stream.get(), &CastStream::begun, this, [this] {
        m_state = QStringLiteral("running");
        m_second.start();
        emit changed();
    });
    connect(m_stream.get(), &CastStream::format, this, [this](const QJsonObject &format) {
        m_format = format.toVariantMap();
        if (hasSound() && !m_pipe && !m_services.dryRun)
            m_pipe = std::make_shared<SoundPipe>(m_kind == Kind::Microphone ? SoundPipe::Role::Microphone : SoundPipe::Role::Speakers, m_phone->name());
        listen();
        emit changed();
    });
    connect(m_stream.get(), &CastStream::fresh, this, [this] {
        const QSize before = m_picture.size();
        m_picture = m_stream->newest();
        ++m_count;
        emit fresh();
        if (before != m_picture.size())
            emit changed();
    });
    connect(m_stream.get(), &CastStream::over, this, &PhoneCast::ended);
    emit changed();
}

// Tells the thread of the connection where sound and pictures go. After this it does not use the former places any more.
void PhoneCast::listen()
{
    const std::scoped_lock lock(m_stream->hooks);
    m_stream->copy = nullptr;
    m_stream->sound = nullptr;
    if (m_recorder)
        m_stream->copy = [recorder = m_recorder](Packet what, uint32_t time, View data) { recorder->take(what, time, data); };
    if (m_pipe && !m_muted)
        m_stream->sound = [pipe = m_pipe](View samples, bool stereo) { pipe->write(samples, stereo); };
}

void PhoneCast::stop()
{
    if (!m_stream)
        return;
    m_stream->stop();
    ended({});
}

void PhoneCast::ended(const QString &reason)
{
    if (!m_stream)
        return;
    record(false);
    m_pipe.reset();
    listen();
    disconnect(m_stream.get(), nullptr, this, nullptr);
    m_stream.reset();
    m_second.stop();
    m_state = QStringLiteral("off");
    m_problem = reason.isEmpty() ? QString() : explain(reason, m_kind);
    m_picture = {};
    m_fps = m_count = 0;
    emit changed();
}

void PhoneCast::disconnected()
{
    // the control connection sometimes ends for a moment while this one goes on, but a question on the phone does not survive that
    if (m_state == QLatin1String("asking"))
        ended(QStringLiteral("lost"));
}

void PhoneCast::change(const QVariantMap &wishes)
{
    if (m_stream)
        m_stream->change(QJsonObject::fromVariantMap(wishes));
}

void PhoneCast::setMuted(bool muted)
{
    if (muted == m_muted)
        return;
    m_muted = muted;
    if (m_stream)
        listen();
    emit changed();
}

void PhoneCast::setPaused(bool paused)
{
    if (paused == m_paused || !m_stream)
        return;
    m_paused = paused;
    change({{QStringLiteral("pause"), paused}});
    emit changed();
}

QString PhoneCast::place(QStandardPaths::StandardLocation location, const QString &ending) const
{
    // tests must not write into the folders of the user
    const QString folder = m_services.dryRun ? m_services.settings->downloadFolder() : QStandardPaths::writableLocation(location) + QStringLiteral("/Symbolon");
    QDir().mkpath(folder);
    const QString name = QStringLiteral("%1/%2 %3").arg(folder, m_phone->name().replace(QLatin1Char('/'), QLatin1Char('-')), QDateTime::currentDateTime().toString(QStringLiteral("yyyy-MM-dd HH-mm-ss")));
    QString path = name + ending;
    for (int n = 2; QFileInfo::exists(path); ++n)
        path = QStringLiteral("%1 (%2)%3").arg(name).arg(n).arg(ending);
    return path;
}

void PhoneCast::capture()
{
    if (m_picture.isNull())
        return;
    const QString path = place(QStandardPaths::PicturesLocation, QStringLiteral(".png"));
    if (!m_picture.save(path)) {
        m_services.warn(tr("The picture was not saved"), path);
        return;
    }
    emit captured(path);
    m_services.notifier->show({.id = QStringLiteral("capture"), .title = tr("Picture saved"), .body = QFileInfo(path).fileName(), .image = m_picture.scaled(512, 512, Qt::KeepAspectRatio, Qt::SmoothTransformation),
                               .actions = {{QStringLiteral("default"), tr("Open")}}, .activated = [path](const QString &, const QString &) { QDesktopServices::openUrl(QUrl::fromLocalFile(path)); }});
}

void PhoneCast::record(bool on)
{
    if (on == recording() || (on && (m_state != QLatin1String("running") || m_format.isEmpty())))
        return;
    if (on) {
        m_recorder = std::make_shared<Recorder>(place(QStandardPaths::MoviesLocation, QStringLiteral(".mp4")));
        const QByteArray format = QJsonDocument(QJsonObject::fromVariantMap(m_format)).toJson(QJsonDocument::Compact);
        m_recorder->take(Packet::Format, 0, {reinterpret_cast<const uint8_t *>(format.constData()), static_cast<size_t>(format.size())});
        m_recordingSince.start();
        listen();
        // a file has to begin with a picture that stands on its own
        m_stream->wantKey();
    } else {
        const auto recorder = std::exchange(m_recorder, nullptr);
        listen();
        recorder->finish();
        if (const QString path = recorder->files().value(0); !path.isEmpty()) {
            emit captured(path);
            m_services.notifier->show({.id = QStringLiteral("recording"), .title = tr("Recording saved"), .body = QFileInfo(path).fileName(), .actions = {{QStringLiteral("default"), tr("Open")}},
                                       .activated = [path](const QString &, const QString &) { QDesktopServices::openUrl(QUrl::fromLocalFile(path)); }});
        } else {
            m_services.warn(tr("Nothing was recorded"), tr("There was no picture in this time"));
        }
    }
    emit changed();
}

}  // namespace symbolon
