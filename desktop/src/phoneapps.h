// The apps of the phone: they are started from here, on the phone or in the window that shows its screen.
#pragma once

#include "phones.h"

#include <QSet>
#include <QTimer>
#include <QUrl>

namespace symbolon {

class PhoneApps : public Feature {
    Q_OBJECT
    // Maps with id, name, pinned and own (can be uninstalled): the pinned ones first, each part by name
    Q_PROPERTY(QVariantList list READ list NOTIFY listChanged)
    Q_PROPERTY(QVariantList pinned READ pinned NOTIFY listChanged)
    Q_PROPERTY(bool loaded READ loaded NOTIFY listChanged)
    // The pictures of the apps by their id. They come one after the other
    Q_PROPERTY(QVariantMap icons READ icons NOTIFY iconsChanged)
    // How the last start went, if there is something to say about it
    Q_PROPERTY(QString news READ news NOTIFY newsChanged)

public:
    explicit PhoneApps(Phone *phone);

    QVariantList list() const { return m_list; }
    QVariantList pinned() const { return m_pinned; }
    bool loaded() const { return m_loaded; }
    bool windows() const;
    QVariantMap icons() const { return m_icons; }
    QString news() const { return m_news; }

    // The page with all of them is there. When it goes, only the pinned ones keep their pictures.
    Q_INVOKABLE void watch(bool on);
    // Only their names, for somebody who searches.
    Q_INVOKABLE void look();
    // Somewhere the pinned ones are shown.
    Q_INVOKABLE void need();
    Q_INVOKABLE void start(const QString &id);
    // Starts it and shows the screen of the phone here.
    Q_INVOKABLE void show(const QString &id);
    // Opens it in a window of its own, for which the phone needs its helper.
    Q_INVOKABLE void window(const QString &id);
    // The way that fits: in a window if that is possible, otherwise as show().
    Q_INVOKABLE void open(const QString &id);
    // The same with its name or its id, also before anybody has looked at the list.
    Q_INVOKABLE void openNamed(const QString &what);
    Q_INVOKABLE void pin(const QString &id, bool on);
    // "info" or "remove". Both open a page of the phone
    Q_INVOKABLE void act(const QString &id, const QString &what);
    // APK files are sent like any other, and the phone asks whether it shall install them.
    Q_INVOKABLE void install(const QList<QUrl> &files);
    Q_INVOKABLE void chooseInstaller();

    void connected() override;
    void disconnected() override;
    bool received(const Message &message) override;

signals:
    void listChanged();
    void iconsChanged();
    void newsChanged();

private:
    void arrange();
    void askForIcons();
    void say(const QString &news);
    void findWanted();
    QString nameOf(const QString &id) const;

    bool m_watched = false;
    bool m_needed = false;
    bool m_loaded = false;
    QVariantList m_apps;  // as they came
    QVariantList m_list;
    QVariantList m_pinned;
    QVariantMap m_icons;
    QSet<QString> m_asked;
    QTimer m_iconTimer;   // many come at once
    QString m_wanted;     // waits for the list, see openNamed()
    QString m_news;
    QTimer m_newsTimer;
};

}  // namespace symbolon
