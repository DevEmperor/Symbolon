// The paired phones as the rest of the program sees them. Everything here lives in the main thread.
#pragma once

#include "channel.h"
#include "settings.h"

#include <QHash>
#include <QObject>
#include <QSize>
#include <QVariantList>

#include <functional>

namespace symbolon {

class Calls;
class Controls;
class Messages;
class Notifier;
class PcScreen;
class Phone;
class FolderSync;
class Copies;
class Gallery;
class PhoneApps;
class PhoneCamera;
class PhoneCast;
class PhoneFiles;
class PhoneHelper;
class PhoneMedia;
class PhoneNotifications;
class ShellDesks;
class Terminal;
class Transfers;

struct Services {
    ChannelServer *channel = nullptr;
    Settings *settings = nullptr;
    Notifier *notifier = nullptr;
    bool dryRun = false;                              // tests: nothing outside of the program may change
    std::function<void(const QString &)> note;        // tests: what would have happened
    std::function<void(const QString &)> copy;        // puts a text on the clipboard of this PC
    std::function<void(const QString &, const QByteArray &)> copyFile;  // a file, and what it shows as a PNG
    std::function<void(Phone *, const QString &)> showPage;  // opens the window
    std::function<void(Phone *, const QString &, const QString &, const QString &)> openApp;  // in a window of its own: id, name and picture
    std::function<bool()> quiet;                             // no pop-ups at the moment
    std::function<void(const QString &, bool)> holdMusic;    // pauses what is playing while this phone is in a call, and goes on with it
    ShellDesks *shells = nullptr;
    std::function<QString(const Id &)> terminalKey;          // the key whose owner may open a terminal, or nothing
    std::function<void(const Id &, const QString &)> keepTerminalKey;
    std::function<bool(const Id &)> mayWatch;                // sees the screen of this PC without a question
    std::function<void(const Id &, bool)> keepMayWatch;
    std::function<bool(const Id &)> mayLook;                 // sees through the camera of this PC without a question
    std::function<void(const Id &, bool)> keepMayLook;
    std::function<QString(const QString &)> secret;          // what the desktop wants to see again next time
    std::function<void(const QString &, const QString &)> keepSecret;
    void warn(const QString &title, const QString &text) const;
};

QString toHex(const Id &id);

// One thing a phone can do, such as sending files. Belongs to its phone.
class Feature : public QObject {
    Q_OBJECT
public:
    explicit Feature(Phone *phone);
    virtual void connected() {}
    virtual void disconnected() {}
    virtual bool received(const Message &) { return false; }  // true if the message was for this one

protected:
    void send(const QString &type, QJsonObject body = {}, const QByteArray &blob = {});
    Phone *const m_phone;
    const Services &m_services;
};

class Phone : public QObject {
    Q_OBJECT
    Q_PROPERTY(QString id READ hexId CONSTANT)
    Q_PROPERTY(QString name READ name NOTIFY changed)
    Q_PROPERTY(QString model READ model NOTIFY changed)
    Q_PROPERTY(QString ownName READ ownName NOTIFY changed)  // the one it has on the phone, whatever it is called here
    Q_PROPERTY(bool connected READ connected NOTIFY changed)
    // Disconnected by hand: "here" on this PC, "there" on the phone, or empty
    Q_PROPERTY(QString apart READ apart NOTIFY changed)
    // It is in its power saving mode, or was when it was last heard of
    Q_PROPERTY(bool saving READ saving NOTIFY changed)
    // In a word or two, how things stand between the two while it is not connected, and what can be done about it
    Q_PROPERTY(QString absence READ absence NOTIFY changed)
    Q_PROPERTY(QString advice READ advice NOTIFY changed)
    Q_PROPERTY(int battery READ battery NOTIFY changed)
    Q_PROPERTY(bool charging READ charging NOTIFY changed)
    Q_PROPERTY(QString network READ network NOTIFY changed)
    // Over the internet: "direct", "relay", or "far" if that is not known yet. Empty in the same network
    Q_PROPERTY(QString way READ way NOTIFY changed)
    Q_PROPERTY(int signalBars READ signalBars NOTIFY changed)
    Q_PROPERTY(bool ringing READ ringing NOTIFY changed)
    Q_PROPERTY(QVariantMap can READ can NOTIFY changed)
    // The SIM cards: sims is a list of maps with id and name; sms and call are the ones it usually takes
    Q_PROPERTY(QVariantMap sims READ sims NOTIFY changed)
    Q_PROPERTY(QSize screen READ screen NOTIFY changed)
    // What it looks like: width, height, corner (part of the width), and a small picture of its background
    Q_PROPERTY(QVariantMap shape READ shape NOTIFY shapeChanged)
    Q_PROPERTY(QString wallpaper READ wallpaper NOTIFY shapeChanged)
    // The line along which the token of this pair is broken, see seam.h
    Q_PROPERTY(QVariantList seam READ seam NOTIFY seamChanged)
    // One object for each thing the phone can do
    Q_PROPERTY(QObject *controls READ controlsObject CONSTANT)
    Q_PROPERTY(QObject *transfers READ transfersObject CONSTANT)
    Q_PROPERTY(QObject *notifications READ notificationsObject CONSTANT)
    Q_PROPERTY(QObject *calls READ callsObject CONSTANT)
    Q_PROPERTY(QObject *messages READ messagesObject CONSTANT)
    Q_PROPERTY(QObject *media READ mediaObject CONSTANT)
    Q_PROPERTY(QObject *files READ filesObject CONSTANT)
    Q_PROPERTY(QObject *terminal READ terminalObject CONSTANT)
    Q_PROPERTY(QObject *mirror READ mirrorObject CONSTANT)
    Q_PROPERTY(QObject *camera READ cameraObject CONSTANT)
    Q_PROPERTY(QObject *microphone READ microphoneObject CONSTANT)
    Q_PROPERTY(QObject *pcScreen READ pcScreenObject CONSTANT)
    Q_PROPERTY(QObject *apps READ appsObject CONSTANT)
    Q_PROPERTY(QObject *photos READ photosObject CONSTANT)
    Q_PROPERTY(QObject *copies READ copiesObject CONSTANT)
    Q_PROPERTY(QObject *sync READ syncObject CONSTANT)
    Q_PROPERTY(QObject *helper READ helperObject CONSTANT)

public:
    Phone(const Services &services, const Id &id, QString name, QObject *parent);
    ~Phone() override;

