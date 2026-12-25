import QtQuick
import Symbolon

// What this PC does by itself after a while, and when
Question {
    id: timer
    readonly property var deeds: [
        { id: "pause", text: "Pause the music", icon: "pause" }, { id: "screen-off", text: "Switch off the screen", icon: "monitor" }, { id: "lock", text: "Lock", icon: "lock" },
        { id: "sleep", text: "Sleep", icon: "moon" }, { id: "shutdown", text: "Shut down", icon: "power" }
    ].filter(deed => power.plannable.indexOf(deed.id) >= 0)
    property string deed: "pause"
    property int minutes: 30

    title: "Sleep timer"
    text: "This PC does it by itself when the time is up"
    accept: "Start"
    onAboutToShow: if (!deeds.some(one => one.id === deed)) deed = deeds[0].id
    onAccepted: power.plan(deed, minutes)

    component Chips: Flow {
        id: chips
        property var options
        property var chosen
        signal picked(var id)
        width: parent.width
        spacing: 8
        Repeater {
            model: chips.options
            TextButton {
                required property var modelData
                readonly property bool on: chips.chosen === modelData.id
                implicitHeight: 34
                fill: Theme.accentSoft
                iconName: modelData.icon ?? ""
                text: modelData.text
                background: Rectangle {
                    radius: 11
                    color: parent.on ? Theme.accentSoft : parent.hovered ? Theme.surfaceHover : Theme.surface
                    border { width: parent.on || parent.visualFocus ? 1.5 : 0; color: Theme.accent }
                    Behavior on color { ColorAnimation { duration: Theme.animFast } }
                }
                onClicked: chips.picked(modelData.id)
            }
        }
    }
    Chips { options: timer.deeds; chosen: timer.deed; onPicked: id => timer.deed = id }
    Item { width: 1; height: 2 }
    Chips {
        options: [{ id: 15, text: "15 minutes" }, { id: 30, text: "30 minutes" }, { id: 45, text: "45 minutes" }, { id: 60, text: "1 hour" }, { id: 90, text: "1½ hours" }, { id: 120, text: "2 hours" }]
        chosen: timer.minutes
        onPicked: id => timer.minutes = id
    }
}
