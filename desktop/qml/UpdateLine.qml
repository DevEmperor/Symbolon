import QtQuick

// A newer version of the program and the way to it. What is new in it has a window of its own. The first page and the settings show the same line.
Item {
    id: line
    readonly property bool found: updater.version.length > 0
    readonly property bool loading: updater.state === "loading"
    readonly property bool ready: updater.state === "ready"
    readonly property bool failed: updater.state === "failed"
    function megabytes(bytes) { return Math.max(1, Math.round(bytes / 1e6)) }

    implicitHeight: Math.max(48, words.height + 16) + (loading ? 10 : 0)

    Rectangle {
        id: sign
        anchors { left: parent.left; top: parent.top; topMargin: 8 }
        width: 34
        height: 34
        radius: 11
        color: line.failed ? Qt.alpha(Theme.warning, 0.16) : Theme.plate
        Icon { anchors.centerIn: parent; iconName: line.failed ? "warning" : line.ready ? "check" : "receive"; size: 18; color: line.failed ? Theme.warning : Theme.accent }
    }
    Column {
        id: words
        anchors { left: sign.right; leftMargin: 14; right: tools.left; rightMargin: 12; top: parent.top; topMargin: 8 }
        spacing: 3
        Text {
            width: parent.width
            text: line.ready ? "Symbolon " + updater.version + " is installed" : line.loading ? "Downloading Symbolon " + updater.version
                             : line.found ? "Symbolon " + updater.version + " is available" : "The search for updates did not work"
            color: Theme.text
            font { pixelSize: 14; weight: Font.Medium }
            wrapMode: Text.WordWrap
        }
        Note {
            visible: text.length > 0
            width: parent.width
            textFormat: Text.PlainText
            text: line.failed ? updater.problem : line.ready ? "It starts as soon as nothing else is running"
                              : line.loading ? line.megabytes(updater.size * updater.progress) + " of " + line.megabytes(updater.size) + " MB"
                              : line.megabytes(updater.size) + " MB to download"
        }
    }
    Row {
        id: tools
        anchors { right: parent.right; top: parent.top; topMargin: 6 }
        spacing: 4
        TextButton { visible: line.found && !line.failed; flat: true; text: "What is new"; onClicked: list.active = true }
        TextButton {
            visible: !line.loading
            emphasized: line.found && !line.failed
            text: line.ready ? "Restart now" : line.failed ? "Try again" : updater.able ? "Update" : "Open the download page"
            onClicked: line.ready ? updater.restart() : !line.found ? updater.look() : updater.able ? updater.update() : updater.openPage()
        }
        TextButton { visible: line.loading; flat: true; text: "Cancel"; onClicked: updater.cancel() }
    }
    Rectangle {
        visible: line.loading
        anchors { left: words.left; right: words.right; top: words.bottom; topMargin: 8 }
        height: 4
        radius: 2
        color: Theme.surfacePressed
        Rectangle { width: parent.width * updater.progress; height: parent.height; radius: parent.radius; color: Theme.accent }
    }
    Loader {
        id: list
        active: false
        sourceComponent: WhatsNew { onClosed: list.active = false }
    }
}
