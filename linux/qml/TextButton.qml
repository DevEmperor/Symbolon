import QtQuick
import QtQuick.Controls.Basic

// Text button; "emphasized" fills it with the accent colour
AbstractButton {
    id: button
    property bool emphasized: false
    implicitHeight: 38
    implicitWidth: label.implicitWidth + 32
    hoverEnabled: true
    opacity: enabled ? 1 : 0.45

    background: Rectangle {
        radius: 11
        color: button.emphasized ? (button.hovered ? Qt.lighter(Theme.accentStrong, 1.12) : Theme.accentStrong)
                                 : (button.pressed ? Theme.surfacePressed : (button.hovered ? Theme.surfaceHover : Theme.surface))
        border.width: button.visualFocus ? 2 : (button.emphasized ? 0 : 1)
        border.color: button.visualFocus ? Theme.accent : Theme.border
        Behavior on color { ColorAnimation { duration: Theme.animFast } }
    }
    contentItem: Text {
        id: label
        text: button.text
        horizontalAlignment: Text.AlignHCenter
        verticalAlignment: Text.AlignVCenter
        color: button.emphasized ? "#ffffff" : Theme.text
        font.pixelSize: 14
        elide: Text.ElideRight
    }
}
