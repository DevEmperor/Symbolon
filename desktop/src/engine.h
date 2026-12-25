// The heart of the PC side: talks to the phone and moves the pointer.
//
// It runs in a thread of its own, so that nothing in the window or on D-Bus can make the pointer stutter.
// The public functions may be called from the main thread; the signals arrive there as queued calls.
#pragma once

#include "crypto.h"
#include "keymap.h"
#include "output.h"
#include "playback.h"
#include "store.h"

#include <QObject>
#include <QString>

#include <atomic>
#include <deque>
#include <functional>
#include <memory>
#include <mutex>
#include <optional>
#include <thread>

#include <netinet/in.h>

namespace symbolon {

class Engine : public QObject {
    Q_OBJECT
public:
    struct Setup {
        std::string name;                // of this PC, shown on the phone
        Id pcId{};
        std::vector<Device> devices;
        std::unique_ptr<Output> output;
        uint16_t port = kPort;
        int64_t padStays = 60'000'000;   // µs without a word of the phone; a game stops when its controller is gone
    };

    explicit Engine(Setup setup, QObject *parent = nullptr);
    ~Engine() override;

    // False if the port is taken; `error` then says why.
    bool start(QString &error);
    void stop();

    void setPairingOpen(bool open);
    // What only somebody who sees the QR code on this PC can know. A phone that proves it needs no six digits. Works once.
    void setPairingSecret(const Bytes &secret);
    void answerPairing(bool accept);
    void removeDevice(const Id &id);
    // This phone is not to steer anything until it is let in again.
    void setApart(const Id &id, bool apart);
    void setPaused(bool paused);

    void setUnitsPerPixel(double units);
    void setKeymap(const std::string &keymapText);
    void setKeymapNames(const std::string &model, const std::string &layouts, const std::string &variants, const std::string &options);
    void setActiveLayout(int index);
    void setScreen(int width, int height);
    // The main thread has done what deskTask() asked for.
    void deskTaskDone(int token);
    // Key presses instead of a desktop function that this desktop does not offer.
    void pressKeys(const std::vector<uint16_t> &codes);
    void typeText(const QString &text);
    // Moves the pointer by this many pixels, apart from what the touchpad does.
    void nudge(double dx, double dy);
    void note(const std::string &text);  // for tests, see Output::note

    // Tells the phone at this address that the PC is there, so that it connects at once and not only at its next try.
    void knock(const std::string &address);
    void setAddress(const Id &id, const std::string &address);

    enum DeskTask {
        SwitchLayout,    // number = layout
        PasteText,       // text goes to the clipboard, the engine presses Shift+Insert
        RestoreClipboard,
    };
    Q_ENUM(DeskTask)

    enum Action {
        DesktopLeft = 1,
        DesktopRight = 2,
        Overview = 3,
        ShowDesktop = 4,
        LockScreen = 5,
    };

signals:
    void connected(const QString &name, const QString &address);
    void disconnected();
    void outputOpened(const QString &mouseNode);
    void outputFailed(const QString &error);
    void pairingRequested(const QString &name, const QString &code);
    void pairingEnded();
    // A phone has scanned the QR code: the next one needs a new secret.
    void pairingSecretUsed();
    // Too many different codes in a row: nobody shall be able to try until one happens to match.
    void pairingExhausted();
    void devicePaired(const symbolon::Device &device);
    void deviceSeen(const symbolon::Id &id);
    void actionRequested(int action);
    void deskTask(int token, int task, int number, const QString &text);

private:
    struct Session {
        uint32_t number = 0;
        Id phoneId{};
        std::string phoneName;
        sockaddr_in address{};
        std::unique_ptr<Cipher> in;
        std::unique_ptr<Cipher> out;
        ReplayWindow replay;
        uint64_t counter = 0;
        Bytes helloSeen;    // the HELLO this answers, for repeated ones
        Bytes welcomeSent;

        int64_t lastHeard = 0;
        int64_t lastSent = 0;
        uint32_t echoTime = 0;
        bool held = false;
        uint32_t lastEvent = 0;       // from the phone, in order
        uint32_t nextOwnEvent = 1;
        struct OwnEvent {
            uint32_t id;
            uint8_t type;
            Bytes payload;
            int64_t sentAt = 0;
        };
        std::deque<OwnEvent> unconfirmed;

        bool haveTotals = false;
        uint32_t rawTime = 0;
        int64_t time = 0;
        int32_t raw[5] = {};
        int64_t total[5] = {};
    };

