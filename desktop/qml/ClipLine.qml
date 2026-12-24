import QtQuick
import QtQuick.Controls.Basic

// Something that was copied, in one line: a click copies it again
AbstractButton {
    id: line
    property var clip
    property color ground: Theme.card
    property bool copied: false

    implicitHeight: 38
    hoverEnabled: true
    padding: 0
    Accessible.name: "Copy " + (clip.kind === "image" ? "picture" : clip.text)
    onClicked: {
        clips.copy(clip.id)
        copied = true
        back.restart()
    }
    Timer { id: back; interval: 1400; onTriggered: line.copied = false }
    background: Rectangle { x: -8; width: parent.width + 16; radius: 10; color: line.pressed ? Theme.surfacePressed : line.hovered || line.visualFocus ? Theme.surface : "transparent" }
    contentItem: Item {
        Icon {
            id: sign
            visible: line.clip.kind !== "image" && line.clip.kind !== "color"
            anchors.verticalCenter: parent.verticalCenter
            width: 26
            iconName: line.copied ? "check" : line.clip.kind === "link" ? "link" : line.clip.from.length > 0 ? "phone" : "text"
            size: 17
            color: line.copied ? Theme.accent : line.clip.from.length > 0 ? Theme.phoneMark : Theme.pcMark
        }
        Picture {
            visible: line.clip.kind === "image"
            anchors.verticalCenter: parent.verticalCenter
            width: 40
            height: 28
            radius: 6
            ground: line.hovered ? Qt.tint(line.ground, Theme.surface) : line.ground
            source: line.clip.picture
        }
        Rectangle {
            visible: line.clip.kind === "color"
            anchors.verticalCenter: parent.verticalCenter
            width: 20
            height: 20
            radius: 6
            color: line.clip.kind === "color" ? line.clip.text : "transparent"
            border.color: Theme.border
        }
        Text {
            anchors { left: parent.left; leftMargin: line.clip.kind === "image" ? 52 : 34; right: tools.visible ? tools.left : pin.visible ? pin.left : parent.right; rightMargin: 6; verticalCenter: parent.verticalCenter }
            text: line.copied ? "Copied" : line.clip.kind === "image" ? "Picture" : line.clip.text.replace(/\s+/g, " ")
            textFormat: Text.PlainText
            color: Theme.text
            font.pixelSize: 13
            elide: Text.ElideRight
        }
        Icon {
            id: pin
            visible: line.clip.pinned && !tools.visible
            anchors { right: parent.right; verticalCenter: parent.verticalCenter }
            iconName: "pin"
            size: 15
            color: Theme.accent
        }
        Row {
            id: tools
            visible: line.hovered || line.visualFocus || line.activeFocus
            anchors { right: parent.right; rightMargin: -4; verticalCenter: parent.verticalCenter }
            IconButton { visible: app.current && app.current.connected; iconName: "send"; iconSize: 16; tip: "Send to the phone"; onClicked: share.sendClip(app.current, line.clip.id) }
            IconButton { iconName: "pin"; iconSize: 16; tip: line.clip.pinned ? "Unpin" : "Pin"; tint: line.clip.pinned ? Theme.accent : "transparent"; onClicked: clips.pin(line.clip.id, !line.clip.pinned) }
        }
    }
}
