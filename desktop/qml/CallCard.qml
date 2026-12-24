import QtQuick

// A call on the phone, with what can be done about it from here
Rectangle {
    id: card
    property var call
    // in a small window the buttons go below the name
    readonly property bool narrow: width < 520 && call.state === "ringing"

    height: narrow ? 128 : 80
    radius: Theme.radiusCard
    color: Theme.phone

    Picture {
        id: face
        visible: card.call.photo.length > 0
        anchors { left: parent.left; leftMargin: 16; top: parent.top; topMargin: 16 }
        width: 48
        height: 48
        radius: 24
        ground: card.color
        source: card.call.photo
    }
    Rectangle {
        visible: !face.visible
        anchors.fill: face
        radius: 24
        color: Theme.phoneTile
        Icon { anchors.centerIn: parent; iconName: "call"; size: 22; color: Theme.phoneMark }
    }
    Column {
        anchors {
            left: face.right
            leftMargin: 14
            right: end.visible ? end.left : card.narrow || !buttons.visible ? parent.right : buttons.left
            rightMargin: 14
            verticalCenter: face.verticalCenter
        }
        spacing: 2
        Text { width: parent.width; text: card.call.who; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 16; font.weight: Font.DemiBold; elide: Text.ElideRight }
        Text { width: parent.width; text: card.call.state === "ringing" ? "Incoming call" : "Call on the phone"; color: Theme.textDim; font.pixelSize: 13; elide: Text.ElideRight }
    }
    TextButton {
        id: end
        visible: card.call.state === "talking"
        anchors { right: parent.right; rightMargin: 16; verticalCenter: parent.verticalCenter }
        text: "Hang up"
        onClicked: card.call.act("decline")
    }
    Row {
        id: buttons
        visible: card.call.state === "ringing"
        anchors { right: parent.right; rightMargin: 16; bottom: parent.bottom; bottomMargin: card.narrow ? 14 : 21 }
        spacing: 6
        TextButton { flat: true; text: "Silence"; onClicked: card.call.act("silence") }
        TextButton { text: "Decline"; onClicked: card.call.act("decline") }
        TextButton { text: "Accept"; emphasized: true; fill: "#1f7a4a"; fillOver: "#19673e"; onClicked: card.call.act("accept") }
    }
}
