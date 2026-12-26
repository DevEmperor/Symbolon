#include "comeback.h"

#include "installation.h"

#include <QFile>

#include <atomic>
#include <csignal>
#include <cstdlib>
#include <ctime>
#include <unistd.h>
#include <vector>

namespace symbolon {

namespace {
// Everything is ready before it is needed: a program that crashes cannot even ask for memory.
std::vector<QByteArray> words;
std::vector<char *> command;
time_t earliest = 0;
std::atomic<bool> wanted = false;

time_t clockNow()
{
    timespec now{};
    ::clock_gettime(CLOCK_MONOTONIC, &now);
    return now.tv_sec;
}

void comeBack()
{
    if (!wanted.exchange(false) || clockNow() < earliest || ::vfork() != 0)
        return;
    // the thread that crashed may not have listened to signals, and the new program would inherit that
    sigset_t none;
    ::sigemptyset(&none);
    ::sigprocmask(SIG_SETMASK, &none, nullptr);
    ::execv(command.front(), command.data());
    ::_exit(127);
}

void onCrash(int number)
{
    comeBack();
    // it waits until this function has returned, and then nobody catches it any more. So the report shows the place of the crash
    ::raise(number);
}
}  // namespace

void Comeback::begin()
{
    words = {QFile::encodeName(Installation::program())};
    for (const QString &word : Installation::argumentsAgain(true))
        words.push_back(word.toLocal8Bit());
    words.push_back("--again");
    for (QByteArray &word : words)
        command.push_back(word.data());
    command.push_back(nullptr);

    bool test = false;
    const int seconds = qEnvironmentVariableIntValue("SYMBOLON_TEST_COMEBACK", &test);
    earliest = clockNow() + (test ? seconds : 5 * 60);
    wanted = true;
    std::atexit(over);

    struct sigaction action{};
    action.sa_handler = onCrash;
    action.sa_flags = static_cast<int>(SA_RESETHAND);
    for (const int number : {SIGABRT, SIGSEGV, SIGBUS, SIGILL, SIGFPE})
        ::sigaction(number, &action, nullptr);
}

void Comeback::over() { wanted = false; }

}  // namespace symbolon

// Takes the place of the one in the system, also for the libraries. The threads of a graphics driver block all signals, so when they give up,
// onCrash() would never hear of it.
extern "C" [[gnu::visibility("default")]] void abort() noexcept
{
    symbolon::comeBack();
    std::signal(SIGABRT, SIG_DFL);
    sigset_t only;
    ::sigemptyset(&only);
    ::sigaddset(&only, SIGABRT);
    ::pthread_sigmask(SIG_UNBLOCK, &only, nullptr);
    ::raise(SIGABRT);
    ::_exit(127);
}
