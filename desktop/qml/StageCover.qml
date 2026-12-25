import QtQuick
import QtQuick.Controls.Basic

// Lies on the phone as long as there is no picture: the button that begins, and what it is waiting for
Item {
    id: cover
    property var stage
    readonly property var cast: stage.cast
    readonly property bool showing: cast.state !== "off" || cast.waiting
    anchors.fill: parent
    visible: !stage.live

    Rectangle {
        anchors.fill: parent
        radius: cover.stage.body.corner
        color: "#7a000000"
    }
    Column {
        anchors.centerIn: parent
        width: parent.width - 28
        spacing: 16
        Item {
            anchors.horizontalCenter: parent.horizontalCenter
            width: 84
            height: 84
            Rectangle {
                // waits for the answer on the phone
                id: wave
                anchors.centerIn: parent
                width: 84
                height: 84
                radius: 42
                color: "transparent"
                border { width: 2; color: "#ffffff" }
                visible: cover.showing
                SequentialAnimation on scale {
                    running: wave.visible && !Theme.calm
                    loops: Animation.Infinite
                    NumberAnimation { from: 0.8; to: 1.25; duration: 1500; easing.type: Easing.OutCubic }
                }
                SequentialAnimation on opacity {
                    running: wave.visible && !Theme.calm
                    loops: Animation.Infinite
                    NumberAnimation { from: 0.8; to: 0; duration: 1500; easing.type: Easing.OutCubic }
                }
            }
            AbstractButton {
                id: go
                anchors.centerIn: parent
                width: 68
                height: 68
                hoverEnabled: true
                Accessible.name: cover.showing ? "Cancel" : "Show the screen"
                Tip { text: "Cancel"; wanted: go.hovered && cover.showing }
                onClicked: cover.showing ? cover.cast.stop() : cover.cast.start()
                background: Rectangle {
                    radius: 34
                    color: go.pressed || go.hovered ? Theme.accentOver : Theme.accentStrong
                    border { width: go.visualFocus ? 3 : 0; color: "#ffffff" }
                }
                contentItem: Item { Icon { anchors.centerIn: parent; iconName: cover.showing ? "close" : "cast"; size: 28; color: "#ffffff" } }
            }
        }
        Text {
            width: parent.width
            text: cover.cast.waiting ? "Waiting for the phone" : cover.cast.state === "asking" ? "Answer on the phone" : cover.showing ? "Waiting for the picture" : "Show the screen"
            color: "#ffffff"
            font.pixelSize: 17
            font.weight: Font.DemiBold
            horizontalAlignment: Text.AlignHCenter
            wrapMode: Text.WordWrap
        }
        Text {
            visible: text.length > 0
            width: parent.width
            text: cover.cast.state === "asking" && !cover.cast.waiting ? "It asks whether its screen may be shown here" : cover.cast.problem
            color: "#e6ffffff"
            font.pixelSize: 13
            horizontalAlignment: Text.AlignHCenter
            wrapMode: Text.WordWrap
        }
    }
}
