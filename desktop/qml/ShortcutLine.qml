import QtQuick
import QtQuick.Controls.Basic

// A shortcut of the desktop: a click, and the next keys are the ones
Line {
    id: line
    property string name             // "panel" or "window"
    readonly property bool recorded: shortcuts.recorded === name
    readonly property string keys: shortcuts.keys[name] ?? ""
    property string about
    clickable: false
    detail: recorded ? shortcuts.problem || "Press keys that the desktop does not use yet. Escape leaves it as it is." : about

    IconButton {
        visible: line.keys.length > 0 && !line.recorded
        anchors.verticalCenter: parent.verticalCenter
        iconName: "close"
        iconSize: 15
        tip: "Remove the shortcut"
        onClicked: shortcuts.drop(line.name)
    }
    AbstractButton {
        id: field
        implicitWidth: Math.max(112, words.implicitWidth + 28)
        implicitHeight: 34
        hoverEnabled: true
        Accessible.name: line.text + ": " + words.text
        onClicked: {
            shortcuts.recorded = line.recorded ? "" : line.name
            forceActiveFocus()
        }
        onActiveFocusChanged: if (!activeFocus && line.recorded) shortcuts.recorded = ""
        Component.onDestruction: if (line.recorded) shortcuts.recorded = ""
        // the keys belong to this line now, and not to the window
        Keys.onShortcutOverride: event => event.accepted = line.recorded
        Keys.onPressed: event => {
            if (!line.recorded)
                return
            event.accepted = true
            const alone = !(event.modifiers & (Qt.ControlModifier | Qt.AltModifier | Qt.MetaModifier | Qt.ShiftModifier))
            if (event.key === Qt.Key_Escape && alone)
                shortcuts.recorded = ""
            else if ((event.key === Qt.Key_Backspace || event.key === Qt.Key_Delete) && alone)
                shortcuts.drop(line.name)
            else if ([Qt.Key_Control, Qt.Key_Shift, Qt.Key_Alt, Qt.Key_Meta, Qt.Key_AltGr, Qt.Key_Super_L, Qt.Key_Super_R].indexOf(event.key) < 0)
                shortcuts.take(event.key, event.modifiers)
        }
        background: Rectangle {
            radius: 11
            color: line.recorded ? Theme.accentSoft : field.pressed ? Theme.surfacePressed : field.hovered ? Theme.surfaceHover : Theme.surface
            border { width: line.recorded || field.visualFocus ? 1.5 : 0; color: Theme.accent }
            Behavior on color { ColorAnimation { duration: Theme.animFast } }
        }
        contentItem: Item {
            Text {
                id: words
                anchors.centerIn: parent
                text: line.recorded ? "Press the keys" : line.keys || "Set a shortcut"
                color: line.recorded ? Theme.accent : Theme.text
                font { pixelSize: 13; weight: line.keys && !line.recorded ? Font.DemiBold : Font.Medium }
            }
        }
    }
}
