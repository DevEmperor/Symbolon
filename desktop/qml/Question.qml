import QtQuick
import QtQuick.Controls.Basic

// A question in the middle of the window
Popup {
    id: dialog
    property string title
    property string text
    property string accept
    property string refuse: "Cancel"
    property bool possible: true
    default property alias content: extra.data
    signal accepted

    parent: Overlay.overlay
    anchors.centerIn: parent
    width: Math.min(420, parent ? parent.width - 40 : 420)
    padding: 22
    modal: true
    focus: true
    Overlay.modal: Rectangle { color: "#99000000"; radius: Theme.radius }
    background: Rectangle {
        radius: Theme.radius
        color: Theme.raised
        border.color: Theme.border
    }
    contentItem: Column {
        spacing: 12
        Text {
            width: parent.width
            text: dialog.title
            color: Theme.text
            font.pixelSize: 17
            font.weight: Font.DemiBold
            wrapMode: Text.WordWrap
        }
        Note {
            visible: text.length > 0
            width: parent.width
            text: dialog.text
        }
        Column {
            id: extra
            width: parent.width
            spacing: 10
        }
        Row {
            anchors.right: parent.right
            topPadding: 6
            spacing: 8
            TextButton {
                text: dialog.refuse
                onClicked: dialog.close()
            }
            TextButton {
                text: dialog.accept
                emphasized: true
                enabled: dialog.possible
                onClicked: {
                    dialog.close()
                    dialog.accepted()
                }
            }
        }
    }
}
