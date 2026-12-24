import QtQuick
import QtQuick.Controls.Basic

// A few names of which one is chosen. The mark moves to it, and all corners are round in the same way
Item {
    id: choice
    property var options: []   // id, text and perhaps icon
    property var chosen
    property real cell: 0      // the width of each, for names that may be long
    property real topPadding: 0
    property real bottomPadding: 0
    signal picked(var id)

    property Item place: null  // the button with the mark
    property bool used: false  // it does not wander about while a page is being opened

    implicitWidth: names.width + 6
    implicitHeight: 38 + topPadding + bottomPadding
    Rectangle { y: choice.topPadding; width: names.width + 6; height: 38; radius: 12; color: Theme.surface }
    Rectangle {
        visible: choice.place !== null && choice.place.on
        x: 3 + (choice.place ? choice.place.x : 0)
        y: names.y
        width: choice.place ? choice.place.width : 0
        height: 32
        radius: 9
        color: Theme.accentSoft
        Behavior on x { enabled: choice.used && !Theme.calm; NumberAnimation { duration: Theme.anim; easing.type: Easing.OutCubic } }
        Behavior on width { enabled: choice.used && !Theme.calm; NumberAnimation { duration: Theme.anim; easing.type: Easing.OutCubic } }
    }
    Row {
        id: names
        x: 3
        y: choice.topPadding + 3
        Repeater {
            model: choice.options
            AbstractButton {
                id: option
                required property var modelData
                readonly property bool on: choice.chosen === modelData.id
                function mark() { if (on) choice.place = option }
                onOnChanged: mark()
                Component.onCompleted: mark()
                implicitHeight: 32
                implicitWidth: choice.cell > 0 ? choice.cell : inside.implicitWidth + 26
                hoverEnabled: true
                padding: 0
                Accessible.role: Accessible.RadioButton
                Accessible.name: modelData.text
                Accessible.checked: on
                onClicked: {
                    choice.used = true
                    choice.picked(modelData.id)
                }
                background: Rectangle {
                    radius: 9
                    color: option.on ? "transparent" : option.pressed ? Theme.surfacePressed : option.hovered ? Theme.surfaceHover : "transparent"
                    border { width: option.visualFocus ? 2 : 0; color: Theme.accent }
                    Behavior on color { ColorAnimation { duration: Theme.animFast } }
                }
                contentItem: Item {
                    Row {
                        id: inside
                        anchors.centerIn: parent
                        spacing: 7
                        Icon { visible: (option.modelData.icon ?? "").length > 0; anchors.verticalCenter: parent.verticalCenter; iconName: option.modelData.icon ?? ""; size: 16; color: option.on ? Theme.accent : Theme.textDim }
                        Text { anchors.verticalCenter: parent.verticalCenter; width: choice.cell > 0 ? Math.min(implicitWidth, choice.cell - 20) : implicitWidth; elide: Text.ElideRight; textFormat: Text.PlainText; text: option.modelData.text; color: option.on ? Theme.accent : Theme.textDim; font.pixelSize: 13; font.weight: Font.Medium }
                    }
                }
            }
        }
    }
}
