import QtQuick
import QtQuick.Controls.Basic

// A slim scroll bar that gets out of the way
ScrollBar {
    id: bar
    width: 10
    padding: 3
    policy: size < 1 ? ScrollBar.AsNeeded : ScrollBar.AlwaysOff
    contentItem: Rectangle {
        implicitWidth: 4
        radius: 2
        color: Theme.textFaint
        opacity: bar.pressed ? 0.8 : bar.hovered ? 0.6 : bar.active ? 0.4 : 0.2
        Behavior on opacity { NumberAnimation { duration: Theme.anim } }
    }
}
