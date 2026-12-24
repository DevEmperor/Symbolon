import QtQuick

// At the bottom of a page: how much is selected, and what can be done with it
Rectangle {
    id: bar
    property int count
    signal cancelled
    default property alias actions: buttons.data

    visible: count > 0
    anchors { left: parent.left; right: parent.right; bottom: parent.bottom; margins: 1 }
    height: 58
    color: Theme.side
    bottomRightRadius: Theme.radius
    Rectangle { width: parent.width; height: 1; color: Theme.border }
    IconButton {
        id: end
        anchors { left: parent.left; leftMargin: 20; verticalCenter: parent.verticalCenter }
        iconName: "close"
        tip: "Select nothing"
        onClicked: bar.cancelled()
    }
    Text {
        anchors { left: end.right; leftMargin: 8; right: buttons.left; rightMargin: 8; verticalCenter: parent.verticalCenter }
        text: bar.count + " selected"
        color: Theme.text
        font.pixelSize: 14
        elide: Text.ElideRight
    }
    Row {
        id: buttons
        anchors { right: parent.right; rightMargin: 16; verticalCenter: parent.verticalCenter }
        spacing: 6
    }
}