    struct Pairing {
        Id phoneId{};
        std::string phoneName;
        sockaddr_in address{};
        Key commit{};
        std::unique_ptr<KeyPair> keys;
        Nonce nonce{};
        std::optional<Key> pairKey;   // known once the phone has revealed its key
        bool phoneConfirmed = false;
        bool pcConfirmed = false;
        bool refused = false;
        bool stored = false;
        Bytes secret;                 // the one of the QR code, if the phone has scanned it
        int64_t lastHeard = 0;
    };

    // One thing after the other: text is typed key by key, and a click after it has to wait.
    struct Op {
        enum Kind { KeyOp, ButtonOp, Task } kind = KeyOp;
        uint16_t code = 0;
        bool down = false;
        double x = 0, y = 0;          // ButtonOp: where to press
        int64_t time = 0;             // ButtonOp: when, in the phone's time
        int64_t pause = 0;            // µs until the next one
        int task = 0;
        int number = 0;
        std::u32string text;
    };

    void run();
    void post(std::function<void()> command);
    void wake();

    void receive(int64_t now);
    void handlePacket(View packet, const sockaddr_in &from, int64_t now);
    void handleDiscover(Reader &reader, const sockaddr_in &from);
    void handlePairStart(Reader &reader, const sockaddr_in &from, int64_t now);
    void handlePairReveal(Reader &reader, const sockaddr_in &from, int64_t now);
    void handleHello(View packet, Reader &reader, const sockaddr_in &from, int64_t now);
    void handleData(View packet, const sockaddr_in &from, int64_t now);
    void handleEvent(uint8_t type, View payload, double x, double y);
    void endPairing();
    void endSession(bool sayGoodbye, bool finishTyping = false);
    void dropOps();

    void queueText(std::u32string text);
    void queueStroke(const Stroke &stroke);
    void queueKey(uint16_t code, bool down, int64_t pause);
    void queueTask(DeskTask task, int number, std::u32string text = {});
    void runOps(int64_t now);
    void openOutput();
    void openForKeys();
    void applyKey(uint16_t code, bool down);
    void applyButton(int button, bool down);
    void releaseAll();
    void setPad(const Pad &pad);
    void rumble();
    void movePointer(const Motion &to);

    void queueOwnEvent(uint8_t type, Bytes payload);
    void sendData(int64_t now, uint8_t extraFlags = 0);
    void sendTo(const Bytes &packet, const sockaddr_in &to);
    void sendInfo();
    Device *deviceById(const Id &id);

    Setup m_setup;
    std::unique_ptr<Output> m_output;
    bool m_outputOpen = false;
    int m_socket = -1;
    int m_event = -1;
    std::thread m_thread;
    std::atomic<bool> m_running = false;
    std::mutex m_mutex;
    std::vector<std::function<void()>> m_commands;

    // from here on: engine thread only
    std::optional<Session> m_session;
    std::optional<Session> m_nextSession;
    std::optional<Pairing> m_pairing;
    bool m_pairingOpen = false;
    Bytes m_pairingSecret;
    int m_pairingAttempts = 0;        // since pairing was opened
    bool m_paused = false;
    Playback m_playback;
    double m_unitsPerPixel = 1;
    int64_t m_sent[5] = {};           // running totals already given to the output, in its units
    KeyMapper m_keymap;
    int m_activeLayout = 0;           // the one of the user, also while something is typed in another
    bool m_layoutAway = false;
    bool m_clipboardAway = false;
    bool m_finishing = false;         // the phone has gone, but its text is still being typed
    int m_screenWidth = 1920;
    int m_screenHeight = 1080;
    std::deque<Op> m_ops;
    int64_t m_nextOp = 0;
    int m_waitingFor = 0;             // token of the task that is running, 0 = none
    int64_t m_waitUntil = 0;
    int m_lastToken = 0;
    std::vector<uint16_t> m_keysDown;
    std::vector<int> m_buttonsDown;
    bool m_penNear = false;
    std::optional<Pad> m_pad;         // the controller that is plugged in
    int64_t m_padHeard = 0;
    double m_nudgeX = 0;
    double m_nudgeY = 0;
    bool m_zooming = false;           // Ctrl is held for zooming
    int64_t m_lastZoom = 0;
    int64_t m_eventTime = 0;          // of the event being handled, in the phone's time
};

}  // namespace symbolon

Q_DECLARE_METATYPE(symbolon::Device)
Q_DECLARE_METATYPE(symbolon::Id)
