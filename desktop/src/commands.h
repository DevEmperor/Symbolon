// The deck: buttons that are set up on this PC and pressed on the phone or here. Each of them runs a command, presses keys,
// types a text, opens something, does something the desktop can do, or several of these in a row. The phone only learns what
// they are called; only what is written down here can be done.
#pragma once

#include "phones.h"

#include <QHash>
#include <QSet>
#include <QUrl>

class QProcess;

namespace symbolon {

class Commands : public QObject {
    Q_OBJECT
    // The commands that were started in the window, by id: maps with running, text and code
    Q_PROPERTY(QVariantMap here READ here NOTIFY hereChanged)
    // The buttons that are switched on, or whose thing is going on (music, silence)
    Q_PROPERTY(QStringList lit READ lit NOTIFY litChanged)
public:
    // Everything but commands: "keys" (codes of the kernel joined by "+", a space and how it is shown), "text", "open" (an
    // address, a file, or "app:" and a program) and "do" (see App::perform).
    using Deed = std::function<void(const QString &kind, const QString &value)>;

    Commands(const Services &services, Phones *phones, Deed deed, QObject *parent = nullptr);
    ~Commands() override;

    // name, kind, command (the value of its kind), steps, ask, icon, picture (of the user, instead of the icon), hue, page (if there
    // is no such page, it belongs to the first one). An empty id adds a button.
    Q_INVOKABLE void save(const QString &id, const QVariantMap &entry);
    // Asks for a file. pictureChosen() has the name of the small copy that is kept.
    Q_INVOKABLE void choosePicture();
    // Returns that name, or nothing if there is no picture in the file.
    Q_INVOKABLE QString addPicture(const QUrl &file);
    Q_INVOKABLE QUrl pictureUrl(const QString &name) const;
    // For a copy of the settings, by name
    QHash<QString, QByteArray> pictures() const;
    void addPictures(const QHash<QString, QByteArray> &pictures);
    // The settings have been replaced
    void renew();
    Q_INVOKABLE void remove(const QString &id);
    // To this page, in front of the button `before` or at its end.
    Q_INVOKABLE void put(const QString &id, const QString &page, const QString &before);
    // Returns the id of the page; an empty one adds it.
    Q_INVOKABLE QString savePage(const QString &id, const QString &name);
    // Its buttons move to the page before it.
    Q_INVOKABLE void removePage(const QString &id);
    // The buttons that most people want.
    Q_INVOKABLE void addUsual(const QString &page);
    // On this PC, by its own user; with toggle, starting it once more while it runs ends it.
    Q_INVOKABLE void start(const QString &id, bool toggle = true);
    // Does it once without saving it.
    Q_INVOKABLE void tryOut(const QVariantMap &entry);

    // "play-pause", "mute" or "microphone": buttons that do this are lit while it is on.
    void setGoing(const QString &deed, bool on);

    QVariantMap here() const { return m_here; }
    QStringList lit() const { return m_lit; }

signals:
    void hereChanged();
    void litChanged();
    void pictureChosen(const QString &name);

private:
    QVariantList list() const;
    QString pictureFolder() const;
    QByteArray picture(const QString &name) const;
    QString keepPicture(const QByteArray &png) const;
    void keep(const QVariantList &list);
    void tell(Phone *phone);
    void tellAll();
    void updateLit();
    void press(const QVariantMap &entry, const QString &id);
    void goOn(const QVariantList &steps, qsizetype at, const QString &id);
    void step(const QVariantMap &step);
    void run(Phone *phone, const QString &id);
    void stop(const QString &key);

    const Services &m_services;
    Phones *const m_phones;
    const Deed m_deed;
    QHash<QString, QProcess *> m_running;  // by phone and command
    QSet<QString> m_inRow;                 // buttons whose steps are not all done yet
    QSet<QString> m_going;
    QStringList m_lit;
    QVariantMap m_here;
};

}  // namespace symbolon
