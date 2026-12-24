import QtQuick
import QtQuick.Controls.Basic

// Flat, rounded button with an icon and a tooltip
AbstractButton {
    id: btn
    property string iconName
    property string tip
    property int iconSize: 18
    property bool filled: false          // the one button that matters here
    property color tint: "transparent"   // a colour of its own for the icon

    implicitWidth: 34
    implicitHeight: 34
    hoverEnabled: true
    Accessible.name: tip

    background: Rectangle {
        radius: btn.filled ? 13 : Theme.radiusSmall
        color: btn.filled ? (btn.pressed || btn.hovered ? Theme.accentOver : Theme.accentStrong) : btn.pressed ? Theme.surfacePressed : (btn.hovered ? Theme.surfaceHover : "transparent")
        border { width: btn.visualFocus ? 2 : 0; color: btn.filled ? Theme.text : Theme.accent }
        Behavior on color { ColorAnimation { duration: Theme.animFast } }
    }
    contentItem: Item {
        Icon {
            anchors.centerIn: parent
            iconName: btn.iconName
            size: btn.iconSize
            color: btn.filled ? "#ffffff" : btn.tint.a > 0 ? btn.tint : btn.hovered ? Theme.text : Theme.textDim
        }
    }

    ToolTip.visible: hovered && tip.length > 0
    ToolTip.delay: 600
    ToolTip.text: tip
}
