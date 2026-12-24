// Loudspeakers, headphones and the microphone of this PC, for the volume control on the phone (PulseAudio or PipeWire).
#pragma once

#include "phones.h"

#include <QHash>
#include <QSet>
#include <QTimer>

struct pa_context;
struct pa_threaded_mainloop;

namespace symbolon {

class Sound : public QObject {
    Q_OBJECT
public:
    Sound(const Services &services, Phones *phones, QObject *parent = nullptr);
    ~Sound() override;

    void mute();

signals:
    void mutedChanged(bool muted, bool microphoneMuted);

public:
    struct Output {
        QString id;
        QString name;
        int volume = 0;
        bool muted = false;
        uint8_t channels = 2;
        bool operator==(const Output &) const = default;
    };
    // A program that plays something. It may do that several times at once, which is one to the user.
    struct Program {
        QString id;
        QString name;
        QString icon;
        int volume = 0;
        bool muted = false;
        QList<QPair<uint32_t, uint8_t>> streams;  // and their channels
        bool operator==(const Program &) const = default;
    };
    struct State {
        QList<Output> outputs;
        QList<Program> programs;
        QString chosen;
        QString microphone;
        int microphoneMuted = -1;  // -1 = there is none
        bool operator==(const State &) const = default;
    };

private:
    // The sound server is only talked to while a phone is there.
    void start();
    void stop();
    void refresh();  // sound thread
    void deliver(std::shared_ptr<State> state);
    void tell(Phone *phone = nullptr);
    void showIcons(Phone *phone);
    void set(const Message &message);
    void setProgram(const Message &message);

    const Services &m_services;
    Phones *const m_phones;
    pa_threaded_mainloop *m_loop = nullptr;
    pa_context *m_context = nullptr;
    State m_state;
    bool m_known = false;
    QHash<QString, QSet<QString>> m_shown;  // by phone, the programs whose icon it has
};

}  // namespace symbolon
