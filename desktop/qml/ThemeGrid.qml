import QtQuick
import QtQuick.Controls.Basic

// The themes to choose from, each with its two halves
Grid {
    id: themes
    columns: width < 520 ? 2 : 4
    spacing: 10
    readonly property real cell: (width - spacing * (columns - 1)) / columns
    Repeater {
        model: look.themes
        AbstractButton {
            id: theme
            required property var modelData
            readonly property bool chosen: settings.theme === modelData.id
            width: themes.cell
            implicitHeight: 108
            hoverEnabled: true
            padding: 0
            Accessible.role: Accessible.RadioButton
            Accessible.name: modelData.name
            Accessible.checked: chosen
            onClicked: settings.theme = modelData.id
            background: Rectangle {
                radius: 15
                color: theme.modelData.ground
                border { width: theme.chosen || theme.visualFocus ? 2 : 1; color: theme.chosen || theme.visualFocus ? Theme.accent : Theme.border }
            }
            contentItem: Item {
                Joint {
                    x: 10
                    y: 10
                    width: parent.width - 20
                    height: 54
                    corner: 10
                    swing: 4
                    gap: 5
                    split: 0.5
                    points: app.current ? app.current.seam : undefined
                    leftColor: theme.modelData.pc
                    rightColor: theme.modelData.phone
                }
                Rectangle { x: 14; y: 78; width: 14; height: 14; radius: 5; color: theme.modelData.fill }
                Text { x: 36; y: 76; text: theme.modelData.name; color: theme.modelData.text; font.pixelSize: 14; font.weight: Font.Medium }
                Icon { visible: theme.chosen; anchors { right: parent.right; rightMargin: 12 } y: 76; iconName: "check"; size: 17; color: theme.modelData.text }
            }
        }
    }
}
