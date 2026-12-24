// Writes what a phone sends into a video file. The pictures are taken over as they are, only the sound is compressed.
#pragma once

#include "caststream.h"

#include <QString>

struct AVCodecContext;
struct AVFormatContext;
struct AVFrame;
struct AVPacket;
struct AVStream;

namespace symbolon {

class Recorder {
public:
    // The file ends in .mp4. If the phone is turned, a further one begins next to it, since the size is fixed.
    explicit Recorder(QString path);
    ~Recorder();
    Recorder(const Recorder &) = delete;

    void take(Packet what, uint32_t time, View data);
    void finish();
    QStringList files() const { return m_files; }

private:
    bool begin(View key);
    void sound(int64_t time, View data);
    void encode(const AVFrame *frame);
    void write(AVPacket *packet, AVStream *stream);
    int64_t steady(uint32_t time);

    const QString m_path;
    QStringList m_files;
    AVFormatContext *m_file = nullptr;
    AVStream *m_video = nullptr;
    AVStream *m_audio = nullptr;
    AVCodecContext *m_encoder = nullptr;
    AVFrame *m_frame = nullptr;
    int m_filled = 0;         // samples in the frame
    int64_t m_samples = 0;    // written so far, silence included
    int m_width = 0;
    int m_height = 0;
    bool m_withSound = false;
    int m_channels = 2;
    int64_t m_first = 0;      // microseconds
    int64_t m_lastPicture = -1;
    int64_t m_time = 0;       // the clock of the phone, without its overflow
    uint32_t m_lastTime = 0;
    bool m_timed = false;
};

}  // namespace symbolon
