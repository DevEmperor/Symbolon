// The terminal of this PC on the phone.
//
// A phone may only open one when somebody has allowed it here, and every time its owner has to put a finger on the phone or
// enter its PIN: the phone signs a number of this PC with a key that its secure hardware only uses after that.
#pragma once

#include "phones.h"
#include "shell.h"

#include <QTimer>

#include <map>
#include <memory>
#include <vector>

namespace symbolon {

// The shells of one phone. The threads of its connections use this.
class ShellDesk {
public:
    ~ShellDesk();

    void setKey(const std::optional<PublicKey> &key);  // none: the phone may not
    std::optional<PublicKey> key() const;
    // `changed` is called in any thread, `opened` whenever the owner has proved to be there.
    void watch(std::function<void()> changed, std::function<void()> opened);

    // Answers the request of a phone, and returns when the connection is over.
    void serve(const Id &pc, const Id &phone, const Message &request, SecureSocket &socket);

    std::vector<std::shared_ptr<Shell>> shells() const;
    void end(int number);  // 0: all of them
    // Forgets the ones that have ended, and ends those that nobody has looked at for a day.
    void tidy();

private:
    std::shared_ptr<Shell> shellFor(const Message &request, QString &error);
    void tell(const std::function<void()> ShellDesk::*call);

    static constexpr size_t kMost = 8;

    mutable std::mutex m_mutex;
    std::optional<PublicKey> m_key;
    std::vector<std::shared_ptr<Shell>> m_shells;
    int m_lastNumber = 0;
    // What the phone shows instead of a new signature, for as long as it goes on and a little longer
    std::optional<Key> m_grant;
    std::chrono::steady_clock::time_point m_granted;
    int m_serving = 0;
    std::mutex m_watchMutex;
    std::function<void()> m_changed;
    std::function<void()> m_opened;
};

class ShellDesks {
public:
    std::shared_ptr<ShellDesk> of(const Id &phone);
    std::shared_ptr<ShellDesk> find(const Id &phone);
    void remove(const Id &phone);

private:
    std::mutex m_mutex;
    std::map<Id, std::shared_ptr<ShellDesk>> m_desks;
};

class Terminal : public Feature {
    Q_OBJECT
    Q_PROPERTY(bool allowed READ allowed NOTIFY changed)
    Q_PROPERTY(bool wanted READ wanted NOTIFY changed)      // the phone has asked, so that it can be allowed
    Q_PROPERTY(QVariantList shells READ shells NOTIFY changed)  // number, name, shown
public:
    explicit Terminal(Phone *phone);
    ~Terminal() override;

    bool allowed() const { return m_desk->key().has_value(); }
    bool wanted() const { return m_wanted.has_value(); }
    QVariantList shells() const;
    Q_INVOKABLE void allow(bool on);
    Q_INVOKABLE void end(int number);

    void connected() override;
    bool received(const Message &message) override;

signals:
    void changed();

private:
    void tell();
    void showAsk();

    const std::shared_ptr<ShellDesk> m_desk;
    std::optional<PublicKey> m_wanted;
    QTimer m_tidy;
};

}  // namespace symbolon
