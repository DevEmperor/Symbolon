import QtQuick
import QtQuick.Controls.Basic

MenuItem {
    id: item
    property bool chosen: false
    implicitHeight: 34
    leftPadding: 10
    rightPadding: 10
    height: visible ? implicitHeight : 0
    background: Rectangle {
        radius: 8
        color: item.highlighted ? Theme.surfaceHover : "transparent"
    }
    contentItem: Item {
        Text {
            anchors { left: parent.left; right: mark.left; verticalCenter: parent.verticalCenter }
            text: item.text
            color: item.enabled ? Theme.text : Theme.textFaint
            font.pixelSize: 14
            elide: Text.ElideRight
        }
        Icon {
            id: mark
            anchors { right: parent.right; verticalCenter: parent.verticalCenter }
            visible: item.chosen
            iconName: "check"
            size: 16
            color: Theme.accent
        }
    }
}
