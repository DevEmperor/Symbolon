import QtQuick
import QtQuick.Controls.Basic

// A line of text with a slim switch in the accent colour
AbstractButton {
    id: toggle
    checkable: true
    implicitHeight: 44
    hoverEnabled: true

    background: null
    contentItem: Item {
        Text {
            anchors { left: parent.left; right: knob.left; rightMargin: 12; verticalCenter: parent.verticalCenter }
            text: toggle.text
            color: Theme.text
            font.pixelSize: 14
            elide: Text.ElideRight
        }
        Rectangle {
            id: knob
            anchors { right: parent.right; verticalCenter: parent.verticalCenter }
            width: 38
            height: 22
            radius: 11
            color: toggle.checked ? Theme.accentStrong : (toggle.hovered ? Theme.surfacePressed : Theme.surfaceHover)
            border.width: toggle.visualFocus ? 2 : 0
            border.color: Theme.accent
            Behavior on color { ColorAnimation { duration: Theme.animFast } }
            Rectangle {
                width: 16
                height: 16
                radius: 8
                y: 3
                x: toggle.checked ? parent.width - width - 3 : 3
                color: toggle.checked ? "#ffffff" : Theme.textDim
                Behavior on x { NumberAnimation { duration: Theme.anim; easing.type: Easing.OutCubic } }
            }
        }
    }
}
