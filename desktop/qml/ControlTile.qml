import QtQuick
import QtQuick.Controls.Basic

// One switch of the phone: filled while it is on. Without the permission for it, a click asks for that on the phone.
AbstractButton {
    id: tile
    property string what
    property string iconName
    property bool on: false
    property bool available: true
    property bool waiting: false
    property string missing          // the permission, if one is missing
    property string refusal          // why the phone has not done it
    onRefusalChanged: if (refusal.length > 0) forget.restart()

    implicitHeight: 72
    hoverEnabled: true
    enabled: available
    opacity: enabled ? 1 : 0.4
    Accessible.role: Accessible.CheckBox
    Accessible.name: text
    Accessible.checked: on
    Tip {
        wanted: tile.refusal.length > 0 || (tile.hovered && tile.missing.length > 0)
        delay: tile.refusal.length > 0 ? 0 : 350
        text: tile.refusal.length > 0 ? tile.refusal : tile.missing === "helper" ? "The helper on the phone is not running, a click leads to it" : "The phone has to allow it, a click asks there"
    }

    Timer { id: forget; interval: 7000; onTriggered: tile.refusal = "" }
    background: Rectangle {
        radius: 14
        color: tile.on ? (tile.pressed || tile.hovered ? Theme.accentOver : Theme.accentStrong) : Qt.tint(Theme.tile, tile.pressed ? Theme.surfacePressed : tile.hovered ? Theme.surfaceHover : "transparent")
        border { width: tile.visualFocus ? 2 : 0; color: Theme.accent }
        Behavior on color { ColorAnimation { duration: Theme.animFast } }
        SequentialAnimation on opacity {
            running: tile.waiting && !Theme.calm
            loops: Animation.Infinite
            alwaysRunToEnd: true
            PauseAnimation { duration: 400 }
            NumberAnimation { to: 0.6; duration: 350 }
            NumberAnimation { to: 1; duration: 350 }
        }
    }
    contentItem: Item {
        Icon {
            id: symbol
            anchors { horizontalCenter: parent.horizontalCenter; top: parent.top; topMargin: 13 }
            iconName: tile.iconName
            size: 22
            color: tile.on ? "#ffffff" : Theme.text
        }
        Text {
            anchors { left: parent.left; right: parent.right; bottom: parent.bottom; margins: 1; bottomMargin: 10 }
            text: tile.text
            color: tile.on ? "#ffffff" : Theme.textDim
            font.pixelSize: 12
            font.weight: Font.Medium
            horizontalAlignment: Text.AlignHCenter
            elide: Text.ElideRight
        }
        Icon {
            visible: tile.missing.length > 0
            anchors { right: parent.right; top: parent.top; margins: 7 }
            iconName: "lock"
            size: 12
            color: Theme.warning
        }
    }
    scale: pressed && !Theme.calm ? 0.97 : 1
    Behavior on scale { NumberAnimation { duration: 90 } }
}
