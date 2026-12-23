import QtQuick
import QtQuick.Controls.Basic

// A page with a title whose content scrolls. Long lines are hard to read, so it does not get wider than this.
Item {
    id: page
    property string title
    property alias tools: toolRow.data
    default property alias content: column.data
    property int widest: 660

    Text {
        id: heading
        anchors { left: parent.left; top: parent.top; leftMargin: 26; topMargin: 19 }
        text: page.title
        color: Theme.text
        font.pixelSize: 20
        font.weight: Font.DemiBold
        Accessible.role: Accessible.Heading
        Accessible.name: text
    }
    Row {
        id: toolRow
        anchors { right: parent.right; rightMargin: 96; verticalCenter: heading.verticalCenter }
        spacing: 6
    }
    Flickable {
        id: flick
        anchors { fill: parent; topMargin: 60 }
        contentWidth: width
        contentHeight: column.height + 32
        boundsBehavior: Flickable.StopAtBounds
        clip: true
        ScrollBar.vertical: Bar {}
        Column {
            id: column
            x: 26
            width: Math.min(flick.width - 52, page.widest)
        }
    }
}
