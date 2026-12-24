import QtQuick
import QtQuick.Controls.Basic

// A few joined buttons of which one is chosen
Row {
    id: choice
    property var options: []   // id, text and perhaps icon
    property var chosen
    property real cell: 0      // the width of each, for names that may be long
    signal picked(var id)

    spacing: 2
    Repeater {
        model: choice.options
        AbstractButton {
            id: option
            required property var modelData
            required property int index
            readonly property bool on: choice.chosen === modelData.id
            readonly property bool first: index === 0
            readonly property bool last: index === choice.options.length - 1
            implicitHeight: 36
            implicitWidth: choice.cell > 0 ? choice.cell : inside.implicitWidth + 26
            hoverEnabled: true
            padding: 0
            Accessible.role: Accessible.RadioButton
            Accessible.name: modelData.text
            Accessible.checked: on
            onClicked: choice.picked(modelData.id)
            background: Rectangle {
                topLeftRadius: option.first || option.on ? 11 : 4
                bottomLeftRadius: topLeftRadius
                topRightRadius: option.last || option.on ? 11 : 4
                bottomRightRadius: topRightRadius
                color: option.on ? Theme.accentSoft : option.pressed ? Theme.surfacePressed : option.hovered ? Theme.surfaceHover : Theme.surface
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
