import QtQuick
import QtQuick.Controls.Basic
import Symbolon

// The first page: the pair on top, below it what is going on, then the cards as the user has put them
Item {
    id: page
    readonly property var phone: app.current
    readonly property bool there: phone.connected
    readonly property var call: phone.calls
    property bool editing: false

    // --- which cards there are, and in which order -----------------------------------------------------------
    readonly property var known: ({
        live: { title: "Running on the phone", part: liveCard },
        notifications: { title: "Notifications", part: notificationsCard }, controls: { title: "Phone controls", part: controlsCard },
        media: { title: "Playing on the phone", part: mediaCard }, photos: { title: "Newest photos", part: photosCard },
        clipboard: { title: "Clipboard", part: clipboardCard }, transfers: { title: "Transfers", part: transfersCard },
        commands: { title: "Deck", part: commandsCard }, terminals: { title: "Terminals on the phone", part: terminalsCard }
    })
    readonly property var usual: ["live", "notifications", "controls", "media", "photos", "clipboard", "transfers", "commands", "terminals"]
    readonly property var order: {
        const chosen = settings.homeOrder.filter(id => usual.indexOf(id) >= 0)
        return chosen.concat(usual.filter(id => chosen.indexOf(id) < 0))
    }
    readonly property var hidden: settings.homeHidden

    onThereChanged: if (there) phone.photos.loadLatest()
    onPhoneChanged: if (there) phone.photos.loadLatest()
    Component.onCompleted: {
        if (there)
            phone.photos.loadLatest()
        askForTime()
    }
    // the search leads here as well
    readonly property bool timing: app.page === "overview/timer"
    onTimingChanged: askForTime()
    function askForTime() {
        if (timing)
            timer.open()
    }
    SleepTimer { id: timer; onClosed: if (page.timing) app.page = "overview" }

    Flickable {
        id: flick
        // the buttons of the window keep their place
        anchors { fill: parent; topMargin: 44 }
        contentWidth: width
        contentHeight: all.y + all.height + 24
        boundsBehavior: Flickable.StopAtBounds
        clip: true
        interactive: !cards.dragging
        ScrollBar.vertical: Bar {}

        Column {
            id: all
            x: Math.max(24, (flick.width - width) / 2)
            y: 8
            width: Math.min(flick.width - 48, 1420)
            spacing: 14

            // --- this PC and the phone -----------------------------------------------------------------------
            Joint {
                id: hero
                width: parent.width
                height: width < 620 && !(music.visible && clip.visible) ? 172 : 196
                points: page.phone.seam
                closed: page.there
                searching: !page.there && page.phone.apart.length === 0
                progress: page.phone.transfers.running ? page.phone.transfers.progress : -1

                // this PC
                Item {
                    anchors { fill: parent; margins: 20; rightMargin: 6 }
                    Row {
                        id: pcTitle
                        spacing: 9
                        Icon { anchors.verticalCenter: parent.verticalCenter; iconName: "monitor"; size: 20; color: Theme.pcMark }
                        Text {
                            width: Math.min(implicitWidth, hero.middle - (wait.visible ? 116 : 80))
                            text: app.pcName
                            textFormat: Text.PlainText
                            color: Theme.text
                            font.pixelSize: 19
                            font.weight: Font.DemiBold
                            elide: Text.ElideRight
                        }
                    }
                    Text {
                        id: state
                        readonly property var guest: page.phone.pcScreen
                        readonly property bool seen: guest.watching || guest.listening || guest.looking
                        anchors { left: parent.left; right: unseen.visible ? unseen.left : parent.right; rightMargin: unseen.visible ? 6 : 0; top: pcTitle.bottom; topMargin: 4 }
                        text: guest.looking ? page.phone.name + " sees the camera of this PC" : guest.watching ? page.phone.name + " sees this screen" : seen ? page.phone.name + " plays the sound of this PC"
                            : page.there && app.paused ? "Connected, but mouse and keyboard are paused" : page.phone.absence
                        textFormat: Text.PlainText
                        color: seen || page.there && app.paused ? Theme.warning : Theme.textDim
                        font.pixelSize: 13
                        elide: Text.ElideRight
                    }
                    IconButton {
                        id: wait
                        visible: hero.width > 640
                        anchors { right: parent.right; verticalCenter: pcTitle.verticalCenter }
                        iconName: "clock"
                        tint: power.planned.action !== undefined ? Theme.accent : "transparent"
                        tip: "Sleep timer of this PC"
                        onClicked: timer.open()
                    }
                    IconButton {
                        id: unseen
                        visible: state.seen
                        anchors { right: parent.right; verticalCenter: state.verticalCenter }
                        iconName: "stop"
                        tip: state.guest.looking ? "Stop the camera" : state.guest.watching ? "Stop showing the screen" : "Stop the sound"
                        onClicked: page.phone.pcScreen.stop()
                    }
                    // what plays here
                    Item {
                        id: music
                        visible: players.now.id !== undefined
                        anchors { left: parent.left; right: parent.right; bottom: clip.visible ? clip.top : parent.bottom; bottomMargin: clip.visible ? 8 : 0 }
                        height: visible ? 44 : 0
                        Picture {
                            id: pcCover
                            visible: players.now.cover !== undefined && players.now.cover.length > 0
                            width: 44
                            height: 44
                            ground: hero.leftColor
                            placeholder: Theme.pcTile
                            source: players.now.cover ?? ""
                        }
                        // a click on what plays fetches the program it plays in
                        MouseArea {
                            id: fetch
                            anchors { left: parent.left; right: pcPlay.left; top: parent.top; bottom: parent.bottom }
                            enabled: players.now.raise ?? false
                            hoverEnabled: true
                            cursorShape: enabled ? Qt.PointingHandCursor : Qt.ArrowCursor
                            Accessible.role: Accessible.Button
                            Accessible.name: "Show " + (players.now.name ?? "")
                            onClicked: players.raise()
                            Tip { text: "Show " + (players.now.name ?? ""); wanted: fetch.containsMouse && fetch.enabled }
                        }
                        Column {
                            anchors { left: pcCover.visible ? pcCover.right : parent.left; leftMargin: pcCover.visible ? 12 : 0; right: pcPlay.left; rightMargin: 6; verticalCenter: parent.verticalCenter }
                            spacing: 1
                            Text { width: parent.width; text: players.now.title || players.now.name || ""; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 14; elide: Text.ElideRight }
                            Text { width: parent.width; text: players.now.artist || (players.now.title && players.now.name) || ""; visible: text.length > 0; textFormat: Text.PlainText; color: Theme.textDim; font.pixelSize: 13; elide: Text.ElideRight }
                        }
                        Row {
                            id: pcPlay
                            anchors { right: parent.right; verticalCenter: parent.verticalCenter }
                            IconButton { iconName: players.now.playing ? "pause" : "play"; tip: players.now.playing ? "Pause" : "Play"; onClicked: players.act("play-pause") }
                            IconButton { visible: hero.width > 640; iconName: "next"; tip: "Next"; enabled: players.now.next ?? false; opacity: enabled ? 1 : 0.35; onClicked: players.act("next") }
                        }
                    }
                    // what was copied last, ready to go over
                    AbstractButton {
                        id: clip
                        visible: clips.latest.id !== undefined
                        anchors { left: parent.left; right: parent.right; bottom: parent.bottom }
                        height: 46
                        hoverEnabled: true
                        Accessible.name: "Send the last copied item to the phone"
                        onClicked: share.sendClip(page.phone, clips.latest.id)
                        background: Rectangle {
                            radius: 13
                            color: clip.hovered && clip.enabled ? Qt.tint(Theme.pcTile, Theme.surface) : Theme.pcTile
                            border { width: clip.visualFocus ? 2 : 0; color: Theme.accent }
                        }
                        contentItem: Item {
                            Icon { id: clipSign; x: 6; anchors.verticalCenter: parent.verticalCenter; iconName: clips.latest.kind === "image" ? "image" : clips.latest.kind === "link" ? "link" : "clipboard"; size: 17; color: Theme.pcMark }
                            Text {
                                anchors { left: clipSign.right; leftMargin: 10; right: clipGo.left; rightMargin: 8; verticalCenter: parent.verticalCenter }
                                text: clips.latest.kind === "image" ? "Picture" : (clips.latest.text ?? "").replace(/\s+/g, " ")
                                textFormat: Text.PlainText
                                color: Theme.text
                                font.pixelSize: 13
                                elide: Text.ElideRight
                            }
                            Row {
                                id: clipGo
                                visible: page.there
                                anchors { right: parent.right; rightMargin: 6; verticalCenter: parent.verticalCenter }
                                spacing: 6
                                Text { visible: hero.width > 700; anchors.verticalCenter: parent.verticalCenter; text: "Send"; color: Theme.textDim; font.pixelSize: 13; font.weight: Font.Medium }
                                Icon { iconName: "send"; size: 16; color: Theme.textDim }
                            }
                        }
                    }
                    Text {
                        visible: !clip.visible && !music.visible
                        anchors { left: parent.left; right: parent.right; bottom: parent.bottom }
                        text: "What you copy or play here appears in this half"
                        color: Theme.textDim
                        font.pixelSize: 13
                        wrapMode: Text.WordWrap
                    }
                }

                // the phone
                rightContent: Item {
                    anchors { fill: parent; margins: 20; leftMargin: 10 }
                    PhoneDrawing {
                        id: drawn
                        anchors { left: parent.left; top: parent.top; bottom: parent.bottom }
                        width: implicitWidth
                        phone: page.phone
                    }
                    Column {
                        anchors { left: drawn.right; leftMargin: 18; right: parent.right; top: parent.top; topMargin: 2 }
                        spacing: 4
                        Text {
                            width: parent.width
                            text: page.phone.name
                            textFormat: Text.PlainText
                            color: Theme.text
                            font.pixelSize: 19
                            font.weight: Font.DemiBold
                            elide: Text.ElideRight
                        }
                        Text {
                            width: parent.width
                            text: page.there ? (page.phone.network.length > 0 ? page.phone.network : "Connected") : page.phone.apart === "there" ? "Disconnected on the phone" : page.phone.absence
                            textFormat: Text.PlainText
                            color: Theme.textDim
                            font.pixelSize: 13
                            elide: Text.ElideRight
                        }
                    }
                    Item {
                        visible: page.there && page.phone.battery >= 0
                        anchors { left: drawn.right; leftMargin: 18; right: parent.right; bottom: parent.bottom }
                        height: 56
                        Text {
                            id: level
                            anchors { left: parent.left; bottom: gauge.top; bottomMargin: 4 }
                            text: page.phone.battery + "%"
                            color: Theme.text
                            font.pixelSize: 32
                            font.weight: Font.DemiBold
                        }
                        Text {
                            visible: page.phone.charging
                            anchors { left: level.right; leftMargin: 8; baseline: level.baseline; right: parent.right }
                            text: "Charging"
                            color: Theme.phoneMark
                            font.pixelSize: 13
                            font.weight: Font.Medium
                            elide: Text.ElideRight
                        }
                        Rectangle {
                            id: gauge
                            anchors { left: parent.left; right: parent.right; bottom: parent.bottom }
                            height: 8
                            radius: 4
                            color: Theme.phoneTile
                            Rectangle {
                                width: Math.max(8, parent.width * page.phone.battery / 100)
                                height: parent.height
                                radius: 4
                                color: page.phone.battery <= 15 && !page.phone.charging ? Theme.warning : Theme.phoneMark
                                Behavior on width { NumberAnimation { duration: Theme.anim } }
                            }
                        }
                    }
                    TextButton {
                        visible: page.phone.apart === "here"
                        anchors { left: drawn.right; leftMargin: 18; bottom: parent.bottom }
                        text: "Connect"
                        iconName: "link"
                        onClicked: app.setApart(page.phone.id, false)
                    }
                    Text {
                        visible: !page.there && page.phone.apart !== "here"
                        anchors { left: drawn.right; leftMargin: 18; right: parent.right; bottom: parent.bottom }
                        text: page.phone.advice || "It connects by itself as soon as it is in the same Wi-Fi"
                        maximumLineCount: 6
                        elide: Text.ElideRight
                        color: Theme.textDim
                        font.pixelSize: 13
                        wrapMode: Text.WordWrap
                    }
                }
            }

            // --- a newer version ----------------------------------------------------------------------------
            Rectangle {
                visible: updater.version.length > 0
                width: parent.width
                height: news.height + 24
                radius: Theme.radiusCard
                color: Theme.card
                UpdateLine { id: news; x: 16; y: 12; width: parent.width - 32; height: implicitHeight }
            }

            // --- that there is a way over the internet, until somebody has answered -------------------------
            Rectangle {
                visible: far.possible && !settings.far && !settings.farAsked
                width: parent.width
                height: Math.max(48, offer.height + 16) + 24
                radius: Theme.radiusCard
                color: Theme.card
                Rectangle {
                    id: globe
                    x: 16
                    y: 20
                    width: 34
                    height: 34
                    radius: 11
                    color: Theme.plate
                    Icon { anchors.centerIn: parent; iconName: "globe"; size: 18; color: Theme.accent }
                }
                Column {
                    id: offer
                    anchors { left: globe.right; leftMargin: 14; right: answers.left; rightMargin: 12; verticalCenter: parent.verticalCenter }
                    spacing: 3
                    Text { width: parent.width; text: "Connect over the internet as well?"; color: Theme.text; font { pixelSize: 14; weight: Font.Medium } wrapMode: Text.WordWrap }
                    Note { width: parent.width; text: "Then the phone also reaches this PC with mobile data or from another Wi-Fi. The settings explain how it works." }
                }
                Row {
                    id: answers
                    anchors { right: parent.right; rightMargin: 16; verticalCenter: parent.verticalCenter }
                    spacing: 4
                    TextButton { flat: true; text: "Not now"; onClicked: settings.farAsked = true }
                    TextButton { text: "Settings"; onClicked: { settings.farAsked = true; app.page = "settings/connection" } }
                }
            }

            // --- what this PC does by itself after a while --------------------------------------------------
            Rectangle {
                id: planned
                visible: power.planned.action !== undefined
                width: parent.width
                height: 58
                radius: Theme.radiusCard
                color: Theme.card
                readonly property string time: visible ? new Date(power.planned.at).toLocaleTimeString(Qt.locale(), Locale.ShortFormat) : ""
                Icon { id: hourglass; anchors { left: parent.left; leftMargin: 22; verticalCenter: parent.verticalCenter }  iconName: "clock"; size: 19; color: Theme.accent }
                Text {
                    anchors { left: hourglass.right; leftMargin: 16; right: ends.left; rightMargin: 12; verticalCenter: parent.verticalCenter }
                    text: ({ pause: "The music pauses at ", "screen-off": "The screen goes dark at ", lock: "This PC locks at ", sleep: "This PC goes to sleep at ", shutdown: "This PC shuts down at " }[power.planned.action] ?? "") + planned.time
                    color: Theme.text
                    font { pixelSize: 14; weight: Font.Medium }
                    elide: Text.ElideRight
                }
                Row {
                    id: ends
                    anchors { right: parent.right; rightMargin: 12; verticalCenter: parent.verticalCenter }
                    spacing: 4
                    TextButton { visible: planned.width > 520; implicitHeight: 34; flat: true; text: "15 minutes more"; onClicked: power.plan(power.planned.action, Math.ceil((power.planned.at - Date.now()) / 60000) + 15) }
                    TextButton { implicitHeight: 34; text: "Cancel"; onClicked: power.plan(power.planned.action, 0) }
                }
            }

            // --- a call --------------------------------------------------------------------------------------
            CallCard {
                visible: page.call.state.length > 0
                width: parent.width
                call: page.call
            }

            // --- what is done most often ----------------------------------------------------------------------
            Row {
                id: quick
                width: parent.width
                spacing: 8
                readonly property var known: [
                    { id: "send", text: "Send files", icon: "send", away: settings.waitFor != 0, run: () => page.phone.transfers.chooseFiles() },
                    { id: "screen", text: "Show screen", icon: "phone", run: () => app.page = "control" },
                    { id: "photos", text: "Photos", icon: "photos", run: () => app.page = "photos" },
                    { id: "ring", text: page.phone.ringing ? "Stop ringing" : "Ring phone", icon: "bell", run: () => page.phone.ring(!page.phone.ringing) },
                    { id: "clipboard", text: "Send clipboard", icon: "clipboard", away: settings.waitFor != 0, run: () => share.sendClipboard(page.phone) },
                    { id: "photo", text: "Take a photo", icon: "camera", run: () => { app.page = "photos"; page.phone.transfers.ask("photo") } },
                    { id: "scan", text: "Scan", icon: "scan", run: () => { app.page = "photos"; page.phone.transfers.ask("scan") } },
                    { id: "files", text: "Files", icon: "folder", run: () => app.page = "files" },
                    { id: "messages", text: "Messages", icon: "message", run: () => app.page = "messages" },
                    { id: "apps", text: "Apps", icon: "grid", run: () => app.page = "apps" },
                    { id: "camera", text: "Camera", icon: "webcam", run: () => app.page = "camera" },
                    { id: "notes", text: "Notes", icon: "note", away: true, run: () => app.page = "notes" },
                    { id: "timer", text: "Sleep timer", icon: "clock", away: true, run: () => timer.open() }
                ]
                readonly property int most: 6
                readonly property var actions: {
                    const chosen = known.filter(what => settings.quickActions.indexOf(what.id) >= 0).slice(0, most)
                    return chosen.length > 0 ? chosen : known.slice(0, 4)
                }
                Repeater {
                    model: quick.actions.length
                    QuickAction {
                        required property int index
                        readonly property var what: quick.actions[index]
                        enabled: page.there || what.away === true
                        opacity: enabled ? 1 : 0.45
                        width: (quick.width - quick.spacing * (quick.actions.length - 1)) / quick.actions.length
                        text: what.text
                        iconName: what.icon
                        onClicked: what.run()
                        TapHandler { acceptedButtons: Qt.RightButton; onTapped: { sendMenu.what = what.id; sendMenu.popup() } }
                    }
                }
            }
            // which of them are there is chosen together with the cards
            Flow {
                visible: page.editing
                width: parent.width
                spacing: 8
                Repeater {
                    model: page.editing ? quick.known : []
                    TextButton {
                        required property var modelData
                        readonly property bool on: quick.actions.some(what => what.id === modelData.id)
                        implicitHeight: 34
                        flat: !on
                        opacity: on ? 1 : 0.7
                        enabled: on ? quick.actions.length > 1 : quick.actions.length < quick.most
                        text: modelData.text
                        iconName: on ? "check" : modelData.icon
                        onClicked: settings.quickActions = quick.known.map(what => what.id).filter(id => id === modelData.id ? !on : quick.actions.some(what => what.id === id))
                    }
                }
            }

            PopupMenu {
                id: sendMenu
                property string what
                PopupItem { visible: sendMenu.what === "send"; text: "Send files"; iconName: "send"; onTriggered: page.phone.transfers.chooseFiles() }
                PopupItem { visible: sendMenu.what === "send"; text: "Send a folder"; iconName: "folder"; onTriggered: page.phone.transfers.chooseFolder() }
                PopupItem { text: "Choose the buttons"; iconName: "edit"; onTriggered: page.editing = true }
            }

            // --- the cards -----------------------------------------------------------------------------------
            Item {
                id: cards
                width: parent.width
                readonly property int lanes: width < 600 ? 1 : width < 1080 ? 2 : 3
                readonly property real gap: 14
                readonly property real lane: (width - gap * (lanes - 1)) / lanes
                property bool dragging: false
                property bool settled: false
                onWidthChanged: Qt.callLater(place)

                // each card goes to the lane that is the shortest so far, in the order of the user
                function place() {
                    const ends = new Array(lanes).fill(0)
                    for (let i = 0; i < repeater.count; ++i) {
                        const card = repeater.itemAt(i)
                        if (!card || !card.shown)
                            continue
                        let best = 0
                        for (let k = 1; k < lanes; ++k)
                            if (ends[k] < ends[best] - 1)
                                best = k
                        card.homeX = best * (lane + gap)
                        card.homeY = ends[best]
                        ends[best] += card.height + gap
                    }
                    height = Math.max(0, Math.max(...ends) - gap)
                    Qt.callLater(() => settled = true)
                }
                function drop(id, centerX, centerY) {
                    // takes the place of the card whose middle is the nearest
                    let nearest = -1, distance = 1e9
                    for (let i = 0; i < repeater.count; ++i) {
                        const card = repeater.itemAt(i)
                        if (!card || !card.shown)
                            continue
                        const d = Math.hypot(card.homeX + card.width / 2 - centerX, card.homeY + card.height / 2 - centerY)
                        if (d < distance) {
                            distance = d
                            nearest = i
                        }
                    }
                    const list = page.order.slice()
                    const from = list.indexOf(id)
                    if (nearest < 0 || nearest === from)
                        return
                    list.splice(from, 1)
                    list.splice(nearest, 0, id)
                    settings.homeOrder = list
                }

                Repeater {
                    id: repeater
                    model: page.order
                    onItemAdded: Qt.callLater(cards.place)
                    onItemRemoved: Qt.callLater(cards.place)
                    Item {
                        id: slot
                        required property string modelData
                        property real homeX: 0
                        property real homeY: 0
                        readonly property bool wanted: page.hidden.indexOf(modelData) < 0
                        readonly property bool shown: wanted && part.item !== null && (part.item.worth || page.editing)
                        visible: shown
                        width: cards.lane
                        height: part.item ? part.item.implicitHeight : 0
                        x: grip.active ? x : homeX
                        y: grip.active ? y : homeY
                        z: grip.active ? 10 : 0
                        scale: grip.active ? 1.02 : 1
                        onShownChanged: Qt.callLater(cards.place)
                        onHeightChanged: Qt.callLater(cards.place)
                        Behavior on x { enabled: cards.settled && page.editing && !grip.active; NumberAnimation { duration: Theme.anim; easing.type: Easing.OutCubic } }
                        Behavior on y { enabled: cards.settled && page.editing && !grip.active; NumberAnimation { duration: Theme.anim; easing.type: Easing.OutCubic } }
                        Behavior on scale { NumberAnimation { duration: Theme.animFast } }

                        Loader {
                            id: part
                            width: parent.width
                            active: slot.wanted
                            sourceComponent: page.known[slot.modelData].part
                            enabled: !page.editing
                            opacity: page.editing ? 0.55 : 1
                        }
                        Rectangle {
                            visible: page.editing
                            anchors.fill: parent
                            radius: Theme.radiusCard
                            color: "transparent"
                            border { width: 1.5; color: grip.active ? Theme.accent : Theme.edge }
                            HoverHandler { cursorShape: grip.active ? Qt.ClosedHandCursor : Qt.OpenHandCursor }
                            DragHandler {
                                id: grip
                                target: slot
                                enabled: page.editing
                                onActiveChanged: {
                                    cards.dragging = active
                                    if (!active) {
                                        cards.drop(slot.modelData, slot.x + slot.width / 2, slot.y + slot.height / 2)
                                        slot.x = Qt.binding(() => slot.homeX)
                                        slot.y = Qt.binding(() => slot.homeY)
                                    }
                                }
                            }
                            Rectangle {
                                anchors.centerIn: parent
                                width: name.width + 36
                                height: 40
                                radius: 12
                                color: Theme.raised
                                Text { id: name; anchors.centerIn: parent; text: page.known[slot.modelData].title; color: Theme.text; font.pixelSize: 14; font.weight: Font.DemiBold }
                            }
                            IconButton {
                                anchors { right: parent.right; top: parent.top; margins: 6 }
                                iconName: "eye-off"
                                tip: "Hide"
                                onClicked: settings.setListed("homeHidden", slot.modelData, true)
                            }
                        }
                    }
                }
            }

            // --- arranging -----------------------------------------------------------------------------------
            Flow {
                width: parent.width
                spacing: 8
                Repeater {
                    model: page.editing ? page.hidden : []
                    TextButton {
                        required property string modelData
                        text: page.known[modelData] ? page.known[modelData].title : modelData
                        iconName: "plus"
                        onClicked: settings.setListed("homeHidden", modelData, false)
                    }
                }
                TextButton {
                    visible: page.editing && (settings.homeOrder.length > 0 || page.hidden.length > 0 || settings.quickActions.length > 0)
                    flat: true
                    text: "As in the beginning"
                    onClicked: {
                        settings.quickActions = []
                        settings.homeOrder = []
                        settings.homeHidden = []
                    }
                }
                TextButton {
                    flat: !page.editing
                    emphasized: page.editing
                    iconName: page.editing ? "check" : "edit"
                    text: page.editing ? "Done" : "Arrange this page"
                    onClicked: page.editing = !page.editing
                }
            }
        }
    }
    TopFade { page: flick }

    // --- the cards themselves -----------------------------------------------------------------------------------
    // Each says with `worth` whether it has something to show at the moment.

    Component {
        id: liveCard
        Card {
            id: card
            readonly property bool worth: page.there && settings.showLive && page.phone.notifications.live.length > 0
            title: "Running on the phone"
            iconName: "play"
            Repeater {
                model: SyncedList { list: page.phone.notifications.live; key: "key" }
                LiveRow { required property var modelData; entry: modelData; width: card.width - 32 }
            }
        }
    }

    Component {
        id: notificationsCard
        Card {
            id: card
            readonly property var list: page.phone.notifications.list
            readonly property bool worth: page.there && (page.phone.can.notifications ?? "yes") === "yes" && list.length > 0
            title: "Notifications"
            iconName: "bell"
            tools: TextButton { implicitHeight: 32; flat: true; text: card.list.length > 4 ? "All " + card.list.length : "Open"; onClicked: app.page = "notifications" }
            Repeater {
                model: card.list.slice(0, 4)
                NoticeLine { required property var modelData; width: card.width - 32; phone: page.phone; note: modelData; onClicked: app.page = "notifications" }
            }
        }
    }

    Component {
        id: controlsCard
        Card {
            id: card
            readonly property var controls: page.phone.controls
            readonly property var state: controls.state
            readonly property var can: controls.can
            readonly property bool worth: page.there && can.music !== undefined
            title: "Phone controls"
            iconName: "sliders"
            SwitchGrid { width: card.width - 32; phone: page.phone }
            Slide {
                width: parent.width
                iconName: card.state.music > 0 ? "volume" : "muted"
                label: "Volume of the phone"
                value: card.state.music ?? 0
                available: card.can.music === "yes"
                onMoved: value => card.controls.set("music", value)
                property real before: 30
                onIconClicked: {
                    if (value > 0)
                        before = value
                    card.controls.set("music", value > 0 ? 0 : before)
                }
            }
            Slide {
                visible: card.can.brightness !== undefined
                width: parent.width
                iconName: "sun"
                label: card.can.brightness === "yes" ? "Brightness of the phone" : "The phone has to allow it, a click asks there"
                value: card.state.brightness ?? 0
                available: card.can.brightness === "yes"
                onMoved: value => card.controls.set("brightness", value)
                TapHandler { enabled: !parent.available; onTapped: page.phone.askFor(card.can.brightness) }
            }
        }
    }

    Component {
        id: mediaCard
        Card {
            id: card
            readonly property var media: page.phone.media
            readonly property bool worth: media.active
            Item {
                width: parent.width
                height: 96
                Picture {
                    id: cover
                    width: 96
                    height: 96
                    radius: 14
                    ground: Theme.card
                    source: card.media.cover
                    cache: false
                    placeholder: Theme.plate
                    Icon { visible: !cover.ready; anchors.centerIn: parent; iconName: "music"; size: 34; color: Theme.accent }
                }
                Column {
                    anchors { left: cover.right; leftMargin: 16; right: parent.right; top: parent.top; topMargin: 2 }
                    spacing: 2
                    Text { width: parent.width; text: card.media.title.length ? card.media.title : card.media.app; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 16; font.weight: Font.DemiBold; maximumLineCount: 1; elide: Text.ElideRight }
                    Text { width: parent.width; text: card.media.artist.length ? card.media.artist : "Playing on the phone"; textFormat: Text.PlainText; color: Theme.textDim; font.pixelSize: 13; elide: Text.ElideRight }
                }
                Row {
                    id: keys
                    // five buttons need 220
                    readonly property bool all: parent.width - 96 - 8 >= 220
                    readonly property bool tracks: all || !card.media.lengthy
                    readonly property bool skips: card.media.canSeek && (all || card.media.lengthy)
                    anchors { left: cover.right; leftMargin: 8; bottom: parent.bottom; bottomMargin: -2 }
                    spacing: 4
                    IconButton { visible: keys.tracks; implicitWidth: 40; implicitHeight: 40; iconName: "previous"; iconSize: 20; tip: "Previous"; enabled: card.media.canPrevious; opacity: enabled ? 1 : 0.35; onClicked: card.media.act("previous", 0) }
                    IconButton { visible: keys.skips; implicitWidth: 40; implicitHeight: 40; iconName: "back-10"; iconSize: 24; tip: "10 seconds back"; onClicked: { card.media.skip(-10000); line.look() } }
                    IconButton { implicitWidth: 44; implicitHeight: 40; filled: true; iconName: card.media.playing ? "pause" : "play"; iconSize: 21; tip: card.media.playing ? "Pause" : "Play"; onClicked: card.media.act("play-pause", 0) }
                    IconButton { visible: keys.skips; implicitWidth: 40; implicitHeight: 40; iconName: "forward-10"; iconSize: 24; tip: "10 seconds forward"; onClicked: { card.media.skip(10000); line.look() } }
                    IconButton { visible: keys.tracks; implicitWidth: 40; implicitHeight: 40; iconName: "next"; iconSize: 20; tip: "Next"; enabled: card.media.canNext; opacity: enabled ? 1 : 0.35; onClicked: card.media.act("next", 0) }
                }
            }
            Rectangle {
                visible: card.media.length > 0
                width: parent.width
                height: 5
                radius: 2.5
                color: Theme.surfacePressed
                Rectangle {
                    id: line
                    property real now: 0
                    width: parent.width * Math.min(1, now)
                    height: parent.height
                    radius: parent.radius
                    color: Theme.accent
                    Timer {
                        interval: 500
                        repeat: true
                        triggeredOnStart: true
                        running: card.media.active && page.visible
                        onTriggered: line.look()
                    }
                    function look() { now = card.media.length > 0 ? card.media.where() / card.media.length : 0 }
                }
            }
        }
    }

    Component {
        id: photosCard
        Card {
            id: card
            readonly property var latest: page.phone.photos.latest
            readonly property bool worth: page.there && (page.phone.can.files ?? "yes") === "yes" && latest.length > 0
            title: "Newest photos"
            iconName: "photos"
            tools: TextButton { implicitHeight: 32; flat: true; text: "All"; onClicked: app.page = "photos" }
            Grid {
                id: wall
                columns: 4
                spacing: 4
                readonly property real cell: (card.width - 32 - 12) / 4
                Repeater {
                    model: card.latest.slice(0, 8)
                    AbstractButton {
                        id: photo
                        required property var modelData
                        required property int index
                        width: wall.cell
                        height: wall.cell
                        hoverEnabled: true
                        Accessible.name: modelData.name
                        onClicked: page.phone.photos.shown = modelData.path
                        background: null
                        padding: 0
                        contentItem: Picture {
                            radius: 9
                            ground: Theme.card
                            source: photo.modelData.thumb
                            scale: photo.hovered && !Theme.calm ? 0.96 : 1
                            Behavior on scale { NumberAnimation { duration: Theme.animFast } }
                            Icon { visible: photo.modelData.video; anchors { right: parent.right; bottom: parent.bottom; margins: 6 } iconName: "video"; size: 15; color: "#ffffff" }
                        }
                        Rectangle { visible: photo.visualFocus; anchors.fill: parent; radius: 9; color: "transparent"; border { width: 2; color: Theme.accent } }
                    }
                }
            }
        }
    }

    Component {
        id: clipboardCard
        Card {
            id: card
            readonly property var list: clips.list
            readonly property bool worth: list.length > 1
            title: "Clipboard"
            iconName: "clipboard"
            tools: TextButton { implicitHeight: 32; flat: true; text: "All"; onClicked: app.page = "clipboard" }
            Column {
                width: parent.width
                spacing: 2
                Repeater {
                    model: card.list.slice(0, 5)
                    ClipLine { required property var modelData; clip: modelData; width: card.width - 32; ground: Theme.card }
                }
            }
        }
    }

    Component {
        id: transfersCard
        Card {
            id: card
            readonly property var list: page.phone.transfers.list
            readonly property bool worth: list.length > 0
            property bool all: false
            title: "Transfers"
            iconName: "send"
            tools: Row {
                TextButton { visible: card.list.length > 5; implicitHeight: 32; flat: true; text: card.all ? "Show less" : "Show all"; onClicked: card.all = !card.all }
                TextButton { implicitHeight: 32; flat: true; text: "Clear"; onClicked: page.phone.transfers.clear() }
            }
            Repeater {
                model: card.all ? card.list : card.list.slice(0, 5)
                TransferLine { required property var modelData; transfer: modelData; width: card.width - 32; owner: page.phone.transfers }
            }
        }
    }

    Component {
        id: commandsCard
        Card {
            id: card
            readonly property var list: settings.commands
            readonly property bool worth: list.length > 0
            title: "Deck"
            iconName: "deck"
            tools: TextButton { implicitHeight: 32; flat: true; text: "All"; onClicked: app.page = "commands" }
            Grid {
                id: deckKeys
                width: parent.width
                spacing: 6
                columns: Math.max(3, Math.floor((width + spacing) / 92))
                Repeater {
                    model: card.list.slice(0, deckKeys.columns * 2)
                    AbstractButton {
                        id: deckKey
                        required property var modelData
                        readonly property string hue: modelData.hue ?? ""
                        readonly property bool lit: commands.lit.indexOf(modelData.id) >= 0
                        width: (deckKeys.width - (deckKeys.columns - 1) * deckKeys.spacing) / deckKeys.columns
                        height: 66
                        hoverEnabled: true
                        padding: 0
                        Accessible.name: modelData.name
                        onClicked: commands.start(modelData.id)
                        scale: pressed && !Theme.calm ? 0.96 : 1
                        Behavior on scale { NumberAnimation { duration: 90 } }
                        background: Rectangle {
                            radius: 13
                            color: deckKey.lit ? Theme.pen(deckKey.hue) : Theme.penPlate(deckKey.hue)
                            border { width: deckKey.visualFocus ? 2 : 0; color: Theme.accent }
                            Rectangle { anchors.fill: parent; radius: parent.radius; color: deckKey.pressed ? Theme.surfacePressed : deckKey.hovered ? Theme.surface : "transparent" }
                        }
                        contentItem: Item {
                            DeckSign { anchors { horizontalCenter: parent.horizontalCenter; top: parent.top; topMargin: deckKey.modelData.picture ? 9 : 12 } entry: deckKey.modelData; size: deckKey.modelData.picture ? 27 : 21; color: deckKey.lit ? Theme.penPlate(deckKey.hue) : Theme.pen(deckKey.hue) }
                            Text {
                                anchors { left: parent.left; right: parent.right; bottom: parent.bottom; margins: 6; bottomMargin: 9 }
                                text: deckKey.modelData.name
                                textFormat: Text.PlainText
                                color: deckKey.lit ? Theme.penPlate(deckKey.hue) : Theme.text
                                font.pixelSize: 12
                                horizontalAlignment: Text.AlignHCenter
                                elide: Text.ElideRight
                            }
                        }
                    }
                }
            }
        }
    }

    Component {
        id: terminalsCard
        Card {
            id: card
            readonly property var shells: page.phone.terminal.shells
            readonly property bool worth: shells.length > 0
            title: "Terminals on the phone"
            iconName: "terminal"
            Repeater {
                model: card.shells
                Line {
                    id: shell
                    required property var modelData
                    width: card.width - 32
                    text: modelData.name
                    detail: modelData.shown ? "Open on the phone" : "Still running"
                    clickable: false
                    IconButton { iconName: "close"; tip: "Close it"; onClicked: page.phone.terminal.end(shell.modelData.number) }
                }
            }
        }
    }
}
