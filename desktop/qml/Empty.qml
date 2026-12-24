import QtQuick

// Stands in the middle of a page that has nothing to show: what is missing, one sentence, one button
Column {
    id: empty
    property string iconName
    property string title
    property string text
    property string action
    signal clicked

    width: Math.min(parent.width - 60, 400)
    anchors.horizontalCenter: parent.horizontalCenter
    spacing: 8

    Item {
        visible: empty.iconName.length > 0
        width: parent.width
        height: 78
        // the place where something belongs
        Joint {
            anchors.horizontalCenter: parent.horizontalCenter
            width: 104
            height: 62
            corner: 16
            swing: 6
            gap: 8
            split: 0.56
            missing: true
            closed: false
            leftColor: Theme.tile
            Icon { anchors.centerIn: parent; iconName: empty.iconName; size: 24; color: Theme.textDim }
        }
    }
    Text {
        width: parent.width
        text: empty.title
        textFormat: Text.PlainText
        color: Theme.text
        font.pixelSize: 18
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
