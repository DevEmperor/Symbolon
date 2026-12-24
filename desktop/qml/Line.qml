import QtQuick
import QtQuick.Controls.Basic

// One line of a list: icon, title, a detail below, and buttons at the end
AbstractButton {
    id: line
    property string iconName
    property string picture  // a small picture instead of the icon
    property color iconColor: Theme.textDim
    property color plate: "transparent"  // a coloured ground for the icon
    property string detail
    property bool active: false
    property bool clickable: true
    default property alias buttons: buttonRow.data

    width: parent ? parent.width : 0
    implicitHeight: Math.max(48, labels.implicitHeight + 16)
    hoverEnabled: true
    enabled: true
    Accessible.name: text

    background: Rectangle {
        x: -10
        width: parent.width + 20
        radius: Theme.radiusSmall
        color: line.active ? Theme.accentSoft
                           : !line.clickable ? "transparent"
                           : line.pressed ? Theme.surfacePressed : (line.hovered || line.visualFocus) ? Theme.surface : "transparent"
        Behavior on color { ColorAnimation { duration: Theme.animFast } }
    }
    contentItem: Item {
        Item {
            id: symbol
            visible: line.iconName.length > 0
            anchors { left: parent.left; verticalCenter: parent.verticalCenter }
            width: line.plate.a > 0 ? 38 : 20
            height: width
            Rectangle { anchors.fill: parent; radius: 11; color: line.plate; opacity: preview.status === Image.Ready ? 0 : 1 }
            Icon { anchors.centerIn: parent; iconName: line.iconName; size: 20; color: line.iconColor; opacity: preview.status === Image.Ready ? 0 : 1 }
        }
        Image {
            id: preview
            anchors.centerIn: symbol
            width: 38
            height: 38
            source: line.picture
            sourceSize: Qt.size(96, 96)
            fillMode: Image.PreserveAspectCrop
            asynchronous: true
            mipmap: true
        }
        Column {
            id: labels
            anchors {
                left: symbol.visible ? symbol.right : parent.left
                leftMargin: symbol.visible ? 14 : 0
                right: buttonRow.left
                rightMargin: 10
                verticalCenter: parent.verticalCenter
            }
            spacing: 2
            Text {
                width: parent.width
                text: line.text
                textFormat: Text.PlainText
                color: Theme.text
                font.pixelSize: 14
                elide: Text.ElideMiddle
            }
            Text {
                visible: text.length > 0
                width: parent.width
                text: line.detail
                textFormat: Text.PlainText
                color: Theme.textFaint
                font.pixelSize: 12
                wrapMode: Text.WordWrap
                maximumLineCount: 3
                elide: Text.ElideRight
            }
        }
        Row {
            id: buttonRow
            anchors { right: parent.right; verticalCenter: parent.verticalCenter }
            spacing: 6
        }
    }
}
