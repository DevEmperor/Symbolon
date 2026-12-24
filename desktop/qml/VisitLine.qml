import QtQuick
import QtQuick.Controls.Basic

// Something that goes to a device without Symbolon, or has come from it
AbstractButton {
    id: visit
    property var entry   // name, detail, state, progress, incoming
    property bool stoppable: false
    readonly property bool here: entry.incoming && entry.state === "done"
    signal opened
    signal folderWanted
    signal stopped

    width: parent ? parent.width : 0
    height: Math.max(50, labels.height + 14)
    hoverEnabled: here
    Accessible.name: entry.name + ", " + entry.detail
    onClicked: if (here) opened()
    background: Rectangle { x: -8; width: parent.width + 16; radius: 12; color: visit.here && (visit.hovered || visit.visualFocus) ? Theme.surface : "transparent" }
    contentItem: Item {
        Rectangle {
            id: sign
            anchors.verticalCenter: parent.verticalCenter
            width: 38
            height: 38
            radius: 11
            color: visit.entry.incoming ? Theme.phone : Theme.pc
            Icon { anchors.centerIn: parent; iconName: visit.entry.incoming ? "receive" : "send"; size: 17; color: visit.entry.incoming ? Theme.phoneMark : Theme.pcMark }
        }
        Column {
            id: labels
            anchors { left: sign.right; leftMargin: 14; right: more.left; rightMargin: 8; verticalCenter: parent.verticalCenter; verticalCenterOffset: bar.visible ? -3 : 0 }
            spacing: 1
            Text { width: parent.width; text: visit.entry.name; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 14; elide: Text.ElideMiddle }
            Text { width: parent.width; text: visit.entry.detail; textFormat: Text.PlainText; color: visit.entry.state === "failed" ? Theme.warning : Theme.textFaint; font.pixelSize: 12; wrapMode: Text.WordWrap; maximumLineCount: 2; elide: Text.ElideRight }
        }
        IconButton {
            id: more
            readonly property bool stops: visit.stoppable && visit.entry.state === "running"
            visible: visit.here || stops
            width: visible ? implicitWidth : 0
            anchors { right: parent.right; rightMargin: -4; verticalCenter: parent.verticalCenter }
            iconName: stops ? "close" : "folder"
            tip: stops ? "Cancel" : "Show in folder"
            onClicked: stops ? visit.stopped() : visit.folderWanted()
        }
        Rectangle {
            id: bar
            visible: visit.entry.state === "running"
            anchors { left: sign.right; leftMargin: 14; right: more.left; rightMargin: 8; bottom: parent.bottom; bottomMargin: 3 }
            height: 4
            radius: 2
            color: Theme.surfacePressed
            Rectangle { width: parent.width * visit.entry.progress; height: parent.height; radius: parent.radius; color: Theme.accent }
        }
    }
}
