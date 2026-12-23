import QtQuick

// Stands in the middle of a page that has nothing to show: what is missing, one sentence, one button
Column {
    id: empty
    property string title
    property string text
    property string action
    signal clicked

    width: Math.min(parent.width - 60, 380)
    anchors.horizontalCenter: parent.horizontalCenter
    spacing: 8

    Text {
        width: parent.width
        text: empty.title
        textFormat: Text.PlainText
        color: Theme.text
        font.pixelSize: 17
        font.weight: Font.DemiBold
        horizontalAlignment: Text.AlignHCenter
        wrapMode: Text.WordWrap
    }
    Note {
        visible: text.length > 0
        width: parent.width
        text: empty.text
        textFormat: Text.PlainText
        horizontalAlignment: Text.AlignHCenter
    }
    Item {
        visible: empty.action.length > 0
        width: parent.width
        height: 50
        TextButton {
            anchors { horizontalCenter: parent.horizontalCenter; bottom: parent.bottom }
            text: empty.action
            emphasized: true
            onClicked: empty.clicked()
        }
    }
}
