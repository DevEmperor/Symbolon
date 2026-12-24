import QtQuick
import QtQuick.Controls.Basic

// Text button. "emphasized" fills it with the accent colour, "flat" leaves out the frame.
AbstractButton {
    id: button
    property bool emphasized: false
    property color fill: Theme.accentStrong
    property color fillOver: Theme.accentOver
    property bool flat: false
    property string iconName
    implicitHeight: 38
    implicitWidth: content.implicitWidth + (flat ? 20 : 30)
    hoverEnabled: true
    opacity: enabled ? 1 : 0.45
    Accessible.name: text

    background: Rectangle {
        radius: Math.min(11, height / 3)
        color: button.emphasized ? (button.hovered || button.pressed ? button.fillOver : button.fill)
                                 : (button.pressed ? Theme.surfacePressed : (button.hovered ? Theme.surfaceHover : button.flat ? "transparent" : Theme.surface))
        border.width: button.visualFocus ? 2 : 0
        border.color: button.emphasized ? Theme.text : Theme.accent
        Behavior on color { ColorAnimation { duration: Theme.animFast } }
    }
    contentItem: Item {
        Row {
            id: content
            anchors.centerIn: parent
            spacing: 8
            Icon {
                visible: button.iconName.length > 0
                anchors.verticalCenter: parent.verticalCenter
                iconName: button.iconName
                size: 17
                color: label.color
            }
            Text {
                id: label
                anchors.verticalCenter: parent.verticalCenter
                text: button.text
                color: button.emphasized ? "#ffffff" : button.flat && !button.hovered ? Theme.textDim : Theme.text
                font.pixelSize: button.implicitHeight < 36 ? 13 : 14
                font.weight: Font.Medium
            }
        }
    }
}
