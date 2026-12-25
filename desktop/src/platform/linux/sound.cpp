#include "sound.h"

#include <QBuffer>
#include <QDBusConnection>
#include <QDBusMessage>
#include <QIcon>
#include <QJsonArray>
#include <QPixmap>
#include <QProcess>

#include <pulse/pulseaudio.h>

namespace symbolon {

namespace {
// Holds the lock of the sound thread.
struct Locked {
    explicit Locked(pa_threaded_mainloop *loop) : m_loop(loop) { pa_threaded_mainloop_lock(loop); }
    ~Locked() { pa_threaded_mainloop_unlock(m_loop); }
    pa_threaded_mainloop *const m_loop;
};

void done(pa_operation *operation)
{
    if (operation)
        pa_operation_unref(operation);
}

// The sign on the screen that also comes with the volume keys of a keyboard. Only KDE lets others show it.
void showVolume(int percent)
{
    QDBusMessage show = QDBusMessage::createMethodCall(QStringLiteral("org.kde.plasmashell"), QStringLiteral("/org/kde/osdService"),
                                                       QStringLiteral("org.kde.osdService"), QStringLiteral("volumeChanged"));
    show << percent;
    show.setAutoStartService(false);
    QDBusConnection::sessionBus().call(show, QDBus::NoBlock);
}

int percent(pa_volume_t volume) { return static_cast<int>((static_cast<uint64_t>(volume) * 100 + PA_VOLUME_NORM / 2) / PA_VOLUME_NORM); }

// Travels through the questions, one after the other, until everything is known.
struct Survey {
    Sound *sound;
    std::shared_ptr<Sound::State> state = std::make_shared<Sound::State>();
    std::function<void(std::shared_ptr<Sound::State>)> finished;
};

void addProgram(QList<Sound::Program> &programs, const pa_sink_input_info &stream)
{
    const auto said = [&stream](const char *key) { return QString::fromUtf8(pa_proplist_gets(stream.proplist, key)); };
    // the short sounds of the desktop are no program
    if (!stream.has_volume || said(PA_PROP_MEDIA_ROLE) == QLatin1String("event"))
        return;
    const QString binary = said(PA_PROP_APPLICATION_PROCESS_BINARY);
    QString name = said(PA_PROP_APPLICATION_NAME);
    if (name.isEmpty())
        name = binary.isEmpty() ? QString::fromUtf8(stream.name) : binary;
    if (name.isEmpty())
        return;
    const int volume = percent(pa_cvolume_max(&stream.volume));
    const auto known = std::ranges::find(programs, name, &Sound::Program::id);
    if (known != programs.end()) {
        known->volume = std::max(known->volume, volume);
        known->muted = known->muted && stream.mute != 0;
        known->streams.append({stream.index, stream.volume.channels});
        return;
    }
    QString icon = said(PA_PROP_APPLICATION_ICON_NAME);
    if (icon.isEmpty())
        icon = binary.isEmpty() ? name.toLower() : binary;
    programs.append({name, name.left(1).toUpper() + name.mid(1), icon, volume, stream.mute != 0, {{stream.index, stream.volume.channels}}});
}
}  // namespace

Sound::Sound(const Services &services, Phones *phones, QObject *parent) : QObject(parent), m_services(services), m_phones(phones)
{
    connect(phones, &Phones::connected, this, [this](Phone *phone) {
        if (m_known)
            tell(phone);
        else
            start();
    });
    connect(phones, &Phones::disconnected, this, [this](const Phone *phone) {
        m_shown.remove(phone->hexId());
        if (!m_phones->anyConnected())
            stop();
    });
    connect(phones, &Phones::received, this, [this](Phone *, const Message &message) {
        if (message.type() == QLatin1String("set-volume") || message.type() == QLatin1String("set-microphone"))
            set(message);
    });
}

Sound::~Sound() { stop(); }

void Sound::mute()
{
    if (m_services.dryRun)
        return m_services.note(QStringLiteral("mute"));
    // also works while no phone is there and nobody talks to the sound server
    if (!QProcess::startDetached(QStringLiteral("pactl"), {QStringLiteral("set-sink-mute"), QStringLiteral("@DEFAULT_SINK@"), QStringLiteral("1")}))
        QProcess::startDetached(QStringLiteral("wpctl"), {QStringLiteral("set-mute"), QStringLiteral("@DEFAULT_AUDIO_SINK@"), QStringLiteral("1")});
}

void Sound::start()
{
    if (m_loop)
        return;
    if (m_services.dryRun) {
        // the tests have loudspeakers of their own
        auto state = std::make_shared<State>();
        state->outputs = {{QStringLiteral("speakers"), QStringLiteral("Built-in speakers"), 40, false, 2}, {QStringLiteral("headphones"), QStringLiteral("Headphones"), 75, true, 2}};
        state->programs = {{QStringLiteral("Firefox"), QStringLiteral("Firefox"), QStringLiteral("firefox"), 100, false, {}}, {QStringLiteral("spotify"), QStringLiteral("Spotify"), QStringLiteral("spotify"), 60, false, {}}};
        state->chosen = QStringLiteral("speakers");
        state->microphone = QStringLiteral("microphone");
        state->microphoneMuted = 0;
        return deliver(state);
    }
    m_loop = pa_threaded_mainloop_new();
    m_context = pa_context_new(pa_threaded_mainloop_get_api(m_loop), "Symbolon");
    pa_context_set_state_callback(
        m_context,
        [](pa_context *context, void *self) {
            const auto state = pa_context_get_state(context);
            if (state == PA_CONTEXT_READY) {
                pa_context_set_subscribe_callback(context, [](pa_context *, pa_subscription_event_type_t, uint32_t, void *sound) { static_cast<Sound *>(sound)->refresh(); }, self);
                done(pa_context_subscribe(context, static_cast<pa_subscription_mask_t>(PA_SUBSCRIPTION_MASK_SINK | PA_SUBSCRIPTION_MASK_SINK_INPUT | PA_SUBSCRIPTION_MASK_SOURCE | PA_SUBSCRIPTION_MASK_SERVER), nullptr, nullptr));
                static_cast<Sound *>(self)->refresh();
            } else if (state == PA_CONTEXT_FAILED) {
                // The sound server has been restarted, or there is none. Never at once: this can be called from start().
                QMetaObject::invokeMethod(static_cast<Sound *>(self), [sound = static_cast<Sound *>(self)] {
                    sound->stop();
                    QTimer::singleShot(5000, sound, [sound] {
                        if (sound->m_phones->anyConnected())
                            sound->start();
                    });
                }, Qt::QueuedConnection);
            }
        },
        this);
    pa_context_connect(m_context, nullptr, PA_CONTEXT_NOAUTOSPAWN, nullptr);
    pa_threaded_mainloop_start(m_loop);
}

void Sound::stop()
{
    m_known = false;
    if (!m_loop)
        return;
    pa_threaded_mainloop_lock(m_loop);
    pa_context_set_state_callback(m_context, nullptr, nullptr);
    pa_context_set_subscribe_callback(m_context, nullptr, nullptr);
    pa_context_disconnect(m_context);
    pa_context_unref(m_context);
    pa_threaded_mainloop_unlock(m_loop);
    pa_threaded_mainloop_stop(m_loop);
    pa_threaded_mainloop_free(m_loop);
    m_loop = nullptr;
    m_context = nullptr;
}

void Sound::refresh()
{
    auto *survey = new Survey{this};
    survey->finished = [this](std::shared_ptr<State> state) { QMetaObject::invokeMethod(this, [this, state] { deliver(state); }); };
    pa_operation *first = pa_context_get_server_info(
        m_context,
        [](pa_context *context, const pa_server_info *info, void *data) {
            auto *survey = static_cast<Survey *>(data);
            if (!info) {
                delete survey;
                return;
            }
            survey->state->chosen = QString::fromUtf8(info->default_sink_name);
            survey->state->microphone = QString::fromUtf8(info->default_source_name);
            done(pa_context_get_sink_info_list(
                context,
                [](pa_context *context, const pa_sink_info *sink, int end, void *data) {
                    auto *survey = static_cast<Survey *>(data);
                    if (end == 0) {
                        survey->state->outputs.append({QString::fromUtf8(sink->name), QString::fromUtf8(sink->description), percent(pa_cvolume_max(&sink->volume)), sink->mute != 0, sink->volume.channels});
                        return;
                    }
                    done(pa_context_get_source_info_by_name(
                        context, survey->state->microphone.toUtf8().constData(),
                        [](pa_context *context, const pa_source_info *source, int end, void *data) {
                            auto *survey = static_cast<Survey *>(data);
                            if (end == 0) {
                                // what the loudspeakers play counts as a source, too
                                if (source->monitor_of_sink == PA_INVALID_INDEX)
                                    survey->state->microphoneMuted = source->mute != 0;
                                return;
                            }
                            done(pa_context_get_sink_input_info_list(
                                context,
                                [](pa_context *, const pa_sink_input_info *stream, int end, void *data) {
                                    auto *survey = static_cast<Survey *>(data);
                                    if (end == 0)
                                        return addProgram(survey->state->programs, *stream);
                                    std::ranges::sort(survey->state->programs, {}, &Sound::Program::name);
                                    survey->finished(survey->state);
                                    delete survey;
                                },
                                survey));
                        },
                        survey));
                },
                survey));
        },
        survey);
    if (first)
        pa_operation_unref(first);
    else
        delete survey;
}

void Sound::deliver(std::shared_ptr<State> state)
{
    // the last answer may still be on its way when the phone has gone
    if ((!m_loop && !m_services.dryRun) || (m_known && *state == m_state))
        return;
    m_state = *state;
    m_known = true;
    tell();
    const auto chosen = std::ranges::find(m_state.outputs, m_state.chosen, &Output::id);
    emit mutedChanged(chosen != m_state.outputs.end() && chosen->muted, m_state.microphoneMuted == 1);
}

void Sound::tell(Phone *phone)
{
    QJsonArray outputs;
    for (const Output &output : std::as_const(m_state.outputs)) {
        outputs.append(QJsonObject{{QStringLiteral("id"), output.id}, {QStringLiteral("name"), output.name}, {QStringLiteral("volume"), output.volume},
                                   {QStringLiteral("muted"), output.muted}, {QStringLiteral("default"), output.id == m_state.chosen}});
    }
    QJsonArray programs;
    for (const Program &program : std::as_const(m_state.programs))
        programs.append(QJsonObject{{QStringLiteral("id"), program.id}, {QStringLiteral("name"), program.name}, {QStringLiteral("volume"), program.volume}, {QStringLiteral("muted"), program.muted}});
    QJsonObject body{{QStringLiteral("outputs"), outputs}, {QStringLiteral("programs"), programs}};
    if (m_state.microphoneMuted >= 0)
        body[QStringLiteral("microphoneMuted")] = m_state.microphoneMuted == 1;
    if (phone)
        phone->send(QStringLiteral("volume"), body);
    else
        m_phones->broadcast(QStringLiteral("volume"), body);
    for (Phone *each : m_phones->all()) {
        if (each->connected() && (!phone || phone == each))
            showIcons(each);
    }
}

// Once for each program, as long as the phone stays connected
void Sound::showIcons(Phone *phone)
{
    QSet<QString> &shown = m_shown[phone->hexId()];
    for (const Program &program : std::as_const(m_state.programs)) {
        if (shown.contains(program.id))
            continue;
        shown.insert(program.id);
        QIcon icon = QIcon::fromTheme(program.icon);
        if (icon.isNull())
            icon = QIcon::fromTheme(program.id.toLower());
        const QPixmap picture = icon.pixmap(QSize(72, 72), 1.0);
        QByteArray png;
        QBuffer buffer(&png);
        if (!picture.isNull() && buffer.open(QIODevice::WriteOnly) && picture.save(&buffer, "PNG"))
            phone->send(QStringLiteral("program-icon"), {{QStringLiteral("id"), program.id}}, png);
    }
}

void Sound::setProgram(const Message &message)
{
    const QJsonValue volume = message.body[QStringLiteral("volume")];
    const QJsonValue muted = message.body[QStringLiteral("muted")];
    const QString id = message.text("program");
    if (m_services.dryRun) {
        auto state = std::make_shared<State>(m_state);
        for (Program &program : state->programs) {
            if (program.id != id)
                continue;
            program.volume = volume.toInt(program.volume);
            program.muted = muted.toBool(program.muted);
        }
        return deliver(state);
    }
    const auto program = std::ranges::find(m_state.programs, id, &Program::id);
    if (program == m_state.programs.end())
        return;
    for (const auto &[stream, channels] : program->streams) {
        if (volume.isDouble()) {
            pa_cvolume all;
            pa_cvolume_set(&all, channels, static_cast<pa_volume_t>(static_cast<uint64_t>(std::clamp(volume.toInt(), 0, 100)) * PA_VOLUME_NORM / 100));
            done(pa_context_set_sink_input_volume(m_context, stream, &all, nullptr, nullptr));
        }
        if (muted.isBool())
            done(pa_context_set_sink_input_mute(m_context, stream, muted.toBool(), nullptr, nullptr));
    }
}

void Sound::set(const Message &message)
{
    const QString id = message.text("id");
    const QJsonValue volume = message.body[QStringLiteral("volume")];
    const QJsonValue muted = message.body[QStringLiteral("muted")];
    const bool microphone = message.type() == QLatin1String("set-microphone");
    const bool program = message.body.contains(QStringLiteral("program"));
    if (m_services.dryRun && program)
        return setProgram(message);
    if (m_services.dryRun) {
        auto state = std::make_shared<State>(m_state);
        if (microphone)
            state->microphoneMuted = muted.toBool();
        for (Output &output : state->outputs) {
            if (output.id != id)
                continue;
            output.volume = volume.toInt(output.volume);
            output.muted = muted.toBool(output.muted);
            if (message.body[QStringLiteral("default")].toBool())
                state->chosen = id;
        }
        return deliver(state);
    }
    if (!m_loop)
        return;
    const Locked lock(m_loop);
    if (pa_context_get_state(m_context) != PA_CONTEXT_READY)
        return;
    if (program)
        return setProgram(message);
    if (microphone) {
        done(pa_context_set_source_mute_by_name(m_context, m_state.microphone.toUtf8().constData(), muted.toBool(), nullptr, nullptr));
        return;
    }
    const auto output = std::ranges::find(m_state.outputs, id, &Output::id);
    if (output == m_state.outputs.end())
        return;
    const QByteArray name = id.toUtf8();
    if (volume.isDouble()) {
        pa_cvolume all;
        pa_cvolume_set(&all, output->channels, static_cast<pa_volume_t>(static_cast<uint64_t>(std::clamp(volume.toInt(), 0, 100)) * PA_VOLUME_NORM / 100));
        done(pa_context_set_sink_volume_by_name(m_context, name.constData(), &all, nullptr, nullptr));
    }
    if (muted.isBool())
        done(pa_context_set_sink_mute_by_name(m_context, name.constData(), muted.toBool(), nullptr, nullptr));
    if (message.body[QStringLiteral("default")].toBool())
        done(pa_context_set_default_sink(m_context, name.constData(), nullptr, nullptr));
    if (message.body[QStringLiteral("show")].toBool())
        showVolume(volume.isDouble() ? std::clamp(volume.toInt(), 0, 100) : output->volume);
}

}  // namespace symbolon
