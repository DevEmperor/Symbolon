#include "phonecast.h"

#include "notifier.h"
#include "recorder.h"
#include "soundpipe.h"
#include "transfers.h"

#include <QDateTime>
#include <QDir>
#include <QUrl>

namespace symbolon {

namespace {
constexpr int kMostTries = 5;    // in a row, without running for a while in between
constexpr int kSteady = 10'000;  // ms: this long

QString explain(const QString &reason, PhoneCast::Kind kind)
{
    if (reason == QLatin1String("refused"))
        return PhoneCast::tr("Nobody agreed on the phone");
    if (reason == QLatin1String("off"))
        return PhoneCast::tr("This is switched off in the settings of Symbolon on the phone");
    if (reason == QLatin1String("stopped"))
        return PhoneCast::tr("It was stopped on the phone");
    // somebody has gone back out of the app
    if (reason == QLatin1String("closed"))
        return {};
    if (reason == QLatin1String("helper"))
        return PhoneCast::tr("The helper is not running on the phone any more");
    if (reason == QLatin1String("notHere"))
        return PhoneCast::tr("The phone cannot open this app here");
    if (reason == QLatin1String("locked") && kind == PhoneCast::Kind::App)
        return PhoneCast::tr("The phone is locked. Unlock it, or allow windows while it is locked in the settings of Symbolon on the phone.");
    if (reason == QLatin1String("locked"))
        return kind == PhoneCast::Kind::Screen ? PhoneCast::tr("The phone was locked, and Android then ends it") : PhoneCast::tr("The phone was locked");
    if (reason == QLatin1String("background"))
        return PhoneCast::tr("Android did not allow it. Open Symbolon on the phone and try again.");
    if (reason == QLatin1String("busy"))
        return PhoneCast::tr("Another app is using it on the phone");
    if (reason == QLatin1String("missing"))
        return PhoneCast::tr("The phone has no camera");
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
        if (m_running.elapsed() > kSteady)
            m_tries = 0;
        emit ticked();
    });
    m_soon.setSingleShot(true);
    connect(&m_soon, &QTimer::timeout, this, &PhoneCast::goOn);
    m_patience.setSingleShot(true);
    m_patience.setInterval(std::chrono::minutes(2));
    connect(&m_patience, &QTimer::timeout, this, [this] {
        if (!std::exchange(m_waiting, false))
            return;
        if (m_stream) {
            m_tries = kMostTries;
            m_stream->stop();
            return ended(QStringLiteral("lost"));
        }
        m_problem = explain(QStringLiteral("lost"), m_kind);
        emit changed();
    });
    m_meter.setInterval(60);
    connect(&m_meter, &QTimer::timeout, this, [this] {
        m_level = m_pipe && !m_muted ? m_pipe->level() : 0;
        emit heard();
    });
    if (m_kind == Kind::Screen || m_kind == Kind::App)
        connect(m_services.settings, &Settings::changed, this, [this](const QString &key) {
            if (key == QLatin1String("mirrorDark") && m_kind == Kind::Screen)
                change({{QStringLiteral("dark"), m_services.settings->on("mirrorDark")}});
            else if (key == QLatin1String("appSound") && m_kind == Kind::App)
                change({{QStringLiteral("sound"), m_services.settings->on("appSound")}});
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
    if (m_kind == Kind::Microphone)
        return {{QStringLiteral("clear"), m_services.settings->on("microphoneClear")}};
    const QString quality = m_services.settings->text("mirrorQuality");
    const auto of = [this](int size, int rate, int fps) {
        return QVariantMap{{QStringLiteral("size"), size}, {QStringLiteral("rate"), rate}, {QStringLiteral("fps"), fps}, {QStringLiteral("sound"), m_services.settings->on("mirrorSound")},
                           {QStringLiteral("dark"), m_services.settings->on("mirrorDark")}};
    };
    return quality == QLatin1String("light") ? of(1024, 3'000'000, 30) : quality == QLatin1String("sharp") ? of(2560, 20'000'000, 60) : of(1600, 8'000'000, 60);
}

void PhoneCast::start(const QVariantMap &wishes)
{
    if (m_stream || !m_phone->connected())
        return;
    m_wishes = wishes;
    m_tries = 0;
    m_patience.stop();
    begin();
}

void PhoneCast::begin()
{
    m_waiting = m_tries > 0;  // until the phone answers
    m_soon.stop();
    QVariantMap all = usual();
    all.insert(m_wishes);
    QJsonObject request = QJsonObject::fromVariantMap(all);
    request[QStringLiteral("kind")] = m_kind == Kind::Screen ? QStringLiteral("screen") : m_kind == Kind::Camera ? QStringLiteral("camera") : m_kind == Kind::App ? QStringLiteral("app") : QStringLiteral("microphone");
    m_stream = CastStream::open(m_services.channel, m_phone->id(), request);
    m_state = QStringLiteral("asking");
    m_format.clear();
    m_setting.clear();
    if (!m_waiting) {
        m_problem.clear();
        m_paused = false;
        if (m_kind == Kind::Microphone)
            m_muted = false;
    }
    m_stream->seen = isSeen();
    // It speaks from a thread of its own. What it says right before it is let go arrives here afterwards, in spite of disconnect(),
    // and is neither for the next one nor for nobody.
    const auto hear = [this, from = std::weak_ptr(m_stream)](auto signal, auto deed) {
        connect(m_stream.get(), signal, this, [this, from, deed](const auto &...what) {
            if (m_stream && from.lock() == m_stream)
                deed(what...);
        });
    };
    hear(&CastStream::asked, [this] {
        m_waiting = false;
        m_problem.clear();
        emit changed();
    });
    hear(&CastStream::begun, [this] {
        m_state = QStringLiteral("running");
        m_second.start();
        m_running.start();
        m_patience.stop();
        if (m_paused)
            change({{QStringLiteral("pause"), true}});
        emit changed();
    });
    hear(&CastStream::format, [this](const QJsonObject &format) {
        m_format = format.toVariantMap();
        static const bool allowed = !m_services.dryRun || qEnvironmentVariableIsSet("SYMBOLON_TEST_CAMERA");
        if (hasSound() && !m_pipe && allowed)
            m_pipe = std::make_shared<SoundPipe>(m_kind == Kind::Microphone ? SoundPipe::Role::Microphone : SoundPipe::Role::Speakers, m_phone->name());
        listen();
        emit changed();
    });
    hear(&CastStream::state, [this](const QJsonObject &state) {
        m_setting = state.toVariantMap();
        emit settingChanged();
    });
    hear(&CastStream::fresh, [this] {
        const QSize before = m_picture.size();
        m_picture = m_stream->newest();
        ++m_count;
        emit fresh();
        if (before != m_picture.size())
            emit changed();
    });
    hear(&CastStream::over, [this](const QString &reason) { ended(reason); });
    emit changed();
}

// Tells the thread of the connection where sound and pictures go. After this it does not use the former places any more.
void PhoneCast::listen()
{
    const std::scoped_lock lock(m_stream->hooks);
    m_stream->copy = nullptr;
    m_stream->sound = nullptr;
    m_stream->picture = m_state == QLatin1String("running") ? consumer() : nullptr;
    if (m_recorder)
        m_stream->copy = [recorder = m_recorder](Packet what, uint32_t time, View data) { recorder->take(what, time, data); };
    if (m_pipe && !m_muted)
        m_stream->sound = [pipe = m_pipe](View samples, bool stereo) { pipe->write(samples, stereo); };
}

void PhoneCast::stop()
{
    m_soon.stop();
    m_patience.stop();
    if (std::exchange(m_waiting, false)) {
        m_problem.clear();
        emit changed();
    }
    if (!m_stream)
        return;
    m_stream->stop();
    ended({});
}

void PhoneCast::ended(const QString &reason)
{
    if (!m_stream)
        return;
    m_waiting = reason == QLatin1String("lost") && (m_state == QLatin1String("running") || m_tries > 0) && m_tries < kMostTries;
    record(false);
    m_pipe.reset();
    m_state = QStringLiteral("off");
    listen();
    disconnect(m_stream.get(), nullptr, this, nullptr);
    m_stream.reset();
    m_second.stop();
    m_setting.clear();
    emit settingChanged();
    m_problem = m_waiting ? tr("The connection was interrupted. It goes on as soon as the phone is back.") : reason.isEmpty() ? QString() : explain(reason, m_kind);
    m_picture = {};
    m_fps = m_count = 0;
    if (m_waiting) {
        if (!m_patience.isActive())
            m_patience.start();
        // the phone may be back already, or not have been away at all
        m_soon.start(1500);
    }
    emit changed();
}

void PhoneCast::goOn()
{
    if (!m_waiting || m_stream || !m_phone->connected())
        return;
    ++m_tries;
    begin();
}

void PhoneCast::connected()
{
    // What was going on before the phone was away for a moment may not have noticed yet that it is over
    if (m_stream && (m_state == QLatin1String("asking") ? m_tries > 0 : m_stream->silent())) {
        const auto stream = m_stream;
        ended(QStringLiteral("lost"));
        stream->drop();
    }
    if (m_waiting)
        m_soon.start(700);
}

// The microphone was switched on at the phone.
bool PhoneCast::received(const Message &message)
{
    if (m_kind != Kind::Microphone || message.type() != QLatin1String("cast-offer") || message.text("kind") != QLatin1String("microphone"))
        return false;
    if (m_state == QLatin1String("asking"))
        stop();
    start();
    return true;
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

void PhoneCast::watch(bool on)
{
    m_watchers += on ? 1 : -1;
    if (m_stream)
        m_stream->seen = isSeen();
}

void PhoneCast::setMetered(bool on)
{
    if (on == m_metered)
        return;
    m_metered = on;
    on ? m_meter.start() : m_meter.stop();
    emit meteredChanged();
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
                               .actions = {{QStringLiteral("default"), tr("Open")}}, .activated = [path](const QString &, const QString &) { openWithDesktop(QUrl::fromLocalFile(path)); }});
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
                                       .activated = [path](const QString &, const QString &) { openWithDesktop(QUrl::fromLocalFile(path)); }});
        } else {
            m_services.warn(tr("Nothing was recorded"), tr("There was no picture in this time"));
        }
    }
    emit changed();
}

}  // namespace symbolon
