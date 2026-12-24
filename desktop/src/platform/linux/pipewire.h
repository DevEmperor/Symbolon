// The one connection of this program to PipeWire, with its own thread.
#pragma once

#include <pipewire/pipewire.h>

namespace symbolon {

class PipeWire {
public:
    // Null if there is no PipeWire.
    static PipeWire *get();

    pw_thread_loop *loop() const { return m_loop; }
    pw_core *core() const { return m_core; }
    pw_context *context() const { return m_context; }

    class Lock {
    public:
        explicit Lock(const PipeWire *pipewire) : m_loop(pipewire->m_loop) { pw_thread_loop_lock(m_loop); }
        ~Lock() { pw_thread_loop_unlock(m_loop); }
        Lock(const Lock &) = delete;

    private:
        pw_thread_loop *const m_loop;
    };

private:
    PipeWire();

    pw_thread_loop *m_loop = nullptr;
    pw_context *m_context = nullptr;
    pw_core *m_core = nullptr;
};

}  // namespace symbolon
