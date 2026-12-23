import QtQuick
import QtQuick.Controls.Basic

// Flat, rounded button with an icon and a tooltip
AbstractButton {
    id: btn
    property string iconName
    property string tip
    property int iconSize: 18

    implicitWidth: 34
    implicitHeight: 34
    hoverEnabled: true
    Accessible.name: tip

    background: Rectangle {
        radius: Theme.radiusSmall
        color: btn.pressed ? Theme.surfacePressed : (btn.hovered || btn.visualFocus ? Theme.surfaceHover : "transparent")
        Behavior on color { ColorAnimation { duration: Theme.animFast } }
    }
    contentItem: Item {
        Icon {
            anchors.centerIn: parent
            iconName: btn.iconName
            size: btn.iconSize
            color: btn.hovered ? Theme.text : Theme.textDim
        }
    }

    ToolTip.visible: hovered && tip.length > 0
    ToolTip.delay: 600
    ToolTip.text: tip
}
