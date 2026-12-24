// The screens through the portal of the desktop: it asks the user, gives the pictures over PipeWire, and takes the pointer.
// The answer of the user is kept, so the question comes only once.
#pragma once

#include "phones.h"
#include "screensource.h"

#include <QDBusConnection>
#include <QDBusMessage>
#include <QTimer>
#include <QVariantMap>

#include <atomic>
#include <functional>
#include <mutex>

namespace symbolon {

class PortalFeed;

class PortalScreen : public ScreenSource {
    Q_OBJECT
public:
    PortalScreen(const Services &services, Wish wish);
    ~PortalScreen() override;

    void begin(int fps) override;
    QList<Monitor> monitors() const override;
    void choose(int monitor) override;
    bool take(Frame &frame, std::chrono::milliseconds patience) override;
    void give() override;
    void wake() override;
    bool canPoint() const override { return m_remote; }
    void move(double x, double y) override;
    void button(int index, bool down) override;
    void wheel(int vertical, int horizontal) override;

private slots:
    void response(uint code, const QVariantMap &results);
    void sessionClosed();

private:
    struct Stream {
        uint32_t node = 0;
        QString name;
        QSize size;  // in the units of the desktop, for the pointer
    };
    using Next = std::function<void(const QVariantMap &results)>;

    QDBusMessage message(const QString &interface, const QString &method) const;
    // Calls something the portal answers with a signal, since the user may have to decide.
    void ask(const QString &interface, const QString &method, const QVariantList &arguments, QVariantMap options, Next next);
    void createSession();
    void started(const QVariantMap &results);
    void openStreams();
    void giveUp(const QString &why);
    void notify(const QString &method, const QVariantList &arguments);

    const Services &m_services;
    const Wish m_wish;
    const QString m_busName;
    QDBusConnection m_bus;
    QTimer m_patience;
    int m_fps = 30;
    int m_token = 0;
    bool m_remote = false;  // the portal takes the pointer as well
    QString m_session;
    Next m_next;
    QList<Stream> m_streams;  // from ready() on, it stays as it is
    std::atomic<int> m_chosen = 0;
    std::unique_ptr<PortalFeed> m_feed;
};

}  // namespace symbolon
