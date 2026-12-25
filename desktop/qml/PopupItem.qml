import QtQuick
import QtQuick.Controls.Basic

MenuItem {
    id: item
    property bool chosen: false
    property string iconName
    // the room for the icon, the words and the tick
    readonly property real need: leftPadding + (iconName ? 27 : 0) + words.implicitWidth + 24 + rightPadding
    implicitHeight: 36
    leftPadding: 10
    rightPadding: 10
    height: visible ? implicitHeight : 0
    background: Rectangle {
        radius: 8
        color: item.highlighted ? Theme.surfaceHover : "transparent"
    }
    contentItem: Item {
        Icon {
            id: symbol
            visible: item.iconName.length > 0
            anchors.verticalCenter: parent.verticalCenter
            iconName: item.iconName
            size: 17
        }
        Text {
            id: words
            anchors { left: symbol.visible ? symbol.right : parent.left; leftMargin: symbol.visible ? 10 : 0; right: mark.left; verticalCenter: parent.verticalCenter }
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
