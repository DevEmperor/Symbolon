import QtQuick
import QtQuick.Layouts

// The buttons next to the living screen of the phone
Rectangle {
    id: tools
    property var stage
    readonly property var cast: stage.cast
    property bool alone: false      // in a window of its own
    property bool full: false       // which fills the screen
    property bool flat: false       // side by side instead of one below the other
    signal leave                    // back into the main window, or out of it
    signal toggleFull

    radius: 17
    color: alone ? Theme.raised : Theme.card
    border { width: alone ? 1 : 0; color: Theme.border }
    implicitWidth: grid.implicitWidth + 10
    implicitHeight: grid.implicitHeight + 10

    component Tool: IconButton {
        property string key
        implicitWidth: 40
        implicitHeight: 40
        iconSize: 20
        focusPolicy: Qt.NoFocus
        tipBeside: !tools.flat
        onClicked: if (key) tools.stage.press(key)
    }
    component Gap: Rectangle {
        Layout.alignment: Qt.AlignCenter
        Layout.margins: 3
        implicitWidth: tools.flat ? 1 : 22
        implicitHeight: tools.flat ? 22 : 1
        color: Theme.border
    }

    GridLayout {
        id: grid
        anchors.centerIn: parent
        flow: tools.flat ? GridLayout.LeftToRight : GridLayout.TopToBottom
        rows: tools.flat ? 1 : 20
        columns: tools.flat ? 20 : 1
        rowSpacing: 1
        columnSpacing: 1

        Tool { key: "back"; iconName: "back"; tip: "Back (right mouse button)"; enabled: tools.stage.usable; opacity: enabled ? 1 : 0.4 }
        Tool { key: "home"; iconName: "home"; tip: "Home screen (middle mouse button)"; enabled: tools.stage.usable; opacity: enabled ? 1 : 0.4 }
        Tool { key: "recents"; iconName: "grid"; tip: "Recent apps"; enabled: tools.stage.usable; opacity: enabled ? 1 : 0.4 }
        Gap {}
        Tool { key: "notifications"; iconName: "bell"; tip: "Notifications"; enabled: tools.stage.usable; opacity: enabled ? 1 : 0.4 }
        Tool { key: "switches"; iconName: "sliders"; tip: "Quick settings"; enabled: tools.stage.usable; opacity: enabled ? 1 : 0.4 }
        Gap {}
        Tool {
            visible: tools.cast.hasSound
            iconName: tools.cast.muted ? "muted" : "volume"
            tip: tools.cast.muted ? "Sound on" : "Sound off"
            onClicked: tools.cast.muted = !tools.cast.muted
        }
        Tool {
            visible: tools.stage.phone.can.dark === "yes"
            iconName: "phone-dark"
            tint: settings.mirrorDark ? Theme.accent : "transparent"
            tip: settings.mirrorDark ? "Light up the phone again" : "Keep the phone itself dark"
            onClicked: settings.mirrorDark = !settings.mirrorDark
        }
        Tool { iconName: "camera"; tip: "Save a picture"; onClicked: tools.cast.capture() }
        Tool {
            iconName: tools.cast.recording ? "stop" : "record"
            tint: tools.cast.recording ? Theme.accent : "transparent"
            tip: tools.cast.recording ? "Stop recording" : "Record a video"
            onClicked: tools.cast.record(!tools.cast.recording)
        }
        Text {
            visible: tools.cast.recording
            Layout.alignment: Qt.AlignCenter
            text: Math.floor(tools.cast.seconds / 60) + ":" + String(tools.cast.seconds % 60).padStart(2, "0")
            color: Theme.accent
            font.pixelSize: 12
            font.weight: Font.DemiBold
            font.features: { "tnum": 1 }
        }
        Gap {}
        Tool {
            iconName: tools.alone ? "receive" : "open"
            tip: tools.alone ? "Back into the main window" : "Into a window of its own"
            onClicked: tools.leave()
        }
        Tool {
            visible: tools.alone && !tools.full && app.canKeepAbove
            iconName: "layers"
            tint: settings.mirrorAbove ? Theme.accent : "transparent"
            tip: settings.mirrorAbove ? "Let other windows cover it" : "Keep in front of other windows"
            onClicked: settings.mirrorAbove = !settings.mirrorAbove
        }
        Tool {
            visible: tools.alone
            iconName: "fullscreen"
            tip: tools.full ? "End full screen (F11)" : "Full screen (F11)"
            onClicked: tools.toggleFull()
        }
        Tool { iconName: "close"; tip: "Stop showing the screen"; onClicked: tools.cast.stop() }
    }
}
