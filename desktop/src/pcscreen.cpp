#include "pcscreen.h"

#include "notifier.h"
#include "screenshow.h"

#include <algorithm>

namespace symbolon {

PcScreen::PcScreen(Phone *phone) : Feature(phone) {}

PcScreen::~PcScreen()
{
    m_services.notifier->close(note("ask"));
    m_services.notifier->close(note("ask-camera"));
    m_services.notifier->close(note("on"));
    for (Guest &guest : m_guests) {
        guest.show->stop(QStringLiteral("off"));
        // its thread still uses the source
        guest.show->wait();
    }
}

QString PcScreen::note(const char *what) const { return QStringLiteral("screen-%1-%2").arg(QLatin1StringView(what), m_phone->hexId()); }

bool PcScreen::wanted() const
{
    return std::ranges::any_of(m_guests, [](const Guest &guest) { return !guest.allowed; });
}
bool PcScreen::watching() const
{
    return std::ranges::any_of(m_guests, [](const Guest &guest) { return guest.running && guest.show->withPicture() && !guest.show->ofCamera(); });
}
bool PcScreen::looking() const
{
    return std::ranges::any_of(m_guests, [](const Guest &guest) { return guest.running && guest.show->ofCamera(); });
}
bool PcScreen::listening() const
{
    return std::ranges::any_of(m_guests, [](const Guest &guest) { return guest.running && !guest.show->withPicture(); });
}

PcScreen::Guest *PcScreen::find(const ScreenShow *show)
{
    const auto found = std::ranges::find_if(m_guests, [show](const Guest &guest) { return guest.show.get() == show; });
    return found == m_guests.end() ? nullptr : &*found;
}

void PcScreen::serve(const std::shared_ptr<ScreenShow> &show)
{
    if (!m_services.settings->on(show->ofCamera() ? "allowCamera" : "allowScreen"))
        return show->refuse(QStringLiteral("off"));
    // the phone has started anew, and the old connection may only find out later
    for (Guest &guest : m_guests) {
        if (guest.show->withPicture() == show->withPicture())
            guest.show->stop(QStringLiteral("replaced"));
    }
    m_guests.push_back({.show = show});
    if (show->ofCamera() ? mayLook() : allowed())
        admit(m_guests.back());
    else
        question(*show);
    emit changed();
}

void PcScreen::question(const ScreenShow &show)
{
    const bool camera = show.ofCamera();
    const QString title = camera ? tr("Show the camera of this PC on %1?") : show.withPicture() ? tr("Show this screen on %1?") : tr("Play the sound of this PC on %1?");
    const QString more = camera ? tr("Whoever holds the phone then sees what is in front of this PC")
        : show.withPicture()    ? tr("Whoever holds the phone then sees everything on this screen and can use the pointer")
                                : tr("Whoever holds the phone then hears everything this PC plays");
    m_services.notifier->show({.id = note(camera ? "ask-camera" : "ask"), .title = title.arg(m_phone->name()), .body = more,
                               .icon = camera ? QStringLiteral("camera-web") : QStringLiteral("video-display"),
                               .actions = {{QStringLiteral("always"), tr("Always allow")}, {QStringLiteral("once"), tr("Allow once")}, {QStringLiteral("no"), tr("Refuse")}},
                               .urgent = true, .stays = true,
                               .activated = [this, camera](const QString &action, const QString &) {
                                   if (action == QLatin1String("no"))
                                       refuse(camera);
                                   else if (action != QLatin1String("default"))
                                       allow(camera, action == QLatin1String("always"));
                               },
                               .dismissed = [this, camera] { refuse(camera); }});
}

void PcScreen::allow(bool camera, bool always)
{
    if (always)
        (camera ? m_services.keepMayLook : m_services.keepMayWatch)(m_phone->id(), true);
    m_services.notifier->close(note(camera ? "ask-camera" : "ask"));
    // an answer can arrive while the next one is let in
    std::vector<const ScreenShow *> waiting;
    for (const Guest &guest : m_guests) {
        if (!guest.allowed && guest.show->ofCamera() == camera)
            waiting.push_back(guest.show.get());
    }
    for (const ScreenShow *show : waiting) {
        if (Guest *guest = find(show))
            admit(*guest);
    }
    emit changed();
}

void PcScreen::refuse(bool camera)
{
    m_services.notifier->close(note(camera ? "ask-camera" : "ask"));
    for (Guest &guest : m_guests) {
        if (!guest.allowed && guest.show->ofCamera() == camera)
            guest.show->refuse(QStringLiteral("refused"));
    }
}

void PcScreen::forbid()
{
    m_services.keepMayWatch(m_phone->id(), false);
    stop();
    emit changed();
}

void PcScreen::forbidCamera()
{
    m_services.keepMayLook(m_phone->id(), false);
    stop();
    emit changed();
}

void PcScreen::stop()
{
    for (Guest &guest : m_guests)
        guest.show->stop(QStringLiteral("stopped"));
}

void PcScreen::admit(Guest &guest)
{
    guest.allowed = true;
    const ScreenShow *show = guest.show.get();
    if (!show->withPicture())
        return begin(guest);
    using Wish = ScreenSource::Wish;
    guest.source = ScreenSource::make(m_services, show->ofCamera() ? Wish::Camera : show->secondScreen() ? Wish::SecondScreen : Wish::Monitors);
    connect(guest.source.get(), &ScreenSource::ready, this, [this, show] {
        if (Guest *found = find(show))
            begin(*found);
    });
    connect(guest.source.get(), &ScreenSource::failed, this, [this, show](const QString &why) {
        Guest *found = find(show);
        if (!found)
            return;
        // a camera can also be pulled out later
        if (found->running)
            found->show->stop(why);
        else
            found->show->refuse(why.isEmpty() ? QStringLiteral("refused") : why);
    });
    connect(guest.source.get(), &ScreenSource::over, this, [this, show] {
        if (Guest *found = find(show))
            found->show->stop(QStringLiteral("ended"));
    });
    guest.source->begin(show->fps());
}

void PcScreen::begin(Guest &guest)
{
    guest.running = true;
    guest.show->begin(guest.source.get());
    const bool camera = guest.show->ofCamera();
    const QString title = camera ? tr("%1 sees the camera of this PC") : guest.show->withPicture() ? tr("%1 sees this screen") : tr("%1 plays the sound of this PC");
    m_services.notifier->show({.id = note("on"), .title = title.arg(m_phone->name()),
                               .icon = camera ? QStringLiteral("camera-web") : QStringLiteral("video-display"),.actions = {{QStringLiteral("stop"), tr("Stop")}}, .transient = true,
                               .activated = [this](const QString &action, const QString &) {
                                   if (action == QLatin1String("stop"))
                                       stop();
                               }});
    emit changed();
}

void PcScreen::ended(const ScreenShow *show)
{
    std::erase_if(m_guests, [show](const Guest &guest) { return guest.show.get() == show; });
    const auto asks = [this](bool camera) { return std::ranges::any_of(m_guests, [camera](const Guest &guest) { return !guest.allowed && guest.show->ofCamera() == camera; }); };
    if (!asks(false))
        m_services.notifier->close(note("ask"));
    if (!asks(true))
        m_services.notifier->close(note("ask-camera"));
    if (!watching() && !listening() && !looking())
        m_services.notifier->close(note("on"));
    emit changed();
}

}  // namespace symbolon
