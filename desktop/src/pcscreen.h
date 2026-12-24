// The screen and the sound of this PC on a phone: who may, who does, and how it is ended.
#pragma once

#include "phones.h"
#include "screensource.h"

#include <memory>
#include <vector>

namespace symbolon {

class ScreenShow;

class PcScreen : public Feature {
    Q_OBJECT
    Q_PROPERTY(bool allowed READ allowed NOTIFY changed)      // without a question
    Q_PROPERTY(bool wanted READ wanted NOTIFY changed)        // the question is open
    Q_PROPERTY(bool watching READ watching NOTIFY changed)    // the phone sees the screen
    Q_PROPERTY(bool listening READ listening NOTIFY changed)  // the phone plays the sound
    Q_PROPERTY(bool mayLook READ mayLook NOTIFY changed)      // through the camera of this PC, without a question
    Q_PROPERTY(bool looking READ looking NOTIFY changed)      // and it does
public:
    explicit PcScreen(Phone *phone);
    ~PcScreen() override;

    bool allowed() const { return m_services.mayWatch(m_phone->id()); }
    bool wanted() const;
    bool watching() const;
    bool listening() const;
    bool mayLook() const { return m_services.mayLook(m_phone->id()); }
    bool looking() const;

    // The phone has opened a connection for it. The thread of the connection waits in ScreenShow::run().
    void serve(const std::shared_ptr<ScreenShow> &show);
    // And has come back from there.
    void ended(const ScreenShow *show);

    // The screen and its sound are one question, the camera is another one
    Q_INVOKABLE void allow(bool camera, bool always);
    // from now on it has to ask again
    Q_INVOKABLE void forbid();
    Q_INVOKABLE void forbidCamera();
    Q_INVOKABLE void stop();

signals:
    void changed();

private:
    struct Guest {
        std::shared_ptr<ScreenShow> show;
        std::unique_ptr<ScreenSource> source;
        bool allowed = false;
        bool running = false;
    };
    void question(const ScreenShow &show);
    void refuse(bool camera);
    void admit(Guest &guest);
    void begin(Guest &guest);
    Guest *find(const ScreenShow *show);
    QString note(const char *what) const;

    std::vector<Guest> m_guests;
};

}  // namespace symbolon
