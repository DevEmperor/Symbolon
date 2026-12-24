// The camera of a phone, also for the other programs of this PC.
#pragma once

#include "phonecast.h"
#include "virtualcamera.h"

#include <mutex>

namespace symbolon {

class PhoneCamera : public PhoneCast {
    Q_OBJECT
    // Other programs can choose it at the moment
    Q_PROPERTY(bool offered READ offered NOTIFY offerChanged)
    // One of them is looking
    Q_PROPERTY(bool used READ used NOTIFY offerChanged)
    // How many of them can see it, see VirtualCamera::everywhere()
    Q_PROPERTY(QString everywhere READ everywhere NOTIFY everywhereChanged)
    Q_PROPERTY(bool settingUp READ settingUp NOTIFY everywhereChanged)
    Q_PROPERTY(QString setupProblem READ setupProblem NOTIFY everywhereChanged)

public:
    explicit PhoneCamera(Phone *phone);
    ~PhoneCamera() override;

    bool offered() const { return m_offered; }
    bool used() const { return m_used; }
    QString everywhere() const { return m_everywhere; }
    bool settingUp() const { return m_settingUp; }
    QString setupProblem() const { return m_setupProblem; }

    // Changes how the camera is set, and remembers it for the next time.
    Q_INVOKABLE void adjust(const QString &what, const QVariant &value);
    // Looks again: somebody may have installed something meanwhile.
    Q_INVOKABLE void look();
    Q_INVOKABLE void setUp(bool on);

    void connected() override;
    void disconnected() override;
    bool received(const Message &message) override;

signals:
    void offerChanged();
    void everywhereChanged();

protected:
    QVariantMap usual() const override;
    std::function<void(const AVFrame *)> consumer() override;
    void ended(const QString &reason) override;

private:
    // The cameras that other programs see. The thread of the connection may still draw on them while they are being replaced.
    struct Stand {
        std::mutex mutex;
        std::vector<std::unique_ptr<VirtualCamera>> cameras;
        std::atomic<qint64> last = 0;  // when a picture of the phone came, in ms
    };

    static QSize sizeOf(const QString &quality);
    void arrange();
    void use();
    void demand();
    void placard();

    const std::shared_ptr<Stand> m_stand = std::make_shared<Stand>();
    bool m_offered = false;
    bool m_used = false;
    QSize m_size;                // of what is offered
    int m_speed = 0;             // pictures a second
    bool m_onDemand = false;     // began because a program was looking
    bool m_answered = false;     // and the phone has said no, or it was stopped here. Until the program goes away
    QTimer m_rest;               // before it ends again
    QTimer m_idle;               // other programs want pictures even while there are none
    QImage m_placard;
    QString m_placardText;
    QString m_everywhere;
    bool m_settingUp = false;
    QString m_setupProblem;
};

}  // namespace symbolon
