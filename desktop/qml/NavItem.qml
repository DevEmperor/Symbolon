import QtQuick
import QtQuick.Controls.Basic

// One entry of the sidebar
AbstractButton {
    id: item
    property string iconName
    property string page
    property int count: 0
    property bool narrow: false
    readonly property bool active: app.page.split("/")[0] === page

    width: parent ? parent.width : 0
    implicitHeight: 38
    hoverEnabled: true
    Accessible.role: Accessible.PageTab
    Accessible.name: text
    onClicked: app.page = page
    ToolTip.visible: hovered && narrow
    ToolTip.delay: 300
    ToolTip.text: text

    background: Rectangle {
        radius: Theme.radiusSmall
        color: item.active ? Theme.accentSoft : item.pressed ? Theme.surfacePressed : item.hovered ? Theme.surface : "transparent"
        border { width: item.visualFocus ? 2 : 0; color: Theme.accent }
        Behavior on color { ColorAnimation { duration: Theme.animFast } }
    }
    contentItem: Item {
        Icon {
            id: symbol
            anchors { left: parent.left; leftMargin: item.narrow ? (parent.width - width) / 2 : 4; verticalCenter: parent.verticalCenter }
            iconName: item.iconName
            size: 19
            color: item.active ? Theme.accent : Theme.textDim
        }
        Text {
            visible: !item.narrow
            anchors { left: symbol.right; leftMargin: 11; right: number.left; rightMargin: 6; verticalCenter: parent.verticalCenter }
            text: item.text
            color: item.active ? Theme.text : Theme.textDim
            font.pixelSize: 14
            font.weight: Font.Medium
            elide: Text.ElideRight
        }
        Text {
            id: number
            visible: !item.narrow
            anchors { right: parent.right; rightMargin: 6; verticalCenter: parent.verticalCenter }
            text: item.count > 0 ? item.count : ""
            color: item.active ? Theme.accent : Theme.textFaint
            font.pixelSize: 12
            font.features: { "tnum": 1 }
        }
        Rectangle {
            visible: item.narrow && item.count > 0
            anchors { right: symbol.right; rightMargin: -4; top: symbol.top; topMargin: -2 }
            width: 7
            height: 7
            radius: 3.5
            color: Theme.accent
        }
    }
}
