#include "phoneapps.h"

#include "dialogs.h"
#include "texts.h"
#include "transfers.h"

#include <QCollator>
#include <QJsonArray>
#include <QLocale>
#include <QStandardPaths>

#include <algorithm>
#include <iterator>

namespace symbolon {

PhoneApps::PhoneApps(Phone *phone) : Feature(phone)
{
    m_iconTimer.setSingleShot(true);
    m_iconTimer.setInterval(60);
    connect(&m_iconTimer, &QTimer::timeout, this, &PhoneApps::iconsChanged);
    m_newsTimer.setSingleShot(true);
    m_newsTimer.setInterval(8000);
    connect(&m_newsTimer, &QTimer::timeout, this, [this] { say({}); });
    connect(m_services.settings, &Settings::changed, this, [this](const QString &key) {
        if (key == QLatin1String("pinnedApps")) {
            arrange();
            askForIcons();
        }
    });
}

void PhoneApps::watch(bool on)
{
    m_watched = on;
    if (on) {
        connected();
        return;
    }
    const QStringList pinned = m_services.settings->value(QStringLiteral("pinnedApps")).toStringList();
    m_icons.removeIf([&](const auto &icon) { return !pinned.contains(icon.key()); });
    m_asked.removeIf([&](const QString &id) { return !pinned.contains(id); });
    emit iconsChanged();
}

void PhoneApps::need()
{
    if (m_needed)
        return;
    m_needed = true;
    connected();
}

void PhoneApps::connected()
{
    if (m_watched || (m_needed && !m_services.settings->value(QStringLiteral("pinnedApps")).toStringList().isEmpty()))
        send(QStringLiteral("apps"));
}

void PhoneApps::disconnected()
{
    // what has not come yet is asked for again
    m_asked = QSet<QString>(m_icons.keyBegin(), m_icons.keyEnd());
    say({});
}

void PhoneApps::arrange()
{
    const QStringList pinned = m_services.settings->value(QStringLiteral("pinnedApps")).toStringList();
    QCollator byName{QLocale()};
    byName.setCaseSensitivity(Qt::CaseInsensitive);
    QVariantList rest;
    QHash<QString, QVariantMap> found;
    for (const QVariant &value : std::as_const(m_apps)) {
        QVariantMap app = value.toMap();
        const QString id = app[QStringLiteral("id")].toString();
        app[QStringLiteral("pinned")] = pinned.contains(id);
        if (pinned.contains(id))
            found[id] = app;
        else
            rest.append(app);
    }
    std::ranges::stable_sort(rest, [&](const QVariant &a, const QVariant &b) { return byName.compare(a.toMap()[QStringLiteral("name")].toString(), b.toMap()[QStringLiteral("name")].toString()) < 0; });
    // the pinned ones stay as they were put
    m_pinned.clear();
    for (const QString &id : pinned) {
        if (found.contains(id))
            m_pinned.append(found[id]);
    }
    m_list = m_pinned + rest;
    emit listChanged();
}

void PhoneApps::askForIcons()
{
    QJsonArray wanted;
    for (const QVariant &value : m_watched ? m_list : m_pinned) {
        const QString id = value.toMap()[QStringLiteral("id")].toString();
        if (!m_asked.contains(id)) {
            m_asked.insert(id);
            wanted.append(id);
        }
    }
    if (!wanted.isEmpty())
        send(QStringLiteral("app-icons"), {{QStringLiteral("ids"), wanted}});
}

QString PhoneApps::nameOf(const QString &id) const
{
    for (const QVariant &value : m_list) {
        if (value.toMap()[QStringLiteral("id")] == id)
            return value.toMap()[QStringLiteral("name")].toString();
    }
    return {};
}

void PhoneApps::start(const QString &id) { send(QStringLiteral("app-start"), {{QStringLiteral("id"), id}}); }

void PhoneApps::show(const QString &id)
{
    start(id);
    m_services.showPage(m_phone, QStringLiteral("control"));
}

bool PhoneApps::windows() const
{
    const QVariantMap can = m_phone->can();
    return can[QStringLiteral("helper")] == QLatin1String("yes") && can[QStringLiteral("windows")] == QLatin1String("yes");
}

void PhoneApps::window(const QString &id) { m_services.openApp(m_phone, id, nameOf(id), m_icons.value(id).toString()); }

void PhoneApps::open(const QString &id) { windows() ? window(id) : show(id); }

void PhoneApps::look()
{
    if (!m_loaded)
        send(QStringLiteral("apps"));
}

void PhoneApps::openNamed(const QString &what)
{
    m_wanted = what.trimmed();
    // its picture belongs to the window
    m_loaded ? findWanted() : (void)send(QStringLiteral("apps"));
}

void PhoneApps::findWanted()
{
    if (m_wanted.isEmpty())
        return;
    const QString wanted = std::exchange(m_wanted, {});
    QString id;
    for (const QVariant &value : std::as_const(m_list)) {
        const QVariantMap app = value.toMap();
        const QString name = app[QStringLiteral("name")].toString(), own = app[QStringLiteral("id")].toString();
        // a notification only knows which package it comes from
        if (own == wanted || own.startsWith(wanted + u'/') || name.compare(wanted, Qt::CaseInsensitive) == 0) {
            id = own;
            break;
        }
        // the beginning of a name is enough, if there is no better one
        if (id.isEmpty() && name.startsWith(wanted, Qt::CaseInsensitive))
            id = own;
    }
    if (id.isEmpty())
        return m_services.warn(tr("There is no app called %1").arg(wanted), tr("on %1").arg(m_phone->name()));
    if (m_icons.contains(id))
        return open(id);
    send(QStringLiteral("app-icons"), {{QStringLiteral("ids"), QJsonArray{id}}});
    QTimer::singleShot(400, this, [this, id] { open(id); });
}

void PhoneApps::act(const QString &id, const QString &what) { send(QStringLiteral("app-page"), {{QStringLiteral("id"), id}, {QStringLiteral("what"), what}}); }

void PhoneApps::install(const QList<QUrl> &files)
{
    QList<QUrl> installers;
    std::ranges::copy_if(files, std::back_inserter(installers), [](const QUrl &file) { return file.path().endsWith(QLatin1String(".apk"), Qt::CaseInsensitive); });
    if (installers.isEmpty())
        return m_services.warn(tr("Nothing was installed"), tr("Apps for Android are files that end in .apk"));
    m_phone->transfers()->sendFiles(installers);
    if (m_phone->connected())
        say(tr("When it has arrived, the phone asks whether to install it"));
}

void PhoneApps::chooseInstaller()
{
    auto *dialog = new QFileDialog(nullptr, tr("Install an app on %1").arg(m_phone->name()), QStandardPaths::writableLocation(QStandardPaths::DownloadLocation), tr("Apps for Android (*.apk)"));
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    dialog->setFileMode(QFileDialog::ExistingFiles);
    connect(dialog, &QFileDialog::accepted, this, [this, dialog] { install(dialog->selectedUrls()); });
    openDialog(dialog);
}

void PhoneApps::pin(const QString &id, bool on) { m_services.settings->setListed(QStringLiteral("pinnedApps"), id, on); }

void PhoneApps::say(const QString &news)
{
    if (!news.isEmpty())
        m_newsTimer.start();
    if (news == m_news)
        return;
    m_news = news;
    emit newsChanged();
}

bool PhoneApps::received(const Message &message)
{
    const QString type = message.type();
    if (type == QLatin1String("apps")) {
        m_apps = message.body[QStringLiteral("apps")].toArray().toVariantList();
        m_loaded = true;
        arrange();
        askForIcons();
        findWanted();
    } else if (type == QLatin1String("app-icon")) {
        const QString id = message.text("id");
        m_icons[id] = dataUrl(message.blob);
        if (!m_iconTimer.isActive())
            m_iconTimer.start();
    } else if (type == QLatin1String("apps-changed")) {
        connected();
    } else if (type == QLatin1String("app-started")) {
        const QString how = message.text("how");
        const QString name = nameOf(message.text("id"));
        if (how == QLatin1String("waiting"))
            say(tr("%1 waits in the notifications of the phone").arg(name));
        else if (how == QLatin1String("failed"))
            say(tr("The phone could not open %1").arg(name));
        else
            say(tr("%1 is open on the phone").arg(name));
    } else {
        return false;
    }
    return true;
}

}  // namespace symbolon
