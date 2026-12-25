import QtQuick
import QtQuick.Controls.Basic

// A line to write in
TextField {
    id: field
    property string iconName
    implicitHeight: 38
    leftPadding: iconName ? 38 : 13
    rightPadding: 13
    color: Theme.text
    placeholderTextColor: Theme.textFaint
    selectionColor: Theme.accentStrong
    selectedTextColor: "#ffffff"
    font.pixelSize: 14
    selectByMouse: true
    ContextMenu.menu: EditMenu {}
    background: Rectangle {
        radius: 11
        color: Theme.surface
        border { width: field.activeFocus ? 1.5 : 1; color: field.activeFocus ? Theme.accent : Theme.border }
        Icon {
            visible: field.iconName.length > 0
            anchors { left: parent.left; leftMargin: 12; verticalCenter: parent.verticalCenter }
            iconName: field.iconName
            size: 16
            color: Theme.textFaint
        }
    }
}
