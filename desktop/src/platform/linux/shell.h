// One shell of this PC that a phone uses. It goes on when the connection breaks off, and what it has said in the meantime
// is delivered afterwards.
#pragma once

#include "wire.h"

#include <QString>

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <deque>
#include <functional>
#include <mutex>
#include <string>
#include <thread>

#include <sys/types.h>

namespace symbolon {

class SecureSocket;

class Shell {
public:
    // `over` is called in the thread of the shell, once, when it has ended.
    Shell(int number, int columns, int rows, std::function<void()> over);
    ~Shell();
    Shell(const Shell &) = delete;

    const int number;
    // Empty if the shell could be started
    QString error() const { return m_error; }

    // Shows it on this connection from the byte `have` on, which is how far the phone has got, and returns when the
    // connection ends. A connection that has shown it until now is ended.
    void serve(SecureSocket &socket, uint64_t have, int columns, int rows);
    // As if the window of the terminal had been closed
    void end();

    bool over() const { return m_over; }
    bool shown() const { return m_shown; }
    std::chrono::steady_clock::time_point lastShown() const;
    // What is running in it at the moment, "zsh" or "vim"
    QString program() const;

private:
    // How large it was from a byte on. What was written for one width looks torn in another.
    struct Size {
        uint64_t at = 0;
        uint16_t columns = 0;
        uint16_t rows = 0;
        bool same(const Size &other) const { return columns == other.columns && rows == other.rows; }
    };

    void run();
    void wake();
    void resize(int columns, int rows);
    // Something the phone says. False if it makes no sense.
    bool take(View piece);
    // Passes the next piece on to the phone. False if there is none, or if the phone has to confirm some first.
    bool pass();
    void read();
    void ended(int status);

    static constexpr size_t kKept = 1024 * 1024;      // of what it has said
    static constexpr uint64_t kWindow = 128 * 1024;   // on the way to the phone at most, or Ctrl+C would take effect late
    static constexpr size_t kMostTyped = 1024 * 1024;

    QString m_error;
    std::string m_name;
    int m_master = -1;
    int m_wake = -1;
    int m_childEnds = -1;  // can be read when it does
    pid_t m_child = -1;
    std::function<void()> m_whenOver;
    std::thread m_thread;
    std::atomic<bool> m_over = false;
    std::atomic<bool> m_shown = false;
    std::atomic<bool> m_hangUp = false;
    std::atomic<bool> m_quit = false;

    mutable std::mutex m_mutex;  // for everything below
    std::condition_variable m_changed;
    SecureSocket *m_socket = nullptr;
    bool m_greeted = false;      // the phone knows which byte comes first
    bool m_passing = false;      // the socket is being written to
    std::string m_said;          // the last part of it
    uint64_t m_from = 0;         // the number of its first byte
    std::deque<Size> m_sizes;    // that it has had since then
    uint64_t m_old = 0;          // up to here it was said before this connection
    Size m_sized;                // the last one this connection was told
    uint64_t m_sent = 0;
    uint64_t m_confirmed = 0;
    std::string m_typed;
    int m_exit = -1;
    bool m_told = false;         // that it is over
    std::chrono::steady_clock::time_point m_lastShown = std::chrono::steady_clock::now();
};

}  // namespace symbolon
