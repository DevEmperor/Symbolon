import QtQuick
import QtQuick.Controls.Basic

// The apps of the phone, laid out as on the phone itself
Item {
    id: page
    readonly property var phone: app.current
    readonly property var apps: phone.apps
    // they open in windows of their own if the helper is there
    readonly property bool windows: phone.can.helper === "yes" && phone.can.windows === "yes"
    readonly property bool hinted: phone.connected && phone.can.windows === "yes" && ((phone.can.helper === "none" && settings.helperHint) || phone.can.helper === "gone")
    readonly property string wanted: field.text.trim().toLowerCase()
    readonly property var found: {
        if (wanted.length === 0)
            return apps.list
        const begins = a => a.name.toLowerCase().split(/\s+/).some(w => w.startsWith(wanted))
        return apps.list.filter(begins).concat(apps.list.filter(a => !begins(a) && a.name.toLowerCase().indexOf(wanted) >= 0))
    }

    property var watched: null
    function watch(which) {
        if (watched)
            watched.watch(false)
        watched = which
        if (watched)
            watched.watch(true)
    }
    onAppsChanged: if (watched) watch(apps)
    Component.onCompleted: { watch(apps); field.forceActiveFocus() }
    Component.onDestruction: if (watched) watched.watch(false)

    Missing {
        id: missing
        y: page.height * 0.36
        need: "apps"
        permission: "to list its apps"
    }
    PageTitle {
        id: head
        width: parent.width
        title: "Apps"
        IconButton {
            visible: !missing.blocked
            iconName: "plus"
            label: "Install an app"
            tip: "Install an app from an APK file on this PC"
            onClicked: page.apps.chooseInstaller()
        }
    }

    Rectangle {
        id: board
        visible: !missing.blocked
        anchors { left: parent.left; right: parent.right; top: head.bottom; bottom: parent.bottom; leftMargin: 20; rightMargin: 20; topMargin: 2; bottomMargin: 20 }
        radius: 26
        color: Qt.tint(Theme.card, Qt.rgba(Theme.phone.r, Theme.phone.g, Theme.phone.b, 0.45))

        Field {
            id: field
            anchors { horizontalCenter: parent.horizontalCenter; top: parent.top; topMargin: 18 }
            width: Math.min(420, parent.width - 48)
            iconName: "search"
            placeholderText: "Search the apps of the phone"
            onAccepted: if (page.found.length > 0) page.apps.open(page.found[0].id)
            Keys.onShortcutOverride: event => event.accepted = event.key === Qt.Key_Escape && text.length > 0
            Keys.onEscapePressed: clear()
        }
        GridView {
            id: grid
            anchors { left: parent.left; right: parent.right; top: field.bottom; bottom: news.visible ? news.top : hint.visible ? hint.top : parent.bottom; margins: 14; topMargin: 14 }
            clip: true
            readonly property int across: Math.max(3, Math.floor(width / 108))
            cellWidth: width / across
            cellHeight: 104
            boundsBehavior: Flickable.StopAtBounds
            ScrollBar.vertical: Bar {}
            model: page.found
            // the page keeps its place when a picture or a pin changes
            property real kept: 0
            onContentYChanged: if (contentY > 0) kept = contentY
            onMovementEnded: kept = contentY
            onModelChanged: Qt.callLater(() => contentY = Math.min(kept, Math.max(0, contentHeight - height)))
            delegate: Item {
                id: cell
                required property var modelData
                readonly property var it: modelData
                width: grid.cellWidth
                height: grid.cellHeight
                AbstractButton {
                    id: tile
                    anchors { fill: parent; margins: 3 }
                    hoverEnabled: true
                    padding: 0
                    Accessible.name: "Open " + cell.it.name
                    Tip { text: cell.it.name; wanted: tile.hovered && label.truncated }
                    onClicked: page.apps.open(cell.it.id)
                    background: Rectangle {
                        radius: 18
                        color: tile.pressed ? Qt.darker(Theme.phoneTile, 1.06) : tile.hovered ? Theme.phoneTile : "transparent"
                        border { width: tile.visualFocus ? 2 : 0; color: Theme.accent }
                        Behavior on color { ColorAnimation { duration: Theme.animFast } }
                    }
                    contentItem: Item {
                        Image {
                            id: sign
                            anchors { horizontalCenter: parent.horizontalCenter; top: parent.top; topMargin: 11 }
                            width: 48
                            height: 48
                            sourceSize: Qt.size(96, 96)
                            source: page.apps.icons[cell.it.id] ?? ""
                            mipmap: true
                            opacity: status === Image.Ready ? 1 : 0
                            Behavior on opacity { NumberAnimation { duration: Theme.anim } }
                        }
                        Rectangle {
                            visible: sign.status !== Image.Ready
                            anchors.fill: sign
                            radius: 15
                            color: Theme.phoneTile
                        }
                        Text {
                            id: label
                            anchors { left: parent.left; right: parent.right; top: sign.bottom; topMargin: 7; leftMargin: 6; rightMargin: 6 }
                            text: cell.it.name
                            textFormat: Text.PlainText
                            color: Theme.text
                            font.pixelSize: 13
                            horizontalAlignment: Text.AlignHCenter
                            elide: Text.ElideRight
                        }
                        Icon {
                            visible: cell.it.pinned
                            anchors { left: sign.right; leftMargin: 4; top: sign.top }
                            iconName: "pin"
                            size: 12
                            color: Theme.phoneMark
                        }
                    }
                    TapHandler { acceptedButtons: Qt.RightButton; onTapped: { menu.it = cell.it; menu.popup() } }
                    IconButton {
                        visible: tile.hovered
                        anchors { right: parent.right; top: parent.top; margins: 1 }
                        implicitWidth: 28
                        implicitHeight: 28
                        iconName: "more"
                        iconSize: 16
                        tip: "More"
                        onClicked: { menu.it = cell.it; menu.popup() }
                    }
                }
            }
        }
        Text {
            visible: page.apps.loaded && page.found.length === 0
            anchors.centerIn: parent
            text: "No app is called that"
            color: Theme.textDim
            font.pixelSize: 15
        }
        BusyDots { visible: !page.apps.loaded; anchors.centerIn: parent }
        Rectangle {
            id: news
            visible: page.apps.news.length > 0
            anchors { left: parent.left; right: parent.right; bottom: parent.bottom; margins: 14 }
            height: 40
            radius: 13
            color: Theme.phoneTile
            Text {
                anchors { left: parent.left; right: parent.right; verticalCenter: parent.verticalCenter; margins: 14 }
                text: page.apps.news
                textFormat: Text.PlainText
                color: Theme.text
                font.pixelSize: 13
                horizontalAlignment: Text.AlignHCenter
                elide: Text.ElideRight
            }
        }
        Rectangle {
            id: hint
            visible: page.hinted && !news.visible
            anchors { left: parent.left; right: parent.right; bottom: parent.bottom; margins: 14 }
            height: Math.max(52, hintText.implicitHeight + 22)
            radius: 15
            color: Theme.phoneTile
            Icon { id: hintSign; anchors { left: parent.left; leftMargin: 16; verticalCenter: parent.verticalCenter } iconName: "open"; size: 18; color: Theme.phoneMark }
            Text {
                id: hintText
                anchors { left: hintSign.right; leftMargin: 12; right: hintButtons.left; rightMargin: 12; verticalCenter: parent.verticalCenter }
                text: page.phone.can.helper === "gone" ? "The helper on the phone is not running, so apps do not open in windows" : "Apps can open in windows of their own, for which the phone needs a helper"
                color: Theme.text
                font.pixelSize: 13
                wrapMode: Text.WordWrap
            }
            Row {
                id: hintButtons
                anchors { right: parent.right; rightMargin: 9; verticalCenter: parent.verticalCenter }
                spacing: 4
                TextButton { implicitHeight: 34; text: page.phone.can.helper === "gone" ? "Start again" : "Set up"; onClicked: app.askForHelper(page.phone) }
                IconButton { visible: page.phone.can.helper !== "gone"; iconName: "close"; iconSize: 15; tip: "Do not show this again"; onClicked: settings.helperHint = false }
            }
        }
        PopupMenu {
            id: menu
            property var it: null
            property bool listed: false
            onAboutToShow: listed = app.inMenu(page.phone, it.id)
            PopupItem { visible: page.windows; height: visible ? implicitHeight : 0; text: "Open in a window"; iconName: "open"; onTriggered: page.apps.window(menu.it.id) }
            PopupItem { text: page.windows ? "Show the screen of the phone" : "Open and show it here"; iconName: "cast"; onTriggered: page.apps.show(menu.it.id) }
            PopupItem { text: "Open on the phone"; iconName: "phone"; onTriggered: page.apps.start(menu.it.id) }
            PopupItem { text: menu.it && menu.it.pinned ? "Unpin" : "Pin to the top"; iconName: "pin"; onTriggered: page.apps.pin(menu.it.id, !menu.it.pinned) }
            PopupItem { text: menu.listed ? "Remove from the start menu" : "Add to the start menu"; iconName: "monitor"; onTriggered: app.putInMenu(page.phone, menu.it.id, menu.it.name, !menu.listed) }
            PopupItem { text: "App info on the phone"; iconName: "info"; onTriggered: page.apps.act(menu.it.id, "info") }
            PopupItem { visible: menu.it !== null && menu.it.own; height: visible ? implicitHeight : 0; text: "Uninstall"; iconName: "trash"; onTriggered: page.apps.act(menu.it.id, "remove") }
        }
    }
}
