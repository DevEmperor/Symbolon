import QtQuick
import QtQuick.Controls.Basic

// Everything that was copied lately, as notes on a wall
Item {
    id: page
    readonly property var list: {
        const words = field.text.toLowerCase()
        return clips.list.filter(c => (only === "" || (only === "phone" ? c.from.length > 0 : only === "image" ? c.kind === "image" : c.kind === "link")) && (words.length === 0 || c.text.toLowerCase().indexOf(words) >= 0))
    }
    property string only: ""

    PageTitle {
        id: head
        width: parent.width
        title: "Clipboard"
        TextButton { visible: clips.list.some(c => !c.pinned); implicitHeight: 32; flat: true; text: "Clear"; onClicked: empty.open() }
    }
    Flow {
        id: filters
        visible: clips.list.length > 0
        anchors { left: parent.left; leftMargin: 26; right: parent.right; rightMargin: 20; top: head.bottom; topMargin: 2 }
        spacing: 8
        Field { id: field; width: page.width < 640 ? parent.width : 260; iconName: "search"; placeholderText: "Search" }
        Choice {
            options: [{ id: "", text: "All" }, { id: "link", text: "Links" }, { id: "image", text: "Pictures" }, { id: "phone", text: "From the phone" }]
            chosen: page.only
            onPicked: id => page.only = id
        }
    }
    Empty {
        visible: clips.list.length === 0
        y: page.height * 0.32
        iconName: "clipboard"
        title: settings.clipHistory ? "Nothing copied yet" : "The history is switched off"
        text: settings.clipHistory ? "Texts, links and pictures that you copy on this PC or on the phone are collected here. Passwords from password managers are left out." : "Copied texts still go from one device to the other, but nothing is kept"
        action: settings.clipHistory ? "" : "Switch it on"
        onClicked: settings.clipHistory = true
    }

    GridView {
        id: wall
        visible: clips.list.length > 0
        anchors { left: parent.left; leftMargin: 20; right: parent.right; rightMargin: 14; top: filters.bottom; topMargin: 12; bottom: parent.bottom }
        clip: true
        readonly property int across: Math.max(1, Math.floor(width / 230))
        cellWidth: width / across
        cellHeight: 148
        bottomMargin: 16
        boundsBehavior: Flickable.StopAtBounds
        ScrollBar.vertical: Bar {}
        model: page.list
        delegate: Item {
            id: cell
            required property var modelData
            readonly property var clip: modelData
            readonly property bool phone: clip.from.length > 0
            width: wall.cellWidth
            height: wall.cellHeight
            AbstractButton {
                id: note
                anchors { fill: parent; margins: 6 }
                hoverEnabled: true
                padding: 0
                property bool copied: false
                Accessible.name: "Copy " + (cell.clip.kind === "image" ? "picture" : cell.clip.text)
                onClicked: { clips.copy(cell.clip.id); copied = true; back.restart() }
                TapHandler { acceptedButtons: Qt.RightButton; onTapped: { menu.one = cell.clip; menu.popup() } }
                Timer { id: back; interval: 1400; onTriggered: note.copied = false }
                background: Rectangle {
                    radius: Theme.radiusCard
                    color: cell.phone ? (note.hovered ? Theme.phoneTile : Theme.phone) : (note.hovered ? Theme.pcTile : Theme.pc)
                    border { width: note.visualFocus ? 2 : 0; color: Theme.accent }
                    Behavior on color { ColorAnimation { duration: Theme.animFast } }
                }
                contentItem: Item {
                    Picture {
                        visible: cell.clip.kind === "image"
                        anchors { left: parent.left; right: parent.right; top: parent.top; bottom: foot.top; margins: 8; bottomMargin: 2 }
                        radius: 10
                        ground: note.background.color
                        placeholder: "transparent"
                        source: cell.clip.picture
                    }
                    Text {
                        visible: cell.clip.kind !== "image"
                        anchors { left: parent.left; right: parent.right; top: parent.top; bottom: foot.top; margins: 14; bottomMargin: 2 }
                        text: cell.clip.text
                        textFormat: Text.PlainText
                        color: cell.clip.kind === "link" ? Theme.accent : Theme.text
                        font.pixelSize: cell.clip.text.length < 24 ? 18 : 13
                        font.weight: cell.clip.text.length < 24 ? Font.DemiBold : Font.Normal
                        lineHeight: 1.2
                        wrapMode: Text.Wrap
                        elide: Text.ElideRight
                        clip: true
                    }
                    Rectangle {
                        visible: cell.clip.kind === "color"
                        anchors { right: parent.right; top: parent.top; margins: 12 }
                        width: 34
                        height: 34
                        radius: 10
                        color: cell.clip.kind === "color" ? cell.clip.text : "transparent"
                    }
                    Item {
                        id: foot
                        anchors { left: parent.left; right: parent.right; bottom: parent.bottom; leftMargin: 14; rightMargin: 8; bottomMargin: 6 }
                        height: 34
                        Icon { id: where; anchors.verticalCenter: parent.verticalCenter; iconName: note.copied ? "check" : cell.phone ? "phone" : "monitor"; size: 15; color: cell.phone ? Theme.phoneMark : Theme.pcMark }
                        Text {
                            anchors { left: where.right; leftMargin: 7; right: tools.visible ? tools.left : parent.right; verticalCenter: parent.verticalCenter }
                            text: note.copied ? "Copied" : cell.clip.time
                            color: Theme.textDim
                            font.pixelSize: 12
                            elide: Text.ElideRight
                        }
                        Row {
                            id: tools
                            visible: note.hovered || note.visualFocus || cell.clip.pinned
                            anchors { right: parent.right; verticalCenter: parent.verticalCenter }
                            IconButton { visible: note.hovered && app.current !== null; iconName: "send"; iconSize: 16; tip: "Send to the phone"; onClicked: share.sendClip(app.current, cell.clip.id) }
                            IconButton { visible: note.hovered; iconName: "trash"; iconSize: 16; tip: "Remove"; onClicked: clips.remove(cell.clip.id) }
                            IconButton { iconName: "pin"; iconSize: 16; tip: cell.clip.pinned ? "Unpin" : "Pin"; tint: cell.clip.pinned ? Theme.accent : "transparent"; onClicked: clips.pin(cell.clip.id, !cell.clip.pinned) }
                        }
                    }
                }
            }
        }
    }
    PopupMenu {
        id: menu
        property var one: ({})
        PopupItem { text: "Copy"; iconName: "copy"; onTriggered: clips.copy(menu.one.id) }
        PopupItem { text: "Send to the phone"; iconName: "send"; enabled: app.current !== null && app.current.connected; onTriggered: share.sendClip(app.current, menu.one.id) }
        PopupItem { text: menu.one.pinned ? "Unpin" : "Pin"; iconName: "pin"; onTriggered: clips.pin(menu.one.id, !menu.one.pinned) }
        PopupItem { text: "Remove"; iconName: "trash"; onTriggered: clips.remove(menu.one.id) }
    }
    Question {
        id: empty
        title: "Clear the clipboard history?"
        text: "What is pinned stays"
        accept: "Clear"
        onAccepted: clips.clear()
    }
}
