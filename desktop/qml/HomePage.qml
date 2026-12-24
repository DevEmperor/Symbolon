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
    Component.onCompleted: if (there) phone.photos.loadLatest()

    Flickable {
        id: flick
        anchors.fill: parent
        contentWidth: width
        contentHeight: all.height + 40
        boundsBehavior: Flickable.StopAtBounds
        clip: true
        interactive: !cards.dragging
        ScrollBar.vertical: Bar {}

        Column {
            id: all
            x: Math.max(24, (flick.width - width) / 2)
            y: 52
            width: Math.min(flick.width - 48, 1420)
            spacing: 14

            // --- this PC and the phone -----------------------------------------------------------------------
            Joint {
                id: hero
                width: parent.width
                height: width < 620 && !(music.visible && clip.visible) ? 172 : 196
                points: page.phone.seam
                closed: page.there
                searching: !page.there
                progress: page.phone.transfers.running ? page.phone.transfers.progress : -1

                // this PC
                Item {
                    anchors { fill: parent; margins: 20; rightMargin: 6 }
                    Row {
                        id: pcTitle
                        spacing: 9
                        Icon { anchors.verticalCenter: parent.verticalCenter; iconName: "monitor"; size: 20; color: Theme.pcMark }
                        Text {
                            width: Math.min(implicitWidth, hero.middle - 80)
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
                        readonly property bool seen: page.phone.pcScreen.watching || page.phone.pcScreen.listening
                        anchors { left: parent.left; right: unseen.visible ? unseen.left : parent.right; rightMargin: unseen.visible ? 6 : 0; top: pcTitle.bottom; topMargin: 4 }
                        text: page.phone.pcScreen.watching ? page.phone.name + " sees this screen" : seen ? page.phone.name + " plays the sound of this PC"
                            : !page.there ? "Searching" : app.paused ? "Connected, but mouse and keyboard are paused" : "Connected"
                        textFormat: Text.PlainText
                        color: seen || page.there && app.paused ? Theme.warning : Theme.textDim
                        font.pixelSize: 13
                        elide: Text.ElideRight
                    }
                    IconButton {
                        id: unseen
                        visible: state.seen
                        anchors { right: parent.right; verticalCenter: state.verticalCenter }
                        iconName: "stop"
                        tip: page.phone.pcScreen.watching ? "Stop showing the screen" : "Stop the sound"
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
                        Column {
                            anchors { left: pcCover.visible ? pcCover.right : parent.left; leftMargin: pcCover.visible ? 12 : 0; right: pcPlay.left; rightMargin: 6; verticalCenter: parent.verticalCenter }
                            spacing: 1
                            Text { width: parent.width; text: players.now.title || players.now.name || ""; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 14; elide: Text.ElideRight }
                            Text { width: parent.width; text: players.now.artist || players.now.name || ""; textFormat: Text.PlainText; color: Theme.textDim; font.pixelSize: 13; elide: Text.ElideRight }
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
                            text: page.there ? (page.phone.network.length > 0 ? page.phone.network : "Connected") : "Searching"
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
                            color: Theme.good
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
                                color: page.phone.charging ? Theme.good : page.phone.battery <= 15 ? Theme.warning : Theme.phoneMark
                                Behavior on width { NumberAnimation { duration: Theme.anim } }
                            }
                        }
                    }
                    Text {
                        visible: !page.there
                        anchors { left: drawn.right; leftMargin: 18; right: parent.right; bottom: parent.bottom }
                        text: "It connects by itself as soon as it is in the same Wi-Fi"
                        color: Theme.textDim
                        font.pixelSize: 13
                        wrapMode: Text.WordWrap
                    }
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
                spacing: 2
                readonly property var actions: [
                    { text: "Send files", icon: "send", hue: "petrol", away: settings.waitFor != 0, run: () => page.phone.transfers.chooseFiles() },
                    { text: "Show screen", icon: "phone", hue: "blue", run: () => app.page = "control" },
                    { text: "Photos", icon: "photos", hue: "violet", run: () => app.page = "photos" },
                    { text: page.phone.ringing ? "Stop ringing" : "Ring phone", icon: "bell", hue: "amber", run: () => page.phone.ring(!page.phone.ringing) }
                ]
                Repeater {
                    model: quick.actions.length
                    QuickAction {
                        required property int index
                        readonly property var what: quick.actions[index]
                        enabled: page.there || what.away === true
                        opacity: enabled ? 1 : 0.45
                        width: (quick.width - 2 * (quick.actions.length - 1)) / quick.actions.length
                        text: what.text
                        iconName: what.icon
                        hue: what.hue
                        first: index === 0
                        last: index === quick.actions.length - 1
                        onClicked: what.run()
                        TapHandler { enabled: index === 0; acceptedButtons: Qt.RightButton; onTapped: sendMenu.popup() }
                    }
                }
            }

            PopupMenu {
                id: sendMenu
                PopupItem { text: "Send files"; iconName: "send"; onTriggered: page.phone.transfers.chooseFiles() }
                PopupItem { text: "Send a folder"; iconName: "folder"; onTriggered: page.phone.transfers.chooseFolder() }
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
                    visible: page.editing && (settings.homeOrder.length > 0 || page.hidden.length > 0)
                    flat: true
                    text: "As in the beginning"
                    onClicked: {
                        settings.homeOrder = []
                        settings.homeHidden = []
                    }
                }
                TextButton {
                    flat: !page.editing
                    emphasized: page.editing
                    iconName: page.editing ? "check" : "edit"
                    text: page.editing ? "Done" : "Arrange cards"
                    onClicked: page.editing = !page.editing
                }
            }
        }
    }

    // --- the cards themselves -----------------------------------------------------------------------------------
    // Each says with `worth` whether it has something to show at the moment.

    Component {
        id: liveCard
        Card {
            id: card
            readonly property bool worth: page.there && settings.showLive && page.phone.notifications.live.length > 0
            title: "Running on the phone"
            iconName: "play"
            hue: "moss"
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
            hue: "amber"
            tools: TextButton { implicitHeight: 32; flat: true; text: card.list.length > 4 ? "All " + card.list.length : "Open"; onClicked: app.page = "notifications" }
            Repeater {
                model: card.list.slice(0, 4)
                AbstractButton {
                    id: note
                    required property var modelData
                    width: card.width - 32
                    implicitHeight: Math.max(44, words.height + 8)
                    hoverEnabled: true
                    Accessible.name: modelData.title + " " + modelData.text
                    onClicked: app.page = "notifications"
                    background: Rectangle { x: -8; width: parent.width + 16; radius: 12; color: note.hovered || note.visualFocus ? Theme.surface : "transparent" }
                    contentItem: Item {
                        Image {
                            id: face
                            anchors.verticalCenter: parent.verticalCenter
                            width: 34
                            height: 34
                            sourceSize: Qt.size(68, 68)
                            source: note.modelData.icon
                        }
                        Column {
                            id: words
                            anchors { left: face.right; leftMargin: 12; right: parent.right; rightMargin: note.hovered && note.modelData.clearable ? 34 : 0; verticalCenter: parent.verticalCenter }
                            spacing: 1
                            Item {
                                width: parent.width
                                height: who.height
                                Text { id: who; width: parent.width - when.width - 8; text: note.modelData.title.length ? note.modelData.title : note.modelData.app; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 14; font.weight: Font.DemiBold; elide: Text.ElideRight }
                                Text { id: when; anchors.right: parent.right; text: note.modelData.time; color: Theme.textFaint; font.pixelSize: 12 }
                            }
                            Text { width: parent.width; text: note.modelData.text.replace(/\s+/g, " "); textFormat: Text.PlainText; color: Theme.textDim; font.pixelSize: 13; elide: Text.ElideRight; maximumLineCount: 1 }
                        }
                        IconButton {
                            visible: note.hovered && note.modelData.clearable
                            anchors { right: parent.right; rightMargin: -4; verticalCenter: parent.verticalCenter }
                            iconName: "close"
                            tip: "Dismiss"
                            onClicked: page.phone.notifications.dismiss(note.modelData.key)
                        }
                    }
                }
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
            readonly property var all: [
                { what: "ringer", text: state.ringer === "silent" ? "Silent" : state.ringer === "vibrate" ? "Vibrate" : "Sound on", icon: state.ringer === "silent" ? "bell-off" : state.ringer === "vibrate" ? "vibrate" : "bell",
                  on: state.ringer !== undefined && state.ringer !== "normal", next: state.ringer === "normal" ? "vibrate" : state.ringer === "vibrate" ? "silent" : "normal" },
                { what: "dnd", text: "Quiet", icon: "moon", on: state.dnd === true, next: !state.dnd },
                { what: "torch", text: "Torch", icon: "torch", on: state.torch === true, next: !state.torch },
                { what: "rotate", text: "Rotate", icon: "rotate", on: state.rotate === true, next: !state.rotate },
                { what: "wifi", text: "Wi-Fi", icon: "wifi", on: state.wifi === true, next: !state.wifi },
                { what: "bluetooth", text: "Bluetooth", icon: "bluetooth", on: state.bluetooth === true, next: !state.bluetooth },
                { what: "hotspot", text: "Hotspot", icon: "hotspot", on: state.hotspot === true, next: !state.hotspot },
                { what: "awake", text: "Stay awake", icon: "sun", on: state.awake === true, next: !state.awake }
            ].filter(c => can[c.what] !== undefined)
            title: "Phone controls"
            iconName: "sliders"
            hue: "rose"
            Grid {
                id: tiles
                columns: Math.min(4, Math.max(1, card.all.length))
                spacing: 6
                Repeater {
                    model: card.all.length
                    ControlTile {
                        required property int index
                        readonly property var control: card.all[index] ?? ({})
                        width: (card.width - 32 - 6 * (tiles.columns - 1)) / tiles.columns
                        what: control.what ?? ""
                        text: control.text ?? ""
                        iconName: control.icon ?? ""
                        on: control.on ?? false
                        missing: (card.can[what] ?? "yes") !== "yes" ? card.can[what] : ""
                        waiting: card.controls.waiting.indexOf(what) >= 0
                        onClicked: missing.length > 0 ? page.phone.askFor(missing) : card.controls.set(what, control.next)
                    }
                }
            }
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
                    placeholder: Theme.plate("violet")
                    Icon { visible: !cover.ready; anchors.centerIn: parent; iconName: "music"; size: 34; color: Theme.hue("violet") }
                }
                Column {
                    anchors { left: cover.right; leftMargin: 16; right: parent.right; top: parent.top; topMargin: 2 }
                    spacing: 2
                    Text { width: parent.width; text: card.media.title.length ? card.media.title : card.media.app; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 16; font.weight: Font.DemiBold; elide: Text.ElideRight }
                    Text { width: parent.width; text: card.media.artist.length ? card.media.artist : "Playing on the phone"; textFormat: Text.PlainText; color: Theme.textDim; font.pixelSize: 13; elide: Text.ElideRight }
                }
                Row {
                    anchors { left: cover.right; leftMargin: 8; bottom: parent.bottom; bottomMargin: -2 }
                    spacing: 4
                    IconButton { implicitWidth: 40; implicitHeight: 40; iconName: "previous"; iconSize: 20; tip: "Previous"; enabled: card.media.canPrevious; opacity: enabled ? 1 : 0.35; onClicked: card.media.act("previous", 0) }
                    IconButton { implicitWidth: 44; implicitHeight: 40; filled: true; iconName: card.media.playing ? "pause" : "play"; iconSize: 21; tip: card.media.playing ? "Pause" : "Play"; onClicked: card.media.act("play-pause", 0) }
                    IconButton { implicitWidth: 40; implicitHeight: 40; iconName: "next"; iconSize: 20; tip: "Next"; enabled: card.media.canNext; opacity: enabled ? 1 : 0.35; onClicked: card.media.act("next", 0) }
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
                    color: Theme.hue("violet")
                    Timer {
                        interval: 500
                        repeat: true
                        triggeredOnStart: true
                        running: card.media.active && page.visible
                        onTriggered: line.now = card.media.length > 0 ? card.media.where() / card.media.length : 0
                    }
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
            hue: "blue"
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
            hue: "petrol"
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
            title: "Transfers"
            iconName: "send"
            hue: "petrol"
            tools: TextButton { implicitHeight: 32; flat: true; text: "Clear"; onClicked: page.phone.transfers.clear() }
            Repeater {
                model: card.list.slice(0, 5)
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
            hue: "rose"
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
                        readonly property string hue: modelData.hue ?? "rose"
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
                            color: deckKey.lit ? Theme.hue(deckKey.hue) : Theme.plate(deckKey.hue)
                            border { width: deckKey.visualFocus ? 2 : 0; color: Theme.accent }
                            Rectangle { anchors.fill: parent; radius: parent.radius; color: deckKey.pressed ? Theme.surfacePressed : deckKey.hovered ? Theme.surface : "transparent" }
                        }
                        contentItem: Item {
                            Icon { anchors { horizontalCenter: parent.horizontalCenter; top: parent.top; topMargin: 12 } iconName: deckKey.modelData.icon ?? "command"; size: 21; color: deckKey.lit ? Theme.plate(deckKey.hue) : Theme.hue(deckKey.hue) }
                            Text {
                                anchors { left: parent.left; right: parent.right; bottom: parent.bottom; margins: 6; bottomMargin: 9 }
                                text: deckKey.modelData.name
                                textFormat: Text.PlainText
                                color: deckKey.lit ? Theme.plate(deckKey.hue) : Theme.text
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
            hue: "rose"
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
