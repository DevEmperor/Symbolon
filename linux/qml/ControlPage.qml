import QtQuick
import QtQuick.Controls.Basic

// Mouse and keyboard of this PC on the phone. The area stands for its screen.
Item {
    id: page
    readonly property var phone: app.current
    readonly property bool ready: !missing.blocked
    readonly property size screen: phone.screen.width > 0 ? phone.screen : Qt.size(1080, 2340)

    // the phone that is being controlled; another one can be chosen at any time
    property var held: null
    function hold(which) {
        if (held === which)
            return
        if (held)
            held.input("end")
        held = which
        if (held)
            held.input("begin")
    }
    onReadyChanged: hold(ready ? phone : null)
    onPhoneChanged: hold(ready ? phone : null)
    Component.onDestruction: if (held) held.input("end")

    PageTitle {
        id: head
        width: parent.width
        title: "Control phone"
    }
    Missing {
        id: missing
        y: page.height * 0.36
        need: "control"
        permission: "to use the phone for you, which Android calls accessibility"
    }

    Item {
        id: stage
        visible: page.ready
        anchors { left: parent.left; right: parent.right; top: head.bottom; bottom: keys.top; leftMargin: 26; rightMargin: 26; bottomMargin: 10 }
        readonly property real factor: Math.min(width * 0.6 / page.screen.width, height / page.screen.height, 1)

        Rectangle {
            id: pad
            width: page.screen.width * stage.factor
            height: page.screen.height * stage.factor
            radius: 18
            color: Theme.surface
            border { width: pad.activeFocus ? 2 : 1; color: pad.activeFocus ? Theme.accent : Theme.border }
            activeFocusOnTab: true
            Accessible.role: Accessible.Canvas
            Accessible.name: "Screen of the phone"
            Component.onCompleted: forceActiveFocus()

            Rectangle {
                visible: area.containsMouse || area.pressed
                x: area.mouseX - width / 2
                y: area.mouseY - height / 2
                width: area.pressed ? 22 : 14
                height: width
                radius: width / 2
                color: area.pressed ? Theme.accent : "transparent"
                border { width: 2; color: Theme.accent }
                opacity: 0.8
            }
            MouseArea {
                id: area
                anchors.fill: parent
                hoverEnabled: true
                acceptedButtons: Qt.LeftButton | Qt.RightButton
                cursorShape: Qt.BlankCursor
                // the phone hears about the last place at most sixty times a second
                property bool moved: false
                function tell() {
                    page.phone.input("at", { x: Math.max(0, Math.min(1, mouseX / width)), y: Math.max(0, Math.min(1, mouseY / height)) })
                    moved = false
                }
                onPositionChanged: moved = true
                Timer {
                    interval: 16
                    repeat: true
                    running: area.moved
                    onTriggered: area.tell()
                }
                onPressed: event => {
                    pad.forceActiveFocus()
                    if (event.button === Qt.RightButton)
                        return page.phone.input("key", { key: "back" })
                    tell()
                    page.phone.input("down")
                }
                onReleased: event => {
                    if (event.button === Qt.RightButton)
                        return
                    tell()
                    page.phone.input("up")
                }
                onCanceled: page.phone.input("up")
                onWheel: event => {
                    tell()
                    page.phone.input("scroll", { dx: event.angleDelta.x * 0.8, dy: event.angleDelta.y * 0.8 })
                }
            }
            // Escape goes to the phone and does not close the window
            Keys.onShortcutOverride: event => event.accepted = event.key === Qt.Key_Escape
            Keys.onPressed: event => {
                event.accepted = true
                if (event.key === Qt.Key_Escape)
                    page.phone.input("key", { key: "back" })
                else if (event.key === Qt.Key_Backspace)
                    page.phone.input("erase", { count: 1 })
                else if (event.key === Qt.Key_Return || event.key === Qt.Key_Enter)
                    page.phone.input("enter")
                else if (event.key === Qt.Key_Left || event.key === Qt.Key_Right)
                    page.phone.input("key", { key: event.key === Qt.Key_Left ? "left" : "right" })
                else if (event.matches(StandardKey.Paste))
                    app.pasteTo(page.phone)
                else if (event.text.length > 0 && event.text.charCodeAt(0) >= 32 && !(event.modifiers & Qt.ControlModifier))
                    page.phone.input("text", { text: event.text })
                else
                    event.accepted = false
            }
        }

        Column {
            anchors { left: pad.right; leftMargin: 28; right: parent.right; top: parent.top; topMargin: 6 }
            spacing: 14
            component Hint: Column {
                property alias title: what.text
                property alias text: how.text
                width: parent.width
                spacing: 2
                Text { id: what; width: parent.width; color: Theme.text; font.pixelSize: 14; wrapMode: Text.WordWrap }
                Note { id: how; width: parent.width }
            }
            Hint { title: "Click to tap"; text: "Hold the button for a long press. Move while holding to swipe or drag" }
            Hint { title: "Turn the wheel to scroll"; text: "The right button goes back, and so does Escape" }
            Hint { title: "Just type"; text: "Tap into a text field first. Ctrl+V pastes what you have copied here" }
        }
    }

    Row {
        id: keys
        visible: page.ready
        anchors { left: parent.left; leftMargin: 26; bottom: parent.bottom; bottomMargin: 18 }
        spacing: 4
        component Key: IconButton {
            property string key
            implicitWidth: 42
            implicitHeight: 40
            iconSize: 20
            focusPolicy: Qt.NoFocus
            onClicked: page.phone.input("key", { key: key })
        }
        Key { key: "back"; iconName: "back"; tip: "Back" }
        Key { key: "home"; iconName: "home"; tip: "Home screen" }
        Key { key: "recents"; iconName: "apps"; tip: "Recent apps" }
        Key { key: "notifications"; iconName: "bell"; tip: "Notifications" }
        Key { key: "lock"; iconName: "lock"; tip: "Lock" }
    }
}
