import QtQuick
import QtQuick.Controls.Basic

// One of the wide buttons that stand joined in a row
AbstractButton {
    id: button
    property string iconName
    property string hue
    property bool first: false
    property bool last: false
    readonly property bool tight: width < 150

    implicitHeight: 68
    hoverEnabled: true
    padding: 0
    Accessible.name: text
    background: Rectangle {
        topLeftRadius: button.first ? 16 : 5
        bottomLeftRadius: button.first ? 16 : 5
        topRightRadius: button.last ? 16 : 5
        bottomRightRadius: button.last ? 16 : 5
        color: button.pressed ? Qt.tint(Theme.card, Theme.surfacePressed) : button.hovered ? Qt.tint(Theme.card, Theme.surface) : Theme.card
        border { width: button.visualFocus ? 2 : 0; color: Theme.accent }
        Behavior on color { ColorAnimation { duration: Theme.animFast } }
    }
    contentItem: Item {
        Rectangle {
            id: plate
            x: button.tight ? (parent.width - width) / 2 : 14
            y: button.tight ? 8 : (parent.height - height) / 2
            width: button.tight ? 30 : 38
            height: width
            radius: width * 0.32
            color: Theme.plate(button.hue)
            scale: button.hovered && !Theme.calm ? 1.06 : 1
            Behavior on scale { NumberAnimation { duration: Theme.anim; easing.type: Easing.OutBack } }
            Icon { anchors.centerIn: parent; iconName: button.iconName; size: button.tight ? 17 : 20; color: Theme.hue(button.hue) }
        }
        Text {
            x: button.tight ? 4 : plate.x + plate.width + 12
            y: button.tight ? plate.y + plate.height + 5 : (parent.height - height) / 2
            width: parent.width - x - (button.tight ? 4 : 8)
            text: button.text
            color: Theme.text
            font.pixelSize: button.tight ? 12 : 14
            font.weight: Font.Medium
            horizontalAlignment: button.tight ? Text.AlignHCenter : Text.AlignLeft
            elide: Text.ElideRight
        }
    }
}
