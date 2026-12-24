import QtQuick
import QtQuick.Controls.Basic

// One transfer with its progress
AbstractButton {
    id: line
    property var transfer
    property var owner
    readonly property bool done: transfer.state === "done"
    readonly property bool running: transfer.state === "running"
    readonly property bool waiting: transfer.state === "waiting"

    implicitHeight: 50
    hoverEnabled: true
    padding: 0
    Accessible.name: transfer.title + ", " + transfer.detail
    onClicked: if (done && transfer.files) transfer.open()
    background: Rectangle { x: -8; width: parent.width + 16; radius: 12; color: line.done && line.transfer.files && (line.hovered || line.visualFocus) ? Theme.surface : "transparent" }
    contentItem: Item {
        // where it comes from is the colour of where it is
        Rectangle {
            id: sign
            anchors.verticalCenter: parent.verticalCenter
            width: 34
            height: 34
            radius: 10
            color: line.transfer.incoming ? Theme.phone : Theme.pc
            Icon { anchors.centerIn: parent; iconName: line.waiting ? "clock" : line.transfer.incoming ? "receive" : "send"; size: 17; color: line.transfer.incoming ? Theme.phoneMark : Theme.pcMark }
        }
        Column {
            anchors { left: sign.right; leftMargin: 12; right: tools.left; rightMargin: 8; verticalCenter: parent.verticalCenter; verticalCenterOffset: line.running ? -3 : 0 }
            spacing: 1
            Text { width: parent.width; text: line.transfer.title; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 14; elide: Text.ElideMiddle }
            Text { width: parent.width; text: line.transfer.detail; textFormat: Text.PlainText; color: line.transfer.state === "failed" ? Theme.warning : Theme.textFaint; font.pixelSize: 12; elide: Text.ElideRight }
        }
        Row {
            id: tools
            anchors { right: parent.right; rightMargin: -4; verticalCenter: parent.verticalCenter }
            IconButton { visible: line.done && line.transfer.incoming; iconName: "archive"; tip: "Save somewhere else"; onClicked: line.owner.saveAs(line.transfer) }
            IconButton { visible: line.done && line.transfer.files; iconName: "folder"; tip: "Show in folder"; onClicked: line.transfer.showInFolder() }
            IconButton { visible: line.running || line.waiting; iconName: "close"; tip: line.waiting ? "Do not send" : "Cancel"; onClicked: line.transfer.cancel() }
        }
        Rectangle {
            visible: line.running
            anchors { left: sign.right; leftMargin: 12; right: tools.left; rightMargin: 8; bottom: parent.bottom; bottomMargin: 3 }
            height: 4
            radius: 2
            color: Theme.surfacePressed
            Rectangle {
                width: parent.width * line.transfer.progress
                height: parent.height
                radius: parent.radius
                color: Theme.accent
            }
        }
    }
}
