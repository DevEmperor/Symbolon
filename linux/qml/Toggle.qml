import QtQuick
import QtQuick.Controls.Basic

// A line of text with a slim switch in the accent colour
AbstractButton {
    id: toggle
    property string detail
    checkable: true
    implicitHeight: Math.max(44, labels.implicitHeight + 16)
    hoverEnabled: true
    Accessible.role: Accessible.CheckBox
    Accessible.name: text

    background: null
    contentItem: Item {
        Column {
            id: labels
            anchors { left: parent.left; right: knob.left; rightMargin: 14; verticalCenter: parent.verticalCenter }
            spacing: 2
            Text {
                width: parent.width
                text: toggle.text
                color: Theme.text
                font.pixelSize: 14
                wrapMode: Text.WordWrap
            }
            Text {
                visible: text.length > 0
                width: parent.width
                text: toggle.detail
                color: Theme.textFaint
                font.pixelSize: 12
                wrapMode: Text.WordWrap
            }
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
