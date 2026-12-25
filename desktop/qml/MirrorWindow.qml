import QtQuick
import QtQuick.Window

// The phone as an object on the desktop: its body with the living screen, and its buttons next to it
Window {
    id: window
    property var phone: app.mirrored
    Component.onCompleted: {
        // from here on without the binding: on its way out, the window still needs its phone
        phone = app.mirrored
        fit()
        show()
    }
    readonly property bool full: visibility === Window.FullScreen
    readonly property bool lying: stage.screen.width > stage.screen.height
    readonly property real strip: full ? 0 : 60

    title: phone ? phone.name : "Symbolon"
    color: full ? "#000000" : "transparent"
    flags: Qt.Window | Qt.FramelessWindowHint
    minimumWidth: 240
    minimumHeight: 240
    onClosing: app.closeMirror(false)
    // the desktop knows the window only once it is there
    property bool raised: false
    onActiveChanged: if (active && !raised) { raised = true; if (settings.mirrorAbove) app.keepAbove(window, true) }
    readonly property bool above: settings.mirrorAbove
    onAboveChanged: if (raised) app.keepAbove(window, above)

    // as long as is comfortable. The buttons are next to a phone that stands, and below one that lies
    function fit() {
        if (full)
            return
        const part = Math.min(stage.screen.width, stage.screen.height) / Math.max(stage.screen.width, stage.screen.height)
        const long = Math.round(lying ? Math.min(Screen.desktopAvailableWidth * 0.62, 1100) : Math.min(Screen.desktopAvailableHeight * 0.82, 900))
        const short = Math.round(long * part + 2 * stage.rim * (1 - part))
        width = lying ? long : short + strip
        height = lying ? short + strip : long
    }
    onLyingChanged: fit()

    PhoneStage {
        id: stage
        anchors { fill: parent; rightMargin: window.lying ? 0 : window.strip; bottomMargin: window.lying ? window.strip : 0 }
        phone: window.phone
        drawn: !window.full
        StageCover { stage: stage }
    }
    // the rim of the phone moves the window
    Item {
        z: -1
        anchors.fill: parent
        DragHandler {
            target: null
            enabled: !window.full
            onActiveChanged: if (active) window.startSystemMove()
        }
    }

    MirrorTools {
        id: tools
        stage: stage
        alone: true
        full: window.full
        flat: window.lying && !window.full
        // in full screen, it comes when the mouse goes to the edge
        readonly property bool shown: !window.full || edge.containsMouse || over.hovered
        x: window.full ? (shown ? window.width - width - 14 : window.width) : flat ? (window.width - width) / 2 : (stage.width + stage.body.width) / 2 + 10
        y: flat ? (stage.height + stage.body.height) / 2 + 10 : (window.height - height) / 2
        onLeave: app.closeMirror(true)
        onToggleFull: window.toggle()
        Behavior on x { enabled: window.full; NumberAnimation { duration: Theme.anim; easing.type: Easing.OutCubic } }
        HoverHandler { id: over }
        DragHandler {
            target: null
            enabled: !window.full
            onActiveChanged: if (active) window.startSystemMove()
        }
    }
    MouseArea {
        id: edge
        visible: window.full
        anchors { right: parent.right; top: parent.top; bottom: parent.bottom }
        width: 24
        hoverEnabled: true
        acceptedButtons: Qt.NoButton
    }

    function toggle() {
        full ? showNormal() : showFullScreen()
    }
    Shortcut { sequence: "F11"; onActivated: window.toggle() }
    Shortcut { sequences: [StandardKey.Close]; onActivated: window.close() }

    // files for the phone
    DropArea {
        id: drop
        anchors.fill: parent
        keys: ["text/uri-list"]
        enabled: window.phone && window.phone.connected
        onDropped: event => {
            event.acceptProposedAction()
            window.phone.transfers.sendFiles(event.urls)
        }
    }
    Rectangle {
        visible: drop.containsDrag
        parent: stage.body
        anchors.fill: parent
        radius: stage.body.radius
        color: "#c0000000"
        border { width: 2; color: Theme.accent }
        Text {
            anchors.centerIn: parent
            width: parent.width - 30
            text: "Send to " + (window.phone ? window.phone.name : "")
            textFormat: Text.PlainText
            color: "#ffffff"
            font.pixelSize: 19
            font.weight: Font.DemiBold
            horizontalAlignment: Text.AlignHCenter
            wrapMode: Text.WordWrap
        }
    }

    // changes the size at its corners and edges
    Repeater {
        model: [
            { edge: Qt.BottomEdge | Qt.RightEdge, shape: Qt.SizeFDiagCursor }, { edge: Qt.BottomEdge | Qt.LeftEdge, shape: Qt.SizeBDiagCursor },
            { edge: Qt.TopEdge | Qt.LeftEdge, shape: Qt.SizeFDiagCursor }, { edge: Qt.TopEdge | Qt.RightEdge, shape: Qt.SizeBDiagCursor }
        ]
        MouseArea {
            required property var modelData
            visible: !window.full
            width: 16
            height: 16
            x: modelData.edge & Qt.LeftEdge ? 0 : stage.width - width
            y: modelData.edge & Qt.TopEdge ? 0 : window.height - height
            cursorShape: modelData.shape
            onPressed: window.startSystemResize(modelData.edge)
        }
    }
}
