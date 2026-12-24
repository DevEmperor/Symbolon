// The screen, the camera or the microphone of a phone on this PC, as the window sees it.
#pragma once

#include "caststream.h"
#include "phones.h"

#include <QElapsedTimer>
#include <QImage>
#include <QStandardPaths>
#include <QTimer>

#include <memory>

namespace symbolon {

class Recorder;
class SoundPipe;

class PhoneCast : public Feature {
    Q_OBJECT
    // "off", "asking" while the question is open on the phone, "running"
    Q_PROPERTY(QString state READ state NOTIFY changed)
    // Why it has ended or never began, as a sentence. Empty if it was wanted.
    Q_PROPERTY(QString problem READ problem NOTIFY changed)
    Q_PROPERTY(QSize size READ size NOTIFY changed)            // of the pictures
    Q_PROPERTY(bool hasSound READ hasSound NOTIFY changed)     // the phone sends sound along
    Q_PROPERTY(bool muted READ muted WRITE setMuted NOTIFY changed)
    Q_PROPERTY(bool paused READ paused WRITE setPaused NOTIFY changed)
    Q_PROPERTY(bool recording READ recording NOTIFY changed)
    Q_PROPERTY(int seconds READ seconds NOTIFY ticked)         // of the recording
    Q_PROPERTY(QVariantMap format READ format NOTIFY changed)  // what the phone says about it
    Q_PROPERTY(int fps READ fps NOTIFY ticked)

public:
    enum class Kind { Screen, Camera, Microphone };
    PhoneCast(Phone *phone, Kind kind);
    ~PhoneCast() override;

    QString state() const { return m_state; }
    QString problem() const { return m_problem; }
    QSize size() const;
    bool hasSound() const { return m_format.value(QStringLiteral("sound")).toBool(); }
    bool muted() const { return m_muted; }
    void setMuted(bool muted);
    bool paused() const { return m_paused; }
    void setPaused(bool paused);
    bool recording() const { return m_recorder != nullptr; }
    int seconds() const { return m_recorder ? static_cast<int>(m_recordingSince.elapsed() / 1000) : 0; }
    QVariantMap format() const { return m_format; }
    int fps() const { return m_fps; }
    QImage picture() const { return m_picture; }

    // As it is set. `wishes` can say something else: size (of the longer side), rate (bits per second), fps, sound …
    Q_INVOKABLE void start(const QVariantMap &wishes = {});
    Q_INVOKABLE void stop();
    Q_INVOKABLE void change(const QVariantMap &wishes);
    // Saves what can be seen as a picture and tells about it.
    Q_INVOKABLE void capture();
    Q_INVOKABLE void record(bool on);

    void disconnected() override;

signals:
    void changed();
    void ticked();
    void fresh();
    void captured(const QString &path);

private:
    QVariantMap usual() const;
    void ended(const QString &reason);
    void listen();
    QString place(QStandardPaths::StandardLocation location, const QString &ending) const;

    const Kind m_kind;
    std::shared_ptr<CastStream> m_stream;
    std::shared_ptr<Recorder> m_recorder;
    std::shared_ptr<SoundPipe> m_pipe;
    QString m_state = QStringLiteral("off");
    QString m_problem;
    QVariantMap m_format;
    QImage m_picture;
    bool m_muted = false;
    bool m_paused = false;
    QElapsedTimer m_recordingSince;
    QTimer m_second;
    int m_count = 0;
    int m_fps = 0;
};

}  // namespace symbolon
