import QtQuick
import QtQuick.Controls.Basic

// One entry of the sidebar
AbstractButton {
    id: item
    property string iconName
    property string page
    property int count: 0
    readonly property bool active: app.page === page

    width: parent ? parent.width : 0
    implicitHeight: 38
    hoverEnabled: true
    Accessible.role: Accessible.PageTab
    Accessible.name: text
    onClicked: app.page = page

    background: Rectangle {
        radius: Theme.radiusSmall
        color: item.active ? Theme.accentSoft : item.pressed ? Theme.surfacePressed : (item.hovered || item.visualFocus) ? Theme.surface : "transparent"
        Behavior on color { ColorAnimation { duration: Theme.animFast } }
    }
    contentItem: Item {
        Icon {
            id: symbol
            anchors { left: parent.left; leftMargin: 4; verticalCenter: parent.verticalCenter }
            iconName: item.iconName
            size: 19
            color: item.active ? Theme.accent : Theme.textDim
        }
        Text {
            anchors { left: symbol.right; leftMargin: 11; right: number.left; rightMargin: 6; verticalCenter: parent.verticalCenter }
            text: item.text
            color: item.active ? Theme.text : Theme.textDim
            font.pixelSize: 14
            elide: Text.ElideRight
        }
        Text {
            id: number
            anchors { right: parent.right; rightMargin: 6; verticalCenter: parent.verticalCenter }
            text: item.count > 0 ? item.count : ""
            color: Theme.textFaint
            font.pixelSize: 12
        }
    }
}
