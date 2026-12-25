import QtQuick

// A small battery that is as full as the real one, with a flash next to it while it is being charged
Item {
    id: battery
    property int level: 0
    property bool charging: false
    implicitWidth: charging ? 36 : 22
    implicitHeight: 11

    Rectangle {
        id: shell
        anchors { left: parent.left; top: parent.top; bottom: parent.bottom }
        width: 19.5
        radius: 3
        color: "transparent"
        border { width: 1.2; color: Theme.textFaint }
        Rectangle {
            anchors { left: parent.left; top: parent.top; bottom: parent.bottom; margins: 2.4 }
            width: Math.max(2, (parent.width - 4.8) * battery.level / 100)
            radius: 1.2
            color: battery.level <= 15 && !battery.charging ? Theme.warning : Theme.textDim
        }
    }
    Rectangle {
        anchors { left: shell.right; leftMargin: 0.9; verticalCenter: parent.verticalCenter }
        width: 1.6
        height: 4
        radius: 0.8
        color: Theme.textFaint
    }
    Icon {
        visible: battery.charging
        anchors { right: parent.right; verticalCenter: parent.verticalCenter }
        iconName: "bolt"
        size: 13
        color: Theme.textDim
    }
}
