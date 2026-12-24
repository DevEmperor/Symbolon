import QtQuick

// A small battery that is as full as the real one
Item {
    id: battery
    property int level: 0
    property bool charging: false
    implicitWidth: 22
    implicitHeight: 11

    Rectangle {
        anchors { fill: parent; rightMargin: 2.5 }
        radius: 3
        color: "transparent"
        border { width: 1.2; color: Theme.textFaint }
        Rectangle {
            anchors { left: parent.left; top: parent.top; bottom: parent.bottom; margins: 2.4 }
            width: Math.max(2, (parent.width - 4.8) * battery.level / 100)
            radius: 1.2
            color: battery.charging ? Theme.accent : battery.level <= 15 ? Theme.warning : Theme.textDim
        }
    }
    Rectangle {
        anchors { right: parent.right; verticalCenter: parent.verticalCenter }
        width: 1.6
        height: 4
        radius: 0.8
        color: Theme.textFaint
    }
}
