import QtQuick
import QtQuick.Controls.Basic
import QtQuick.Window
import Symbolon 1.0

// One app of the phone. It runs there on a display that has exactly the size of this window
Window {
    id: window
    readonly property bool large: visibility === Window.Maximized || visibility === Window.FullScreen
    readonly property bool live: cast.state === "running" && video.ready
    readonly property bool helped: cast.phone.can.helper === "yes"
    property bool began: false

    title: cast.name
    color: "transparent"
    flags: Qt.Window | Qt.FramelessWindowHint
    minimumWidth: 260
    minimumHeight: 260
    Component.onCompleted: {
        const known = cast.first.width > 0
        const tall = Math.min(860, Math.round(Screen.desktopAvailableHeight * 0.84))
        const wanted = known ? Qt.size(cast.first.width, cast.first.height) : Qt.size(Math.round((tall - bar.height) * 0.48), tall - bar.height)
        width = Math.min(Screen.desktopAvailableWidth - 20, wanted.width + 2 * glass.rim)
        height = Math.min(Screen.desktopAvailableHeight - 20, wanted.height + bar.height + glass.rim)
        show()
        room.tell()
        keys.forceActiveFocus()
    }
    // the desktop knows the window only once it is there
    onActiveChanged: if (active && !raised) { raised = true; if (cast.above) app.keepAbove(window, true) }
    property bool raised: false
    onClosing: app.closeApp(cast)
    // nobody sees it, so the phone can rest
    readonly property bool away: visibility === Window.Minimized && !active
    onAwayChanged: cast.paused = away

    Connections {
        target: cast
        function onChanged() {
            if (cast.state !== "off")
                window.began = true
            else if (window.began && cast.problem.length === 0)
                window.close()
        }
    }

    function press(code, meta) { cast.input("press", { code: code, meta: meta ?? 0 }) }
    function back() { press(4) }

    Rectangle {
        id: frame
        anchors.fill: parent
        radius: window.large ? 0 : Theme.radius
        color: Theme.side
        border { width: window.large ? 0 : 1; color: Theme.border }

        // --- the bar ---------------------------------------------------------------------------------------
        Item {
            id: bar
            anchors { left: parent.left; right: parent.right; top: parent.top }
            height: 46
            DragHandler {
                target: null
                grabPermissions: PointerHandler.TakeOverForbidden
                onActiveChanged: if (active) window.startSystemMove()
            }
            TapHandler { onDoubleTapped: window.toggle() }
            TapHandler { acceptedButtons: Qt.RightButton; onTapped: menu.popup() }
            Image {
                id: sign
                anchors { left: parent.left; leftMargin: 14; verticalCenter: parent.verticalCenter }
                width: 24
                height: 24
                sourceSize: Qt.size(48, 48)
                source: cast.icon
                mipmap: true
            }
            Text {
                anchors { left: sign.status === Image.Ready ? sign.right : parent.left; leftMargin: sign.status === Image.Ready ? 10 : 16; right: buttons.left; rightMargin: 6; verticalCenter: parent.verticalCenter }
                text: cast.name
                textFormat: Text.PlainText
                color: Theme.text
                font.pixelSize: 14
                font.weight: Font.DemiBold
                elide: Text.ElideRight
            }
            Row {
                id: buttons
                anchors { right: parent.right; rightMargin: 8; verticalCenter: parent.verticalCenter }
                spacing: 2
                IconButton { iconName: "back"; tip: "Back (right mouse button)"; focusPolicy: Qt.NoFocus; enabled: window.live; opacity: enabled ? 1 : 0.4; onClicked: window.back() }
                IconButton { iconName: "more"; tip: "More"; focusPolicy: Qt.NoFocus; onClicked: menu.popup(this, 0, height + 4) }
                IconButton { iconName: "minimize"; tip: "Minimize"; focusPolicy: Qt.NoFocus; onClicked: window.showMinimized() }
                IconButton { iconName: window.large ? "restore" : "maximize"; iconSize: 16; tip: window.large ? "Restore" : "Maximize"; focusPolicy: Qt.NoFocus; onClicked: window.toggle() }
                IconButton { iconName: "close"; tip: "Close"; focusPolicy: Qt.NoFocus; onClicked: window.close() }
            }
        }
        PopupMenu {
            id: menu
            property bool listed: false
            onAboutToShow: listed = app.inMenu(cast.phone, cast.app)
            onClosed: keys.forceActiveFocus()
            PopupItem { text: "Show everything larger"; iconName: "plus"; onTriggered: cast.enlarge(1) }
            PopupItem { text: "Show everything smaller"; iconName: "minus"; onTriggered: cast.enlarge(-1) }
            PopupItem { text: "Turn the window"; iconName: "rotate"; enabled: !window.large; onTriggered: window.turn() }
            PopupItem { visible: app.canKeepAbove; text: "Keep in front"; iconName: "layers"; chosen: cast.above; onTriggered: { cast.above = !cast.above; app.keepAbove(window, cast.above) } }
            PopupItem { visible: cast.phone.can.windowSound === "yes"; text: "Sound of the phone here"; iconName: "volume"; chosen: settings.appSound; onTriggered: settings.appSound = !settings.appSound }
            PopupItem { text: "Save a picture"; iconName: "camera"; enabled: window.live; onTriggered: cast.capture() }
            PopupItem { visible: !menu.listed; text: "Add to the start menu"; iconName: "monitor"; onTriggered: app.putInMenu(cast.phone, cast.app, cast.name, true) }
            PopupItem { text: "Open on the phone"; iconName: "phone"; onTriggered: { cast.phone.apps.start(cast.app); window.close() } }
        }

        // files for the phone
        DropArea {
            id: drop
            anchors.fill: parent
            keys: ["text/uri-list"]
            enabled: cast.phone.connected
            onDropped: event => {
                event.acceptProposedAction()
                cast.phone.transfers.sendFiles(event.urls)
            }
        }

        // --- the app ---------------------------------------------------------------------------------------
        Item {
            id: room
            anchors { fill: parent; topMargin: bar.height; leftMargin: glass.rim; rightMargin: glass.rim; bottomMargin: glass.rim }
            function tell() {
                if (window.visible)
                    cast.fit(width, height, Screen.devicePixelRatio)
            }
            onWidthChanged: tell()
            onHeightChanged: tell()
            Rectangle {
                id: glass
                readonly property real rim: window.large ? 0 : 6
                anchors.centerIn: parent
                // while the window is pulled, the old picture keeps its shape
                readonly property real part: cast.size.width > 0 ? Math.min(room.width / cast.size.width, room.height / cast.size.height) : 0
                width: window.live ? Math.round(cast.size.width * part) : room.width
                height: window.live ? Math.round(cast.size.height * part) : room.height
                radius: window.large ? 0 : Theme.radius - rim
                color: Theme.bg

                VideoView {
                    id: video
                    anchors.fill: parent
                    visible: window.live
                    source: cast
                    radius: parent.radius
                }
                FingerArea {
                    anchors.fill: parent
                    enabled: window.live
                    onPressedChanged: if (pressed) keys.forceActiveFocus()
                    onInput: (kind, values) => cast.input(kind, values)
                    onKey: name => { if (name === "back") window.back() }
                }

                // before the first picture, and when something went wrong
                Column {
                    visible: !window.live
                    anchors.centerIn: parent
                    width: Math.min(300, parent.width - 36)
                    spacing: 14
                    Image {
                        anchors.horizontalCenter: parent.horizontalCenter
                        visible: status === Image.Ready
                        width: 64
                        height: 64
                        sourceSize: Qt.size(128, 128)
                        source: cast.icon
                        mipmap: true
                    }
                    BusyDots { anchors.horizontalCenter: parent.horizontalCenter; visible: cast.state !== "off" }
                    Note {
                        visible: cast.problem.length > 0
                        width: parent.width
                        text: cast.problem
                        horizontalAlignment: Text.AlignHCenter
                    }
                    TextButton {
                        visible: cast.state === "off" && cast.problem.length > 0 && cast.phone.connected
                        anchors.horizontalCenter: parent.horizontalCenter
                        emphasized: true
                        text: window.helped ? "Open again" : "Start the helper"
                        onClicked: window.helped ? cast.again() : app.askForHelper(cast.phone)
                    }
                }
                Rectangle {
                    visible: drop.containsDrag
                    anchors.fill: parent
                    radius: parent.radius
                    color: "#c0000000"
                    border { width: 2; color: Theme.accent }
                    Text {
                        anchors.centerIn: parent
                        width: parent.width - 30
                        text: "Send to " + cast.phone.name
                        textFormat: Text.PlainText
                        color: "#ffffff"
                        font.pixelSize: 19
                        font.weight: Font.DemiBold
                        horizontalAlignment: Text.AlignHCenter
                        wrapMode: Text.WordWrap
                    }
                }
            }
        }
    }

    // --- the keyboard ---------------------------------------------------------------------------------------
    // a field that nobody sees: this way, accents and other writing systems work as well
    TextInput {
        id: keys
        width: 1
        height: 1
        opacity: 0
        enabled: window.live
        onEnabledChanged: if (enabled) forceActiveFocus()
        // its blinking would draw the whole window again and again
        onCursorVisibleChanged: if (cursorVisible) cursorVisible = false
        inputMethodHints: Qt.ImhNoPredictiveText | Qt.ImhNoAutoUppercase
        Accessible.role: Accessible.Canvas
        Accessible.name: cast.name
        onTextEdited: {
            if (text.length > 0)
                cast.input("text", { text: text })
            clear()
        }
        // the numbers that Android gives them
        readonly property var plain: ({
            [Qt.Key_Escape]: 4, [Qt.Key_Left]: 21, [Qt.Key_Right]: 22, [Qt.Key_Up]: 19, [Qt.Key_Down]: 20, [Qt.Key_Home]: 122, [Qt.Key_End]: 123,
            [Qt.Key_PageUp]: 92, [Qt.Key_PageDown]: 93, [Qt.Key_Tab]: 61, [Qt.Key_Backtab]: 61, [Qt.Key_Delete]: 112, [Qt.Key_Backspace]: 67,
            [Qt.Key_Return]: 66, [Qt.Key_Enter]: 66
        })
        function meta(event) {
            return (event.modifiers & Qt.ShiftModifier ? 0x41 : 0) | (event.modifiers & Qt.ControlModifier ? 0x3000 : 0) | (event.modifiers & Qt.AltModifier ? 0x12 : 0)
        }
        Keys.onShortcutOverride: event => event.accepted = event.key === Qt.Key_Escape
        Keys.onPressed: event => {
            event.accepted = true
            if (event.matches(StandardKey.Paste))
                cast.paste()
            else if (event.matches(StandardKey.Copy))
                cast.input("copy")
            else if (event.matches(StandardKey.Cut))
                cast.input("cut")
            else if (plain[event.key])
                window.press(plain[event.key], meta(event))
            else if (event.key >= Qt.Key_F1 && event.key <= Qt.Key_F12)
                window.press(131 + event.key - Qt.Key_F1, meta(event))
            else if ((event.modifiers & Qt.ControlModifier) && !(event.modifiers & Qt.AltModifier) && event.key >= Qt.Key_A && event.key <= Qt.Key_Z)
                window.press(29 + event.key - Qt.Key_A, meta(event))
            else
                event.accepted = false
        }
    }
    Shortcut { sequences: [StandardKey.Close]; onActivated: window.close() }
    Shortcut { sequences: [StandardKey.ZoomIn, "Ctrl++", "Ctrl+="]; onActivated: cast.enlarge(1) }
    Shortcut { sequences: [StandardKey.ZoomOut, "Ctrl+-"]; onActivated: cast.enlarge(-1) }
    Shortcut { sequence: "Ctrl+0"; onActivated: cast.enlarge(0) }

    function toggle() { large ? showNormal() : showMaximized() }
    function turn() {
        const wide = room.height + 2 * glass.rim
        const tall = room.width + bar.height + glass.rim
        width = Math.min(wide, Screen.desktopAvailableWidth - 20)
        height = Math.min(tall, Screen.desktopAvailableHeight - 20)
    }

    ResizeEdges { target: window; visible: !window.large }
}
