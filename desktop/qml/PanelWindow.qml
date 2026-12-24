import QtQuick
import QtQuick.Window

// The panel of the tray as a window without a frame. The program shows it and chooses its place.
Window {
    id: window
    title: "Symbolon"
    color: "transparent"
    flags: Qt.Tool | Qt.FramelessWindowHint | Qt.WindowStaysOnTopHint
    width: panel.implicitWidth
    height: panel.implicitHeight
    property bool seen: false
    onActiveChanged: {
        if (active)
            seen = true
        else if (seen)
            app.closePanel()
    }
    QuickPanel {
        id: panel
        anchors.fill: parent
        onDone: app.closePanel()
    }
    Shortcut { sequence: "Escape"; onActivated: app.closePanel() }
}
