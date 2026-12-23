import QtQuick
import QtQuick.Controls.Basic

// One line of a list: icon, title, a detail below, and buttons at the end
AbstractButton {
    id: line
    property string iconName
    property color iconColor: Theme.textDim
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
        Icon {
            id: symbol
            visible: line.iconName.length > 0
            anchors { left: parent.left; verticalCenter: parent.verticalCenter }
            iconName: line.iconName
            size: 20
            color: line.iconColor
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
