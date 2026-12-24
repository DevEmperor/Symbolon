import QtQuick

// The phone as it really is: its proportions, the roundness of its corners, and its own background
Item {
    id: drawing
    property var phone
    property color ground: Theme.phone
    readonly property var shape: phone ? phone.shape : ({})
    readonly property real proportion: shape.width > 0 ? Math.max(1.2, Math.min(2.4, shape.height / shape.width)) : 2.1
    implicitWidth: Math.round(height / proportion)

    Rectangle {
        id: body
        anchors.fill: parent
        radius: Math.max(6, width * Math.min(0.2, (drawing.shape.corner ?? 0.12) + 0.03))
        color: Theme.dark ? "#050505" : "#1c1a1c"
        opacity: drawing.phone && drawing.phone.connected ? 1 : 0.55
    }
    Picture {
        id: background
        anchors { fill: body; margins: Math.max(2, Math.round(body.width * 0.035)) }
        radius: Math.max(4, body.radius - 2)
        ground: body.color
        opacity: body.opacity
        source: drawing.phone ? drawing.phone.wallpaper : ""
        placeholder: Theme.phoneTile
    }
    // its battery, as a filling at the bottom of the screen
    Text {
        visible: drawing.phone && drawing.phone.battery >= 0 && drawing.height > 90
        anchors { horizontalCenter: parent.horizontalCenter; top: parent.top; topMargin: parent.height * 0.16 }
        text: Qt.formatTime(clock.now, "hh:mm")
        color: background.ready ? "#ffffff" : Theme.text
        style: background.ready ? Text.Raised : Text.Normal
        styleColor: "#66000000"
        font.pixelSize: Math.round(parent.width * 0.24)
        font.weight: Font.DemiBold
    }
    Rectangle {
        // the hole for the camera
        visible: drawing.height > 90
        anchors { horizontalCenter: parent.horizontalCenter; top: parent.top; topMargin: parent.height * 0.045 }
        width: Math.max(3, parent.width * 0.06)
        height: width
        radius: width / 2
        color: "#050505"
    }
    Timer {
        id: clock
        property date now: new Date()
        interval: 10000
        repeat: true
        running: drawing.visible && drawing.height > 90
        triggeredOnStart: true
        onTriggered: now = new Date()
    }
}
