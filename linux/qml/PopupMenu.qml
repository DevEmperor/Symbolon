import QtQuick
import QtQuick.Controls.Basic

// A menu that looks like the rest of the window
Menu {
    id: menu
    implicitWidth: 220
    padding: 6
    margins: 8
    background: Rectangle {
        radius: 12
        color: Theme.raised
        border.color: Theme.border
    }
    enter: Transition { NumberAnimation { property: "opacity"; from: 0; to: 1; duration: Theme.animFast } }
    exit: Transition { NumberAnimation { property: "opacity"; from: 1; to: 0; duration: Theme.animFast } }
}
