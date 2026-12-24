#include "shell.h"

#include "channel.h"

#include <QFile>

#include <algorithm>
#include <cerrno>
#include <csignal>
#include <cstdlib>
#include <cstring>

#include <fcntl.h>
#include <poll.h>
#include <pwd.h>
#include <sys/eventfd.h>
#include <sys/ioctl.h>
#include <sys/syscall.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

extern char **environ;

// The C library of an older system does not know these two yet. The kernel has the same numbers for them everywhere.
#ifndef SYS_pidfd_open
#define SYS_pidfd_open 434
#endif
#ifndef SYS_close_range
#define SYS_close_range 436
#endif

namespace symbolon {

namespace {
// Only between fork and exec
void closeFrom(int first)
{
    if (::syscall(SYS_close_range, static_cast<unsigned>(first), ~0U, 0U) == 0)
        return;
    const long most = ::sysconf(_SC_OPEN_MAX);
    for (int fd = first; fd < std::min(most, 65536L); ++fd)
        ::close(fd);
}

// What a piece is about, see "Terminal" in docs/PROTOCOL.md
enum PhonePiece : uint8_t { Typed = 0, Resized = 1, Confirmed = 2, End = 3, Alive = 4 };
enum PcPiece : uint8_t { Said = 0, Over = 1, Sized = 2 };

std::string shellPath()
{
    if (const char *shell = std::getenv("SHELL"); shell && *shell == '/' && ::access(shell, X_OK) == 0)
        return shell;
    const passwd *user = ::getpwuid(::getuid());
    return user && user->pw_shell && *user->pw_shell ? user->pw_shell : "/bin/sh";
}

std::vector<std::string> environment()
{
    std::vector<std::string> all;
    for (char **entry = environ; *entry; ++entry) {
        const std::string_view text(*entry);
        const std::string_view name = text.substr(0, text.find('='));
        if (name == "TERM" || name == "COLORTERM" || name == "COLUMNS" || name == "LINES" || name == "TERM_PROGRAM" || name == "KONSOLE_VERSION")
            continue;
        all.emplace_back(text);
    }
    all.emplace_back("TERM=xterm-256color");
    all.emplace_back("COLORTERM=truecolor");
    return all;
}

std::vector<char *> pointers(std::vector<std::string> &texts)
{
    std::vector<char *> all;
    for (std::string &text : texts)
        all.push_back(text.data());
    all.push_back(nullptr);
    return all;
}

winsize sizeOf(int columns, int rows)
{
    return {static_cast<unsigned short>(std::clamp(rows, 2, 500)), static_cast<unsigned short>(std::clamp(columns, 2, 1000)), 0, 0};
}
}  // namespace

Shell::Shell(int number, int columns, int rows, std::function<void()> over) : number(number), m_whenOver(std::move(over))
{
    char slave[128] = {};
    m_master = ::posix_openpt(O_RDWR | O_NOCTTY | O_CLOEXEC | O_NONBLOCK);
    m_wake = ::eventfd(0, EFD_CLOEXEC | EFD_NONBLOCK);
    if (m_master < 0 || m_wake < 0 || ::grantpt(m_master) != 0 || ::unlockpt(m_master) != 0 || ::ptsname_r(m_master, slave, sizeof slave) != 0) {
        m_error = QString::fromLocal8Bit(std::strerror(errno));
        return;
    }
    const winsize size = sizeOf(columns, rows);
    ::ioctl(m_master, TIOCSWINSZ, &size);
    m_sizes.push_back({0, size.ws_col, size.ws_row});

    // everything that needs memory happens before the fork, other threads may be holding its lock
    const std::string path = shellPath();
    const char *homeSet = std::getenv("HOME");
    const std::string home = homeSet ? homeSet : "/";
    m_name = path.substr(path.rfind('/') + 1);
    std::vector<std::string> arguments{m_name};
    std::vector<std::string> variables = environment();
    const std::vector<char *> argv = pointers(arguments);
    const std::vector<char *> envp = pointers(variables);
    m_child = ::fork();
    if (m_child == 0) {
        ::setsid();
        const int tty = ::open(slave, O_RDWR);
        if (tty < 0)
            ::_exit(127);
        ::ioctl(tty, TIOCSCTTY, 0);
        termios mode;
        if (::tcgetattr(tty, &mode) == 0) {
            mode.c_iflag |= IUTF8;  // the backspace of the terminal itself removes whole characters
            ::tcsetattr(tty, TCSANOW, &mode);
        }
        for (const int stream : {0, 1, 2})
            ::dup2(tty, stream);
        closeFrom(3);
        for (int signal = 1; signal < NSIG; ++signal)
            ::signal(signal, SIG_DFL);
        sigset_t none;
        ::sigemptyset(&none);
        ::sigprocmask(SIG_SETMASK, &none, nullptr);
        if (::chdir(home.c_str()) != 0 && ::chdir("/") != 0)
            ::_exit(127);
        ::execve(path.c_str(), argv.data(), envp.data());
        ::_exit(127);
    }
    if (m_child < 0) {
        m_error = QString::fromLocal8Bit(std::strerror(errno));
        return;
    }
    m_childEnds = static_cast<int>(::syscall(SYS_pidfd_open, m_child, 0));
    m_thread = std::thread([this] { run(); });
}

Shell::~Shell()
{
    m_quit = true;
    end();
    if (m_thread.joinable())
        m_thread.join();
    for (const int fd : {m_master, m_wake, m_childEnds}) {
        if (fd >= 0)
            ::close(fd);
    }
}

std::chrono::steady_clock::time_point Shell::lastShown() const
{
    const std::scoped_lock lock(m_mutex);
    return m_shown ? std::chrono::steady_clock::now() : m_lastShown;
}

QString Shell::program() const
{
    const pid_t group = m_over ? -1 : ::tcgetpgrp(m_master);
    QFile file(QStringLiteral("/proc/%1/comm").arg(group > 0 ? group : m_child));
    const QString name = file.open(QIODevice::ReadOnly) ? QString::fromUtf8(file.readAll()).trimmed() : QString();
    // in its first moment it still is this program
    return name.isEmpty() || name == QLatin1String("symbolon") ? QString::fromStdString(m_name) : name;
}

void Shell::wake()
{
    const uint64_t one = 1;
    [[maybe_unused]] const ssize_t written = ::write(m_wake, &one, sizeof one);
}

void Shell::end()
{
    m_hangUp = true;
    if (m_wake >= 0)
        wake();
}

void Shell::resize(int columns, int rows)
{
    const winsize size = sizeOf(columns, rows);
    if (m_over)
        return;
    {
        const std::scoped_lock lock(m_mutex);
        const Size now{m_from + m_said.size(), size.ws_col, size.ws_row};
        if (m_sizes.back().at == now.at)
            m_sizes.back() = now;
        else if (!m_sizes.back().same(now))
            m_sizes.push_back(now);
    }
    ::ioctl(m_master, TIOCSWINSZ, &size);  // tells the program as well
}

void Shell::serve(SecureSocket &socket, uint64_t have, int columns, int rows)
{
    Message greeting;
    {
        std::unique_lock lock(m_mutex);
        if (m_socket)
            m_socket->shutdown();
        if (!m_changed.wait_for(lock, std::chrono::seconds(10), [this] { return m_socket == nullptr && !m_passing; }))
            return;
        m_socket = &socket;
        m_greeted = false;
        m_told = false;
        m_shown = true;
        const bool goesOn = have >= m_from && have <= m_from + m_said.size();
        m_sent = m_confirmed = goesOn ? have : m_from;
        m_old = m_from + m_said.size();
        m_sized = {};
        greeting.body = {{QStringLiteral("ok"), true}, {QStringLiteral("number"), number}, {QStringLiteral("at"), static_cast<qint64>(m_sent)}, {QStringLiteral("fresh"), !goesOn},
                         {QStringLiteral("end"), static_cast<qint64>(m_old)}};
    }
    resize(columns, rows);
    if (socket.writeMessage(greeting)) {
        {
            const std::scoped_lock lock(m_mutex);
            m_greeted = true;
        }
        wake();
        while (const auto piece = socket.read()) {
            if (!take(*piece))
                break;
        }
    }
    socket.shutdown();
    std::unique_lock lock(m_mutex);
    if (m_socket == &socket)
        m_socket = nullptr;
    m_changed.wait(lock, [this] { return !m_passing; });
    m_shown = m_socket != nullptr;
    m_lastShown = std::chrono::steady_clock::now();
    m_changed.notify_all();
}

bool Shell::take(View piece)
{
    Reader reader(piece);
    switch (reader.u8()) {
    case Typed: {
        const View text = reader.raw(reader.left());
        const std::scoped_lock lock(m_mutex);
        if (m_typed.size() + text.size() > kMostTyped)
            return false;
        m_typed += asText(text);
        break;
    }
    case Resized: {
        const int columns = reader.u16();
        const int rows = reader.u16();
        if (reader.ok)
            resize(columns, rows);
        return reader.ok;
    }
    case Confirmed: {
        const uint64_t at = reader.u64();
        const std::scoped_lock lock(m_mutex);
        if (!reader.ok || at < m_confirmed || at > m_sent)
            return false;
        m_confirmed = at;
        break;
    }
    case End:
        end();
        return true;
    case Alive:
        return true;
    default:
        return false;
    }
    wake();
    return true;
}

bool Shell::pass()
{
    Bytes piece;
    SecureSocket *to = nullptr;
    {
        const std::scoped_lock lock(m_mutex);
        if (!m_socket || !m_greeted)
            return false;
        const uint64_t end = m_from + m_said.size();
        // the size of the next byte, and how far it goes. For what is new, the phone knows it.
        const auto next = std::ranges::upper_bound(m_sizes, m_sent, {}, &Size::at);
        const Size size = next == m_sizes.begin() ? *next : *std::prev(next);
        if (m_sent < m_old && !size.same(m_sized)) {
            piece = Writer().u8(Sized).u16(size.columns).u16(size.rows).data;
            m_sized = size;
        } else if (m_sent < end && m_sent - m_confirmed < kWindow) {
            size_t most = 32 * 1024;
            if (m_sent < m_old)
                most = std::min<uint64_t>(most, (next == m_sizes.end() ? m_old : std::min(m_old, next->at)) - m_sent);
            const auto part = std::string_view(m_said).substr(m_sent - m_from, most);
            piece.push_back(Said);
            piece.insert(piece.end(), part.begin(), part.end());
            m_sent += part.size();
        } else if (m_over && m_sent == end && !m_told) {
            piece = Writer().u8(Over).u32(static_cast<uint32_t>(m_exit)).data;
            m_told = true;
        } else {
            return false;
        }
        to = m_socket;
        m_passing = true;
    }
    const bool sent = to->write(piece);
    const std::scoped_lock lock(m_mutex);
    if (!sent) {
        to->shutdown();
        if (m_socket == to)
            m_socket = nullptr;
    }
    m_passing = false;
    m_changed.notify_all();
    return true;
}

void Shell::read()
{
    std::array<char, 65536> buffer;
    const ssize_t n = ::read(m_master, buffer.data(), buffer.size());
    if (n <= 0)
        return;
    const std::scoped_lock lock(m_mutex);
    m_said.append(buffer.data(), static_cast<size_t>(n));
    // not every time, moving the rest takes a while
    if (m_said.size() > 2 * kKept) {
        const size_t gone = m_said.size() - kKept;
        m_said.erase(0, gone);
        m_from += gone;
        while (m_sizes.size() > 1 && m_sizes[1].at <= m_from)
            m_sizes.pop_front();
    }
}

void Shell::ended(int status)
{
    // its last words
    pollfd rest{m_master, POLLIN, 0};
    while (::poll(&rest, 1, 0) > 0 && (rest.revents & POLLIN))
        read();
    {
        const std::scoped_lock lock(m_mutex);
        m_exit = WIFEXITED(status) ? WEXITSTATUS(status) : 128 + WTERMSIG(status);
        m_typed.clear();
    }
    m_over = true;
    m_whenOver();
}

void Shell::run()
{
    using Clock = std::chrono::steady_clock;
    std::optional<Clock::time_point> askedToEnd;
    while (true) {
        if (m_over && m_quit)
            return;
        if (pass())
            continue;
        if (!m_over) {
            int status = 0;
            if (::waitpid(m_child, &status, WNOHANG) == m_child) {
                ended(status);
                continue;
            }
            if (m_hangUp && !askedToEnd) {
                askedToEnd = Clock::now();
                // what a terminal does when its window is closed: everything in the foreground, and the shell
                if (const pid_t group = ::tcgetpgrp(m_master); group > 0)
                    ::kill(-group, SIGHUP);
                ::kill(m_child, SIGHUP);
                ::kill(m_child, SIGCONT);
            } else if (askedToEnd && Clock::now() - *askedToEnd > std::chrono::milliseconds(1500)) {
                ::kill(m_child, SIGKILL);
            }
        }

        bool typed = false;
        bool full = false;
        {
            const std::scoped_lock lock(m_mutex);
            typed = !m_typed.empty();
            full = m_socket && m_from + m_said.size() - m_confirmed >= 2 * kWindow;
        }
        std::array<pollfd, 3> wait{{{m_wake, POLLIN, 0}, {m_childEnds, POLLIN, 0}, {m_master, 0, 0}}};
        if (m_over)
            wait[1].fd = wait[2].fd = -1;
        if (!full)
            wait[2].events |= POLLIN;
        if (typed)
            wait[2].events |= POLLOUT;
        ::poll(wait.data(), wait.size(), m_over ? -1 : askedToEnd ? 200 : m_childEnds < 0 ? 500 : -1);
        if (wait[0].revents & POLLIN) {
            uint64_t count = 0;
            [[maybe_unused]] const ssize_t n = ::read(m_wake, &count, sizeof count);
        }
        if (wait[2].revents & POLLIN)
            read();
        if (wait[2].revents & POLLOUT) {
            const std::scoped_lock lock(m_mutex);
            if (const ssize_t n = ::write(m_master, m_typed.data(), std::min<size_t>(m_typed.size(), 4096)); n > 0)
                m_typed.erase(0, static_cast<size_t>(n));
        }
        // the shell has let go of the terminal but is not gone yet
        if ((wait[2].revents & POLLHUP) && !(wait[2].revents & POLLIN) && !m_over)
            ::poll(wait.data(), 2, 100);
    }
}

}  // namespace symbolon
