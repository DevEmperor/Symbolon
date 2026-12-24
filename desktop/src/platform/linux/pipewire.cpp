#include "pipewire.h"

#include <mutex>

namespace symbolon {

PipeWire *PipeWire::get()
{
    static std::mutex mutex;
    static PipeWire *one = nullptr;
    const std::scoped_lock lock(mutex);
    if (one && !one->m_core) {
        // it may have been restarted since the last attempt
        delete one;
        one = nullptr;
    }
    if (!one)
        one = new PipeWire;
    return one->m_core ? one : nullptr;
}

PipeWire::PipeWire()
{
    pw_init(nullptr, nullptr);
    m_loop = pw_thread_loop_new("symbolon-pipewire", nullptr);
    m_context = pw_context_new(pw_thread_loop_get_loop(m_loop), nullptr, 0);
    pw_thread_loop_start(m_loop);
    const Lock lock(this);
    m_core = pw_context_connect(m_context, nullptr, 0);
}

}  // namespace symbolon
