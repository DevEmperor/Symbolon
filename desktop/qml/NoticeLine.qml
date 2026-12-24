import QtQuick
import QtQuick.Controls.Basic

// One notification of the phone in two lines
AbstractButton {
    id: line
    property var note
    property var phone

    implicitHeight: Math.max(44, words.height + 8)
    hoverEnabled: true
    Accessible.name: note.title + " " + note.text
    background: Rectangle { x: -8; width: parent.width + 16; radius: 12; color: line.hovered || line.visualFocus ? Theme.surface : "transparent" }
    contentItem: Item {
        Image {
            id: face
            anchors.verticalCenter: parent.verticalCenter
            width: 34
            height: 34
            sourceSize: Qt.size(68, 68)
            source: line.note.icon
        }
        Column {
            id: words
            anchors { left: face.right; leftMargin: 12; right: parent.right; rightMargin: line.hovered && line.note.clearable ? 34 : 0; verticalCenter: parent.verticalCenter }
            spacing: 1
            Item {
                width: parent.width
                height: who.height
                Text { id: who; width: parent.width - when.width - 8; text: line.note.title.length ? line.note.title : line.note.app; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 14; font.weight: Font.DemiBold; elide: Text.ElideRight }
                Text { id: when; anchors.right: parent.right; text: line.note.time; color: Theme.textFaint; font.pixelSize: 12 }
            }
            Text { width: parent.width; text: line.note.text.replace(/\s+/g, " "); textFormat: Text.PlainText; color: Theme.textDim; font.pixelSize: 13; elide: Text.ElideRight; maximumLineCount: 1 }
        }
        IconButton {
            visible: line.hovered && line.note.clearable
            anchors { right: parent.right; rightMargin: -4; verticalCenter: parent.verticalCenter }
            iconName: "close"
            tip: "Dismiss"
            onClicked: line.phone.notifications.dismiss(line.note.key)
        }
    }
}
