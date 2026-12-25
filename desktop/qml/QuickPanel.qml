import QtQuick
import QtQuick.Controls.Basic

// What a click on the symbol in the tray opens: the phone at a glance, without the window
Item {
    id: panel
    signal done()                    // it may close now
    readonly property var phone: app.current
    readonly property bool there: phone !== null && phone.connected
    readonly property var media: phone ? phone.media : null
    readonly property var notes: there && (phone.can.notifications ?? "yes") === "yes" ? phone.notifications.list.slice(0, 3) : []
    readonly property var transfers: phone ? phone.transfers.list.filter(t => t.state === "running" || t.state === "waiting").slice(0, 2) : []

    implicitWidth: 372
    implicitHeight: all.height + 2 * all.y

    function open(where) {
        app.showPage(where)
        done()
    }

    Rectangle {
        anchors.fill: parent
        radius: Theme.radius
        color: Theme.bg
        border.color: Theme.border
    }

    Column {
        id: all
        x: 14
        y: 14
        width: panel.width - 28
        spacing: 10

        Joint {
            id: joint
            width: parent.width
            height: 84
            split: 0.27
            swing: 7
            corner: 16
            gap: 9
            points: panel.phone ? panel.phone.seam : []
            closed: panel.there
            searching: panel.phone !== null && !panel.there
            missing: !panel.phone
            leftContent: AbstractButton {
                id: large
                anchors.fill: parent
                Accessible.name: "Open Symbolon"
                Tip { text: "Open Symbolon"; wanted: large.hovered }
                hoverEnabled: true
                onClicked: panel.open("overview")
                contentItem: Item {
                    Icon { anchors.centerIn: parent; iconName: "monitor"; size: parent.parent.hovered && !Theme.calm ? 30 : 28; color: Theme.pcMark }
                }
                background: null
            }
            rightContent: Item {
                anchors { fill: parent; margins: 14; leftMargin: 16; rightMargin: 16 }
                Column {
                    anchors { left: parent.left; right: level.left; rightMargin: 10; verticalCenter: parent.verticalCenter }
                    spacing: 2
                    Text { width: parent.width; text: panel.phone ? panel.phone.name : "No phone yet"; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 16; font.weight: Font.DemiBold; elide: Text.ElideRight }
                    Text {
                        width: parent.width
                        text: !panel.phone ? "Open the window to pair one" : panel.there ? (panel.phone.charging ? "Charging" : panel.phone.network.length > 0 ? panel.phone.network : "Connected") : panel.phone.absence
                        textFormat: Text.PlainText
                        color: Theme.textDim
                        font.pixelSize: 13
                        elide: Text.ElideRight
                    }
                }
                Text {
                    id: level
                    visible: panel.there && panel.phone.battery >= 0
                    width: visible ? implicitWidth : 0
                    anchors { right: parent.right; verticalCenter: parent.verticalCenter }
                    text: visible ? panel.phone.battery + "%" : ""
                    color: panel.there && panel.phone.battery <= 15 && !panel.phone.charging ? Theme.warning : Theme.text
                    font { pixelSize: 24; weight: Font.DemiBold; features: ({ tnum: 1 }) }
                }
            }
        }

        CallCard {
            visible: panel.phone !== null && panel.phone.calls.state.length > 0
            width: parent.width
            call: panel.phone ? panel.phone.calls : null
        }

        Row {
            id: quick
            visible: panel.phone !== null
            width: parent.width
            spacing: 6
            readonly property var actions: [
                { text: "Files", icon: "send", away: settings.waitFor != 0, run: () => panel.phone.transfers.chooseFiles() },
                { text: "Clipboard", icon: "clipboard", away: settings.waitFor != 0, run: () => share.sendClipboard(panel.phone) },
                { text: "Screen", icon: "phone", run: () => app.openMirror() },
                { text: panel.there && panel.phone.ringing ? "Stop" : "Ring", icon: "bell", stay: true, run: () => panel.phone.ring(!panel.phone.ringing) }
            ]
            Repeater {
                model: quick.actions.length
                QuickAction {
                    required property int index
                    readonly property var what: quick.actions[index]
                    enabled: panel.there || what.away === true
                    opacity: enabled ? 1 : 0.45
                    width: (quick.width - quick.spacing * (quick.actions.length - 1)) / quick.actions.length
                    text: what.text
                    iconName: what.icon
                    onClicked: {
                        const stay = what.stay === true
                        what.run()
                        if (!stay)
                            panel.done()
                    }
                }
            }
        }

        Rectangle {
            visible: panel.there && panel.media.active
            width: parent.width
            height: 72
            radius: Theme.radiusCard
            color: Theme.card
            Picture {
                id: cover
                x: 10
                anchors.verticalCenter: parent.verticalCenter
                width: 52
                height: 52
                radius: 10
                ground: Theme.card
                cache: false
                source: panel.media ? panel.media.cover : ""
                placeholder: Theme.plate
                Icon { visible: !cover.ready; anchors.centerIn: parent; iconName: "music"; size: 22; color: Theme.accent }
            }
            Column {
                anchors { left: cover.right; leftMargin: 12; right: play.left; rightMargin: 4; verticalCenter: parent.verticalCenter }
                spacing: 2
                Text { width: parent.width; text: panel.media ? panel.media.title || panel.media.app : ""; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 14; font.weight: Font.DemiBold; maximumLineCount: 1; elide: Text.ElideRight }
                Text { width: parent.width; text: panel.media ? panel.media.artist || "Playing on the phone" : ""; textFormat: Text.PlainText; color: Theme.textDim; font.pixelSize: 13; elide: Text.ElideRight }
            }
            Row {
                id: play
                anchors { right: parent.right; rightMargin: 8; verticalCenter: parent.verticalCenter }
                readonly property bool lengthy: panel.media && panel.media.lengthy
                IconButton { visible: play.lengthy; iconName: "back-10"; iconSize: 22; tip: "10 seconds back"; onClicked: panel.media.skip(-10000) }
                IconButton { visible: !play.lengthy; iconName: "previous"; tip: "Previous"; enabled: panel.media && panel.media.canPrevious; opacity: enabled ? 1 : 0.35; onClicked: panel.media.act("previous", 0) }
                IconButton { iconName: panel.media && panel.media.playing ? "pause" : "play"; iconSize: 21; tint: Theme.accent; tip: panel.media && panel.media.playing ? "Pause" : "Play"; onClicked: panel.media.act("play-pause", 0) }
                IconButton { visible: play.lengthy; iconName: "forward-10"; iconSize: 22; tip: "10 seconds forward"; onClicked: panel.media.skip(10000) }
                IconButton { visible: !play.lengthy; iconName: "next"; tip: "Next"; enabled: panel.media && panel.media.canNext; opacity: enabled ? 1 : 0.35; onClicked: panel.media.act("next", 0) }
            }
        }

        SwitchGrid {
            visible: panel.there
            width: parent.width
            phone: panel.phone ?? ({ controls: { state: {}, can: {}, waiting: [] } })
            most: 4
        }

        Rectangle {
            visible: panel.notes.length > 0 || panel.transfers.length > 0
            width: parent.width
            height: lines.height + 16
            radius: Theme.radiusCard
            color: Theme.card
            Column {
                id: lines
                x: 14
                y: 8
                width: parent.width - 28
                spacing: 2
                Repeater {
                    model: panel.transfers
                    TransferLine { required property var modelData; transfer: modelData; width: lines.width; owner: panel.phone.transfers }
                }
                Repeater {
                    model: panel.notes
                    NoticeLine { required property var modelData; width: lines.width; phone: panel.phone; note: modelData; onClicked: panel.open("notifications") }
                }
            }
        }

        Item {
            width: parent.width
            height: 36
            TextButton { id: more; x: -4; height: parent.height; flat: true; text: "Open Symbolon"; onClicked: panel.open("overview") }
            Row {
                anchors { right: parent.right; verticalCenter: parent.verticalCenter }
                spacing: 2
                IconButton { iconName: quiet.on ? "bell-off" : "bell"; tint: quiet.on ? Theme.accent : "transparent"; tip: quiet.on ? "Pop-ups are off " + quiet.text : "No pop-ups for an hour"; onClicked: quiet.on ? quiet.resume() : quiet.pause(60) }
                IconButton { iconName: "pointer"; tint: app.paused ? Theme.accent : "transparent"; tip: app.paused ? "Mouse and keyboard are paused" : "Pause mouse and keyboard"; onClicked: app.paused = !app.paused }
                IconButton { iconName: "settings"; tip: "Settings"; onClicked: panel.open("settings") }
            }
        }
    }
}
