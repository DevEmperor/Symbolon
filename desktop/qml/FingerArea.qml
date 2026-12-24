import QtQuick

// Lies on a picture of the phone, and the mouse becomes the finger there
MouseArea {
    id: area
    property bool follows: false             // the phone hears about the mouse without a button as well
    signal input(string kind, var values)    // see "phone-input" in docs/PROTOCOL.md
    signal key(string name)                  // the other buttons of the mouse

    hoverEnabled: true
    acceptedButtons: Qt.LeftButton | Qt.RightButton | Qt.MiddleButton
    // the phone hears about the last place at most sixty times a second
    property bool moved: false
    function tell() {
        input("at", { x: Math.max(0, Math.min(1, mouseX / width)), y: Math.max(0, Math.min(1, mouseY / height)) })
        moved = false
    }
    onPositionChanged: moved = pressed || follows
    Timer {
        interval: 16
        repeat: true
        running: area.moved
        onTriggered: area.tell()
    }
    onPressed: event => {
        if (event.button === Qt.RightButton)
            return key("back")
        if (event.button === Qt.MiddleButton)
            return key("home")
        tell()
        input("down", {})
    }
    onReleased: event => {
        if (event.button !== Qt.LeftButton)
            return
        tell()
        input("up", {})
    }
    onCanceled: input("up", {})
    onWheel: event => {
        tell()
        if (event.modifiers & Qt.ControlModifier)
            input("zoom", { by: Math.pow(1.35, event.angleDelta.y / 120) })
        else
            input("scroll", { dx: event.angleDelta.x * 0.8, dy: event.angleDelta.y * 0.8 })
    }

    Rectangle {
        // where the finger is
        visible: area.pressedButtons & Qt.LeftButton
        x: area.mouseX - width / 2
        y: area.mouseY - height / 2
        width: 26
        height: 26
        radius: 13
        color: "#66ffffff"
        border { width: 1.5; color: "#99000000" }
    }
}
