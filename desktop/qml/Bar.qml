import QtQuick
import QtQuick.Controls.Basic

// A slim scroll bar that gets out of the way. It keeps a distance to the edge of the window, ends above its round
// corner and grows under the mouse.
ScrollBar {
    id: bar
    width: 13
    leftPadding: 2
    rightPadding: 4
    topPadding: 4
    bottomPadding: 16
    minimumSize: 0.08
    policy: size < 1 ? ScrollBar.AsNeeded : ScrollBar.AlwaysOff
    property bool moves: false
    onPositionChanged: {
        moves = true
        still.restart()
    }
    Timer { id: still; interval: 900; onTriggered: bar.moves = false }
    contentItem: Item {
        implicitWidth: 7
        Rectangle {
            anchors { right: parent.right; top: parent.top; bottom: parent.bottom }
            width: bar.pressed || bar.hovered ? 7 : 4
            radius: width / 2
            color: Theme.textFaint
            opacity: bar.pressed ? 0.85 : bar.hovered ? 0.65 : bar.moves ? 0.5 : 0.25
            Behavior on opacity { NumberAnimation { duration: Theme.anim } }
            Behavior on width { enabled: !Theme.calm; NumberAnimation { duration: Theme.animFast } }
        }
    }
}
