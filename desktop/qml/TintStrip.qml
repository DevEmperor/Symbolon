import QtQuick
import QtQuick.Controls.Basic

// The colours for a theme of one's own, once around the circle, with grey at the end
Slider {
    id: strip
    readonly property var tints: look.tints
    from: 0
    to: tints.length - 1
    stepSize: 1
    snapMode: Slider.SnapAlways
    implicitHeight: 40
    padding: 0
    hoverEnabled: true
    value: Math.max(0, tints.findIndex(t => t.id === settings.ownTint))
    Accessible.name: "Colour"
    onMoved: {
        settings.ownTint = tints[Math.round(value)].id
        settings.theme = "own"
    }
    background: Row {
        anchors { left: parent.left; right: parent.right; verticalCenter: parent.verticalCenter }
        Repeater {
            model: strip.tints
            Rectangle {
                required property var modelData
                required property int index
                readonly property real cap: 10
                width: strip.width / strip.tints.length
                height: 28
                color: modelData.fill
                topLeftRadius: index === 0 ? cap : 0
                bottomLeftRadius: topLeftRadius
                topRightRadius: index === strip.tints.length - 1 ? cap : 0
                bottomRightRadius: topRightRadius
            }
        }
    }
    handle: Rectangle {
        readonly property real part: strip.width / strip.tints.length
        x: Math.round(strip.value) * part + (part - width) / 2
        anchors.verticalCenter: parent.verticalCenter
        width: 24
        height: 40
        radius: 12
        color: strip.tints[Math.round(strip.value)].fill
        border { width: 3; color: strip.visualFocus ? Theme.text : Theme.card }
        Rectangle { anchors { fill: parent; margins: -1 } radius: 13; color: "transparent"; border { width: 1; color: Theme.edge } }
        Behavior on x { enabled: !Theme.calm; NumberAnimation { duration: 90 } }
    }
}