    Transfers *transfers() const { return m_transfers; }
    PhoneNotifications *notifications() const { return m_notifications; }
    Calls *calls() const { return m_calls; }
    Messages *messages() const { return m_messages; }
    PhoneFiles *files() const { return m_files; }
    Terminal *terminal() const { return m_terminal; }
    Controls *controls() const { return m_controls; }
    PhoneCast *mirror() const { return m_mirror; }
    PhoneCamera *camera() const { return m_camera; }
    PhoneCast *microphone() const { return m_microphone; }
    PcScreen *pcScreen() const { return m_pcScreen; }
    QObject *controlsObject() const;
    QObject *transfersObject() const;
    QObject *notificationsObject() const;
    QObject *callsObject() const;
    QObject *messagesObject() const;
    QObject *mediaObject() const;
    QObject *filesObject() const;
    QObject *terminalObject() const;
    QObject *mirrorObject() const;
    QObject *cameraObject() const;
    QObject *microphoneObject() const;
    QObject *pcScreenObject() const;
    QObject *appsObject() const;
    QObject *photosObject() const;
    QObject *copiesObject() const;
    QObject *syncObject() const;
    QObject *helperObject() const;
    PhoneHelper *helper() const { return m_helper; }
    PhoneApps *apps() const { return m_apps; }
    FolderSync *sync() const { return m_sync; }

