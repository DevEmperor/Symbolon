import QtQuick

// Title of a page, with buttons next to those of the window
Item {
    id: head
    property string title
    default property alias tools: toolRow.data
    // the buttons may say in words what they do
    readonly property bool roomy: width >= 700
    implicitHeight: 60

    Text {
        anchors { left: parent.left; leftMargin: 26; right: toolRow.left; rightMargin: 12; verticalCenter: parent.top; verticalCenterOffset: 31 }
        text: head.title
        textFormat: Text.PlainText
        color: Theme.text
        font.pixelSize: 23
        font.weight: Font.DemiBold
        font.letterSpacing: -0.2
        elide: Text.ElideRight
        Accessible.role: Accessible.Heading
        Accessible.name: text
    }
    Row {
        id: toolRow
        anchors { right: parent.right; rightMargin: 134;verticalCenter: parent.top; verticalCenterOffset: 29 }
        spacing: 4
    }
}
