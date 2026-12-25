import QtQuick
import Symbolon 1.0

// The phone with its living screen. The mouse is the finger, and what is typed arrives in the field that is open there.
// While there is no picture, the area still works like a touchpad with the shape of the phone.
Item {
    id: stage
    property var phone
    property bool drawn: true       // with its body around the screen
    default property alias inside: slot.data
    readonly property var cast: phone.mirror
    readonly property bool live: cast.state === "running" && video.ready
    readonly property bool usable: phone.connected && (phone.can.control ?? "yes") === "yes"
    readonly property bool typing: keys.activeFocus
    readonly property size screen: cast.size.width > 0 ? cast.size : phone.screen.width > 0 ? phone.screen
        : phone.shape.width > 0 ? Qt.size(phone.shape.width, phone.shape.height) : Qt.size(1080, 2340)
    readonly property real rim: drawn ? 9 : 0
    readonly property real factor: Math.max(0.01, Math.min((width - 2 * rim) / screen.width, (height - 2 * rim) / screen.height))
    readonly property alias body: body

    function press(key) {
        phone.input("key", { key: key })
        keys.forceActiveFocus()
    }

    // --- which phone is in use ------------------------------------------------------------------------------
    property var held: null
    readonly property var wanted: usable && visible ? phone : null
    onWantedChanged: hold(wanted)
    Component.onCompleted: {
        hold(wanted)
        keys.forceActiveFocus()
    }
    Component.onDestruction: hold(null)
    function hold(which) {
        if (held === which)
            return
        if (held)
            held.input("end")
        held = which
        if (held)
            held.input("begin")
    }

    Rectangle {
        id: body
        anchors.centerIn: parent
        width: Math.round(stage.screen.width * stage.factor) + 2 * stage.rim
        height: Math.round(stage.screen.height * stage.factor) + 2 * stage.rim
        readonly property real corner: stage.drawn ? Math.min(0.16, stage.phone.shape.corner ?? 0.1) * Math.min(glass.width, glass.height) : 0
        radius: corner + stage.rim
        color: "#0b0a0b"

        Item {
            id: glass
            anchors { fill: parent; margins: stage.rim }
            Rectangle {
                anchors.fill: parent
                visible: !stage.live && !background.ready
                radius: body.corner
                color: Theme.phoneTile
            }
            VideoView {
                // not a Picture: the corners of a very round phone would reach beyond its body
                id: background
                anchors.fill: parent
                visible: !stage.live && ready
                still: stage.phone.wallpaper
                radius: body.corner
            }
            VideoView {
                id: video
                anchors.fill: parent
                visible: ready
                source: stage.cast
                radius: body.corner
            }
            Rectangle {
                // a smooth edge around the picture
                visible: stage.drawn && (stage.live || background.ready)
                anchors { fill: parent; margins: -2 }
                radius: body.corner + 2
                color: "transparent"
                border { width: 3; color: body.color }
            }

            FingerArea {
                anchors.fill: parent
                enabled: stage.usable
                follows: !stage.live
                onPressedChanged: if (pressed) keys.forceActiveFocus()
                onInput: (kind, values) => stage.phone.input(kind, values)
                onKey: name => stage.press(name)
            }
            Item {
                id: slot
                anchors.fill: parent
            }
        }
        Rectangle {
            visible: stage.usable && stage.typing && stage.drawn
            anchors { fill: parent; margins: -3 }
            radius: parent.radius + 3
            color: "transparent"
            border { width: 1.5; color: Theme.accent }
            opacity: 0.55
        }
    }

    // a field that nobody sees: this way, accents and other writing systems work as well
    TextInput {
        id: keys
        width: 1
        height: 1
        opacity: 0
        enabled: stage.usable
        // its blinking would draw the whole window again and again
        onCursorVisibleChanged: if (cursorVisible) cursorVisible = false
        inputMethodHints: Qt.ImhNoPredictiveText | Qt.ImhNoAutoUppercase
        Accessible.role: Accessible.Canvas
        Accessible.name: "Screen of the phone"
        onTextEdited: {
            if (text.length > 0)
                stage.phone.input("text", { text: text })
            clear()
        }
        readonly property var plain: ({
            [Qt.Key_Escape]: "back", [Qt.Key_Left]: "left", [Qt.Key_Right]: "right", [Qt.Key_Up]: "up", [Qt.Key_Down]: "down",
            [Qt.Key_Home]: "start", [Qt.Key_End]: "end", [Qt.Key_Tab]: "tab", [Qt.Key_Delete]: "delete"
        })
        // Escape goes to the phone and does not leave this field
        Keys.onShortcutOverride: event => event.accepted = event.key === Qt.Key_Escape
        Keys.onPressed: event => {
            event.accepted = true
            if (event.key === Qt.Key_Backspace)
                stage.phone.input("erase", { count: 1 })
            else if (event.key === Qt.Key_Return || event.key === Qt.Key_Enter)
                stage.phone.input("enter")
            else if (event.matches(StandardKey.Paste))
                app.pasteTo(stage.phone)
            else if (event.matches(StandardKey.Copy))
                stage.press("copy")
            else if (event.matches(StandardKey.Cut))
                stage.press("cut")
            else if (event.matches(StandardKey.SelectAll))
                stage.press("all")
            else if (event.matches(StandardKey.Undo))
                stage.press("undo")
            else if (plain[event.key] && !(event.modifiers & (Qt.ControlModifier | Qt.AltModifier)))
                stage.press(plain[event.key])
            else
                event.accepted = false
        }
    }
}