    const Id &id() const { return m_id; }
    QString hexId() const { return toHex(m_id); }
    QString name() const { return m_calledHere.isEmpty() ? m_name : m_calledHere; }
    QString ownName() const { return m_name; }
    void setCalledHere(const QString &name);
    QString model() const { return m_model; }
    QString address() const { return m_address; }
    bool connected() const { return m_connected; }
    // It is not in the same network: then its address says nothing, and what takes much waits.
    bool outside() const { return m_connected && m_address == QLatin1StringView(kOutside); }
    QString way() const { return !outside() ? QString() : m_way.isEmpty() ? QStringLiteral("far") : m_way; }
    void setWay(const QString &way);
    // It may come over the internet, and this PC can be found there.
    void setReachable(bool reachable);
    // What copies photos and folders by itself waits for the Wi-Fi, unless somebody wants it otherwise.
    bool saveData() const { return outside() && !m_services.settings->on("farCopies"); }
    QString apart() const { return m_apartHere ? QStringLiteral("here") : m_apartThere ? QStringLiteral("there") : QString(); }
    void setApartHere(bool apart);
    bool saving() const { return m_saving; }
    QString absence() const;
    QString advice() const;
    int battery() const { return m_battery; }
    bool charging() const { return m_charging; }
    QString network() const { return m_network; }
    int signalBars() const { return m_signalBars; }
    bool ringing() const { return m_ringing; }
    // What the phone allows at the moment: "sms", "calls", "notifications", "files" …
    QVariantMap can() const { return m_can; }
    QVariantMap sims() const { return m_sims; }
    // How the screen is held at the moment; known after input("begin")
    QSize screen() const { return m_screen; }
    QVariantMap shape() const { return m_shape; }
    QString wallpaper() const { return m_wallpaper; }
    QVariantList seam() const { return m_seam; }
    void setKey(View key);

    void send(const QString &type, QJsonObject body = {}, const QByteArray &blob = {});
    const Services &services() const { return m_services; }
    void add(Feature *feature) { m_features.append(feature); }
    // One that ends before its phone, such as a window.
    void drop(Feature *feature) { m_features.removeOne(feature); }

    void opened(const QString &address);
    void closed();
    void receive(const Message &message);

    Q_INVOKABLE void ring(bool on);
    Q_INVOKABLE void ping(const QString &text = {});
    // Opens the page on the phone where the missing permission can be given.
    Q_INVOKABLE void askFor(const QString &permission);
    // Mouse and keyboard of this PC on the phone, see "phone-input" in docs/PROTOCOL.md.
    Q_INVOKABLE void input(const QString &kind, const QVariantMap &values = {});

signals:
    void changed();
    void shapeChanged();
    void seamChanged();
    void renamed(const QString &name);

private:
    void batteryArrived(const Message &message);

    const Services &m_services;
    const Id m_id;
    QString m_name;
    QString m_calledHere;
    QString m_model;
    QString m_address;
    QString m_way;
    bool m_reachable = false;
    bool m_connected = false;
    bool m_apartHere = false;
    bool m_apartThere = false;
    bool m_saving = false;
    int m_battery = -1;
    bool m_charging = false;
    bool m_warnedAboutBattery = false;
    bool m_toldItIsFull = false;
    QString m_network;
    int m_signalBars = -1;
    bool m_ringing = false;
    QVariantMap m_can;
    QVariantMap m_sims;
    QSize m_screen;
    QVariantMap m_shape;
    QString m_wallpaper;
    QVariantList m_seam;
    QList<Feature *> m_features;
    Controls *m_controls;
    Transfers *m_transfers;
    PhoneNotifications *m_notifications;
    Calls *m_calls;
    Messages *m_messages;
    PhoneMedia *m_media;
    PhoneFiles *m_files;
    Terminal *m_terminal;
    PhoneCast *m_mirror;
    PhoneCamera *m_camera;
    PhoneCast *m_microphone;
    PcScreen *m_pcScreen;
    PhoneApps *m_apps;
    Gallery *m_photos;
    Copies *m_copies;
    FolderSync *m_sync;
    PhoneHelper *m_helper;
};

class Phones : public QObject {
    Q_OBJECT
public:
    Phones(const Services &services, QObject *parent = nullptr);

    // For a phone that has been paired anew, the key is another one.
    Phone *add(const Id &id, const QString &name, View key);
    void remove(const Id &id);
    Phone *find(const Id &id) const { return m_phones.value(toHex(id)); }
    QList<Phone *> all() const { return m_phones.values(); }
    bool anyConnected() const;
    void broadcast(const QString &type, const QJsonObject &body = {}, const QByteArray &blob = {});

signals:
    void added(symbolon::Phone *phone);     // before the first message arrives; features attach themselves here
    void removed(symbolon::Phone *phone);
    void connected(symbolon::Phone *phone);
    void disconnected(symbolon::Phone *phone);
    void received(symbolon::Phone *phone, const symbolon::Message &message);

private:
    const Services &m_services;
    QHash<QString, Phone *> m_phones;
};

}  // namespace symbolon
