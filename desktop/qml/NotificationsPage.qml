import QtQuick
import QtQuick.Controls.Basic
import Symbolon

// The notifications that are on the phone at the moment, what runs there, and what was there earlier
Item {
    id: page
    readonly property var phone: app.current
    readonly property var list: phone.notifications.list
    readonly property var live: settings.showLive ? phone.notifications.live : []
    readonly property var earlier: phone.notifications.earlier
    readonly property bool looksBack: app.page === "notifications/earlier" && earlier.length > 0
    readonly property var found: {
        const wanted = search.text.trim().toLowerCase()
        return wanted.length === 0 ? earlier : earlier.filter(n => (n.app + "\n" + n.title + "\n" + n.text).toLowerCase().indexOf(wanted) >= 0)
    }
    // answers that are being written, by key: an entry that is scrolled away does not exist for a while
    readonly property var answers: ({})
    // longer lines would be hard to read
    readonly property int widest: 860

    PageTitle {
        id: head
        width: parent.width
        title: "Notifications"
        TextButton {
            visible: page.looksBack || page.list.some(n => n.clearable)
            implicitHeight: 32
            flat: true
            text: page.looksBack ? "Clear" : "Dismiss all"
            onClicked: page.looksBack ? page.phone.notifications.forget() : page.phone.notifications.dismissAll()
        }
        IconButton {
            id: moon
            iconName: quiet.on ? "bell-off" : "moon"
            tint: quiet.on ? Theme.accent : "transparent"
            label: !head.roomy ? "" : quiet.on ? "Paused " + quiet.text : "Pause pop-ups"
            tip: quiet.on ? "No pop-ups " + quiet.text + ", a click ends that" : "Show no pop-ups of the phone for a while"
            onClicked: quiet.on ? quiet.resume() : pauseMenu.popup(moon, moon.width - pauseMenu.implicitWidth, moon.height)
        }
    }
    PopupMenu {
        id: pauseMenu
        PopupItem { text: "For 30 minutes"; iconName: "clock"; onTriggered: quiet.pause(30) }
        PopupItem { text: "For 2 hours"; iconName: "clock"; onTriggered: quiet.pause(120) }
        PopupItem { text: "Until 7 in the morning"; iconName: "sun"; onTriggered: quiet.pauseUntilMorning() }
        PopupItem { text: "Until I end it"; iconName: "bell-off"; onTriggered: quiet.pause(0) }
    }

    Item {
        id: bar
        visible: !missing.blocked && page.earlier.length > 0
        anchors { left: parent.left; right: parent.right; leftMargin: 26; rightMargin: 26; top: head.bottom }
        height: visible ? 48 : 0
        Choice {
            id: when
            options: [{ id: false, text: page.list.length > 0 ? "Now (" + page.list.length + ")" : "Now" }, { id: true, text: "Earlier" }]
            chosen: page.looksBack
            onPicked: id => app.page = id ? "notifications/earlier" : "notifications"
        }
        Field {
            id: search
            visible: page.looksBack
            anchors { left: when.right; leftMargin: 14 }
            width: Math.min(parent.width, page.widest) - when.width - 14
            implicitHeight: 36
            iconName: "search"
            placeholderText: "Search"
            onVisibleChanged: if (!visible) clear()
        }
    }
    Missing {
        id: missing
        y: page.height * 0.36
        need: "notifications"
        permission: "to read notifications"
    }
    Empty {
        visible: !missing.blocked && !page.looksBack && page.list.length === 0 && page.live.length === 0
        y: page.height * 0.3
        iconName: "bell"
        title: "No notifications"
        text: "What appears on " + page.phone.name + " is shown here as well"
    }
    Empty {
        visible: !missing.blocked && page.looksBack && page.found.length === 0
        y: page.height * 0.3
        iconName: "search"
        title: "Nothing found"
        text: "None of the earlier notifications contains this"
    }

    // --- earlier ---------------------------------------------------------------------------------------------
    ListView {
        id: pastView
        visible: !missing.blocked && page.looksBack
        anchors { left: parent.left; right: parent.right; top: bar.bottom; bottom: parent.bottom; leftMargin: 18 }
        clip: true
        boundsBehavior: Flickable.StopAtBounds
        ScrollBar.vertical: Bar {}
        bottomMargin: 20
        model: SyncedList { list: page.looksBack ? page.found.map(n => Object.assign({}, n, { key: String(n.id) })) : [] }
        delegate: Column {
            id: old
            required property var modelData
            required property int index
            readonly property var before: index > 0 ? page.found[index - 1] : null
            width: Math.min(pastView.width - 24, page.widest + 16)
            Text {
                visible: !old.before || old.before.day !== old.modelData.day
                leftPadding: 8
                topPadding: old.index === 0 ? 6 : 18
                bottomPadding: 6
                text: old.modelData.day
                color: Theme.textDim
                font.pixelSize: 13
                font.weight: Font.DemiBold
            }
            AbstractButton {
                id: oldRow
                property bool open: false
                width: parent.width
                implicitHeight: oldWords.height + 20
                hoverEnabled: true
                Accessible.name: old.modelData.title + " " + old.modelData.text
                onClicked: open = !open
                TapHandler { acceptedButtons: Qt.RightButton; onTapped: menu.show(old.modelData, null) }
                background: Rectangle { radius: Theme.radiusSmall + 3; color: oldRow.pressed ? Theme.surfacePressed : oldRow.hovered || oldRow.visualFocus ? Theme.surface : "transparent" }
                contentItem: Item {
                    Image { id: oldFace; x: 8; y: 12; width: 32; height: 32; source: old.modelData.icon; sourceSize: Qt.size(64, 64); fillMode: Image.PreserveAspectFit }
                    Column {
                        id: oldWords
                        anchors { left: oldFace.right; leftMargin: 14; right: parent.right; rightMargin: oldTools.visible ? 78 : 8 }
                        y: 10
                        spacing: 2
                        Item {
                            width: parent.width
                            height: oldName.height
                            Text { id: oldName; width: parent.width - (oldTools.visible ? 0 : oldTime.width + 10); text: old.modelData.title.length ? old.modelData.title : old.modelData.app; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 14; font.weight: Font.Medium; maximumLineCount: 1; elide: Text.ElideRight }
                            Text { id: oldTime; visible: !oldTools.visible; anchors { right: parent.right; baseline: oldName.baseline }
                                text: old.modelData.title.length && old.modelData.title !== old.modelData.app ? old.modelData.app + ", " + old.modelData.clock : old.modelData.clock; color: Theme.textFaint; font.pixelSize: 12 }
                        }
                        Text {
                            visible: text.length > 0
                            width: parent.width
                            text: oldRow.open ? old.modelData.text : old.modelData.text.replace(/\s+/g, " ")
                            textFormat: Text.PlainText
                            color: Theme.textDim
                            font.pixelSize: 13
                            wrapMode: oldRow.open ? Text.Wrap : Text.NoWrap
                            maximumLineCount: oldRow.open ? 40 : 1
                            elide: Text.ElideRight
                        }
                    }
                    Row {
                        id: oldTools
                        visible: oldRow.hovered || oldRow.visualFocus
                        anchors { right: parent.right; rightMargin: 4; top: parent.top; topMargin: 6 }
                        IconButton { iconName: "copy"; tip: "Copy the text"; onClicked: app.copyText([old.modelData.title, old.modelData.text].filter(t => t.length > 0).join("\n")) }
                        IconButton {
                            id: oldMore
                            iconName: "more"
                            tip: "More"
                            onClicked: menu.show(old.modelData, oldMore)
                        }
                    }
                }
            }
        }
    }

    // --- now -------------------------------------------------------------------------------------------------
    ListView {
        id: view
        visible: !missing.blocked && !page.looksBack
        anchors { left: parent.left; right: parent.right; top: bar.bottom; bottom: parent.bottom; leftMargin: 26 }
        // what appears on top may not push itself out of sight
        property bool atTop: true
        onMovementStarted: atTop = false
        onMovementEnded: atTop = atYBeginning
        header: Item {
            width: Math.min(view.width - 26, page.widest)
            height: page.live.length > 0 ? running.height + 16 : 0
            onHeightChanged: if (view.atTop) Qt.callLater(view.positionViewAtBeginning)
            visible: page.live.length > 0
            Rectangle {
                width: parent.width
                height: running.height
                radius: Theme.radiusCard
                color: Theme.plate
                Column {
                    id: running
                    x: 16
                    width: parent.width - 32
                    topPadding: 8
                    bottomPadding: 8
                    Repeater {
                        model: SyncedList { list: page.live; key: "key" }
                        LiveRow { required property var modelData; entry: modelData }
                    }
                }
            }
        }
        clip: true
        model: SyncedList { list: page.list }
        boundsBehavior: Flickable.StopAtBounds
        ScrollBar.vertical: Bar {}
        bottomMargin: 20
        delegate: Item {
            id: entry
            required property var modelData
            property bool replying: false
            required property int index
            // what comes from the same app stands together as one piece
            readonly property bool first: index === 0 || (page.list[index - 1] ?? {}).app !== modelData.app
            readonly property bool last: index >= page.list.length - 1 || (page.list[index + 1] ?? {}).app !== modelData.app
            width: Math.min(view.width - 26, page.widest)
            height: body.height + 30 + (last ? 10 : 1)
            TapHandler { acceptedButtons: Qt.RightButton; onTapped: menu.show(entry.modelData, null) }

            Rectangle {
                anchors { fill: parent; bottomMargin: entry.last ? 10 : 1 }
                topLeftRadius: entry.first ? Theme.radiusCard : 0
                topRightRadius: topLeftRadius
                bottomLeftRadius: entry.last ? Theme.radiusCard : 0
                bottomRightRadius: bottomLeftRadius
                color: Theme.card
            }
            Image {
                id: picture
                x: 16
                y: 16
                width: 38
                height: 38
                source: entry.modelData.icon
                sourceSize: Qt.size(76, 76)
                fillMode: Image.PreserveAspectFit
            }
            Column {
                id: body
                anchors { left: picture.right; leftMargin: 14; right: tools.left; rightMargin: 8 }
                y: 15
                spacing: 3
                Text {
                    width: parent.width
                    text: entry.modelData.title.length ? entry.modelData.title : entry.modelData.app
                    textFormat: Text.PlainText
                    color: Theme.text
                    font.pixelSize: 14
                    font.weight: Font.DemiBold
                    maximumLineCount: 1
                    elide: Text.ElideRight
                }
                Text {
                    visible: text.length > 0
                    width: parent.width
                    text: entry.modelData.text
                    textFormat: Text.PlainText
                    color: Theme.textDim
                    font.pixelSize: 13
                    lineHeight: 1.2
                    wrapMode: Text.Wrap
                    maximumLineCount: 8
                    elide: Text.ElideRight
                }
                Text {
                    width: parent.width
                    text: entry.modelData.app + ", " + entry.modelData.time
                    textFormat: Text.PlainText
                    color: Theme.textFaint
                    font.pixelSize: 12
                    elide: Text.ElideRight
                }
                Flow {
                    width: parent.width + 10
                    x: entry.modelData.reply.length === 0 && entry.modelData.code.length > 0 ? 0 : -10  // only the first one with a colour begins at the text
                    topPadding: 4
                    spacing: 2
                    visible: !entry.replying && (entry.modelData.reply.length > 0 || entry.modelData.actions.length > 0 || entry.modelData.code.length > 0)
                    TextButton {
                        visible: entry.modelData.reply.length > 0
                        implicitHeight: 32
                        flat: true
                        text: entry.modelData.replyLabel.length > 0 ? entry.modelData.replyLabel : "Reply"
                        iconName: "reply"
                        onClicked: {
                            entry.replying = true
                            answer.forceActiveFocus()
                        }
                    }
                    TextButton {
                        visible: entry.modelData.code.length > 0
                        implicitHeight: 32
                        emphasized: true
                        text: "Copy " + entry.modelData.code
                        iconName: "copy"
                        onClicked: app.copyText(entry.modelData.code)
                    }
                    Repeater {
                        model: entry.modelData.actions
                        TextButton {
                            required property var modelData
                            implicitHeight: 32
                            flat: true
                            text: modelData.label
                            onClicked: page.phone.notifications.act(entry.modelData.key, modelData.index)
                        }
                    }
                }
                Row {
                    visible: entry.replying
                    width: parent.width
                    topPadding: 6
                    spacing: 6
                    Field {
                        id: answer
                        width: parent.width - send.width - 6
                        placeholderText: entry.modelData.reply
                        Component.onCompleted: {
                            text = page.answers[entry.modelData.key] ?? ""
                            entry.replying = text.length > 0
                        }
                        onTextChanged: if (entry.replying) page.answers[entry.modelData.key] = text
                        Keys.onShortcutOverride: event => event.accepted = event.key === Qt.Key_Escape
                        Keys.onEscapePressed: {
                            clear()
                            entry.replying = false
                        }
                        onAccepted: send.clicked()
                    }
                    IconButton {
                        id: send
                        implicitWidth: 38
                        implicitHeight: 38
                        iconName: "plane"
                        tip: "Send"
                        enabled: answer.text.trim().length > 0
                        onClicked: {
                            page.phone.notifications.reply(entry.modelData.key, answer.text)
                            answer.clear()
                            entry.replying = false
                        }
                    }
                }
            }
            Row {
                id: tools
                anchors { right: parent.right; rightMargin: 8 }
                y: 9
                IconButton {
                    id: more
                    iconName: "more"
                    tip: "More"
                    onClicked: menu.show(entry.modelData, more)
                }
                IconButton {
                    visible: entry.modelData.clearable
                    iconName: "close"
                    tip: "Dismiss"
                    onClicked: page.phone.notifications.dismiss(entry.modelData.key)
                }
            }
        }
    }

    PopupMenu {
        id: menu
        property var one: ({})       // the notification
        readonly property string app: one.app ?? ""
        readonly property bool opens: page.phone.can.helper === "yes" && page.phone.can.windows === "yes" && (one.package ?? "").length > 0
        readonly property bool there: page.list.some(n => n.key === one.key && n.clearable)
        function show(which, button) {
            one = which
            if (button)
                popup(button, button.width - implicitWidth, button.height)
            else
                popup()
        }
        readonly property string rule: settings.hiddenApps.indexOf(app) >= 0 ? "hidden" : settings.quietApps.indexOf(app) >= 0 ? "quiet" : "all"
        function choose(rule) {
            settings.setListed("quietApps", app, rule === "quiet")
            settings.setListed("hiddenApps", app, rule === "hidden")
        }
        PopupItem { visible: menu.opens; iconName: "open"; text: "Open " + menu.app + " here"; onTriggered: page.phone.apps.openNamed(menu.one.package) }
        PopupItem { iconName: "copy"; text: "Copy the text"; onTriggered: app.copyText([menu.one.title, menu.one.text].filter(t => t.length > 0).join("\n")) }
        PopupItem { visible: menu.there; iconName: "close"; text: "Dismiss"; onTriggered: page.phone.notifications.dismiss(menu.one.key) }
        PopupLine {}
        PopupItem { iconName: "bell"; text: menu.app + " with pop-ups"; chosen: menu.rule === "all"; onTriggered: menu.choose("all") }
        PopupItem { iconName: "bell-off"; text: "Without pop-ups"; chosen: menu.rule === "quiet"; onTriggered: menu.choose("quiet") }
        PopupItem { iconName: "eye-off"; text: "Not on this PC"; chosen: menu.rule === "hidden"; onTriggered: menu.choose("hidden") }
    }
}
