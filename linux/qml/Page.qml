import QtQuick
import QtQuick.Controls.Basic

// A page with a title whose content scrolls. Long lines are hard to read, so it does not get wider than this.
Item {
    id: page
    property alias title: head.title
    property alias tools: head.tools
    default property alias content: column.data
    property int widest: 660

    PageTitle {
        id: head
        width: parent.width
    }
    Flickable {
        id: flick
        anchors { fill: parent; topMargin: head.height }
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
