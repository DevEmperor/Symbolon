import QtQuick

// A surface of its own with a title and the sign of what it is about.
Rectangle {
    id: card
    property string title
    property string iconName
    property alias tools: toolRow.data
    default property alias content: body.data
    property real padding: 16

    implicitHeight: body.height + body.y + padding
    radius: Theme.radiusCard
    color: Theme.card

    Item {
        id: head
        visible: card.title.length > 0
        x: card.padding
        y: 12
        width: parent.width - 2 * card.padding
        height: visible ? 32 : 0
        Rectangle {
            id: sign
            visible: card.iconName.length > 0
            anchors.verticalCenter: parent.verticalCenter
            width: 28
            height: 28
            radius: 9
            color: Theme.plate
            Icon {
                anchors.centerIn: parent
                iconName: card.iconName
                size: 16
                color: Theme.accent
            }
        }
        Text {
            anchors { left: sign.visible ? sign.right : parent.left; leftMargin: sign.visible ? 10 : 0; right: toolRow.left; rightMargin: 8; verticalCenter: parent.verticalCenter }
            text: card.title
            color: Theme.text
            font.pixelSize: 15
            font.weight: Font.DemiBold
            elide: Text.ElideRight
            Accessible.role: Accessible.Heading
            Accessible.name: text
        }
        Row {
            id: toolRow
            anchors { right: parent.right; rightMargin: -6; verticalCenter: parent.verticalCenter }
            spacing: 2
        }
    }
    Column {
        id: body
        x: card.padding
        y: head.visible ? head.y + head.height + 10 : card.padding
        width: parent.width - 2 * card.padding
        spacing: 8
    }
}
