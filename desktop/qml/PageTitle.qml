import QtQuick

// Title of a page, with buttons next to those of the window
Item {
    id: head
    property string title
    default property alias tools: toolRow.data
    implicitHeight: 60

    Text {
        anchors { left: parent.left; leftMargin: 26; right: toolRow.left; rightMargin: 12; verticalCenter: parent.top; verticalCenterOffset: 31 }
        text: head.title
        textFormat: Text.PlainText
        color: Theme.text
        font.pixelSize: 20
        font.weight: Font.DemiBold
        elide: Text.ElideRight
        Accessible.role: Accessible.Heading
        Accessible.name: text
    }
    Row {
        id: toolRow
        anchors { right: parent.right; rightMargin: 92; verticalCenter: parent.top; verticalCenterOffset: 29 }
        spacing: 4
    }
}
