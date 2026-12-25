import QtQuick
import QtQuick.Controls.Basic

// The phone, as large as there is room for: its living screen, and mouse and keyboard on it
Item {
    id: page
    readonly property var phone: app.current
    readonly property var cast: phone.mirror
    readonly property string control: !phone.connected ? "away" : phone.can.control ?? "yes"
    readonly property bool showing: cast.state !== "off" || cast.waiting
    readonly property bool elsewhere: app.mirrored === phone
    readonly property bool wide: width > 700

    // what nobody sees, the phone does not have to send
    property var held: null
    function hold(which) {
        if (held && held !== which && app.mirrored !== held)
            held.mirror.paused = true
        held = which
        if (held)
            held.mirror.paused = false
    }
    onPhoneChanged: hold(phone)
    Component.onCompleted: hold(phone)
    Component.onDestruction: hold(null)

    PageTitle {
        id: head
        width: parent.width
        title: "Screen"
    }

    Empty {
        visible: !page.phone.connected && !page.elsewhere
        y: page.height * 0.36
        iconName: "phone"
        title: page.phone.name + " is not connected"
        text: "It connects by itself as soon as it is in the same Wi-Fi"
    }
    Empty {
        visible: page.elsewhere
        y: page.height * 0.36
        iconName: "phone"
        title: "In a window of its own"
        text: "The screen of " + page.phone.name + " is shown there"
        action: "Bring it back here"
        onClicked: app.closeMirror(true)
    }

    Loader {
        id: room
        active: page.phone.connected && !page.elsewhere
        anchors { left: parent.left; right: parent.right; top: head.bottom; bottom: parent.bottom; leftMargin: 26; rightMargin: 26; topMargin: 2; bottomMargin: 22 }
        sourceComponent: Item {
            id: scene
            // a phone that lies has its buttons below it
            readonly property bool lying: page.showing && stage.screen.width > stage.screen.height
            readonly property real aside: lying ? 0 : page.showing ? 66 : page.wide ? Math.min(400, width * 0.5) + 36 : 0

            PhoneStage {
                id: stage
                phone: page.phone
                height: parent.height - (scene.lying ? 66 : 0)
                width: Math.min(Math.max(80, parent.width - scene.aside), height * screen.width / screen.height + 2 * rim)
                x: Math.max(0, (parent.width - width - scene.aside) / 2)
                Behavior on x { enabled: !Theme.calm; NumberAnimation { duration: Theme.anim; easing.type: Easing.OutCubic } }
                StageCover { stage: stage }
            }
            MirrorTools {
                visible: page.showing
                stage: stage
                flat: scene.lying
                x: flat ? (parent.width - width) / 2 : stage.x + stage.width + 16
                y: flat ? Math.min(parent.height - height, stage.y + (stage.height + stage.body.height) / 2 + 14) : (parent.height - height) / 2
                onLeave: app.openMirror()
            }

            // --- how it is to be, and how it works ----------------------------------------------------------
            Flickable {
                visible: !page.showing && page.wide
                anchors { left: stage.right; leftMargin: 36; right: parent.right; verticalCenter: parent.verticalCenter }
                height: Math.min(parent.height, about.height)
                contentHeight: about.height
                clip: true
                boundsBehavior: Flickable.StopAtBounds
                Column {
                    id: about
                    width: Math.min(400, parent.width)
                    spacing: 22

                    Column {
                        width: parent.width
                        spacing: 8
                        Heading { text: "Picture" }
                        Choice {
                            chosen: settings.mirrorQuality
                            options: [{ id: "light", text: "Light" }, { id: "balanced", text: "Balanced" }, { id: "sharp", text: "Sharp" }]
                            onPicked: id => settings.mirrorQuality = id
                        }
                        Note {
                            width: parent.width
                            text: settings.mirrorQuality === "light" ? "For a weak Wi-Fi" : settings.mirrorQuality === "sharp" ? "Every small letter is clear. Needs a fast Wi-Fi." : "Smooth and clear in most networks"
                        }
                        Toggle {
                            width: parent.width
                            text: "With sound"
                            detail: "The phone itself is silent meanwhile"
                            checked: settings.mirrorSound
                            onToggled: settings.mirrorSound = checked
                        }
                        Toggle {
                            visible: page.phone.can.dark === "yes"
                            width: parent.width
                            text: "Keep the phone dark"
                            detail: "Its own screen is off while it is shown here"
                            checked: settings.mirrorDark
                            onToggled: settings.mirrorDark = checked
                        }
                    }

                    Column {
                        // Android remembers it once the helper has been there
                        visible: page.phone.can["screen-asks"] === "yes" && page.phone.can.helper !== "yes"
                        width: parent.width
                        spacing: 8
                        Heading { text: "The phone asks each time" }
                        Note { width: parent.width; text: "Android wants an answer whenever its screen is shown. That ends once you have started the helper, for which the phone needs a cable for a moment." }
                        TextButton { iconName: "wand"; text: "Set up the helper"; onClicked: app.askForHelper(page.phone) }
                    }

                    Column {
                        visible: page.control === "yes"
                        width: parent.width
                        spacing: 12
                        Heading { text: "Mouse and keyboard" }
                        component Hint: Item {
                            property alias iconName: sign.iconName
                            property alias title: what.text
                            property alias text: how.text
                            width: parent.width
                            height: Math.max(plate.height, words.height)
                            Rectangle {
                                id: plate
                                width: 36
                                height: 36
                                radius: 11
                                color: Theme.plate
                                Icon { id: sign; anchors.centerIn: parent; size: 18; color: Theme.accent }
                            }
                            Column {
                                id: words
                                anchors { left: plate.right; leftMargin: 12; right: parent.right }
                                spacing: 1
                                Text { id: what; width: parent.width; color: Theme.text; font.pixelSize: 14; font.weight: Font.Medium; wrapMode: Text.WordWrap }
                                Note { id: how; width: parent.width }
                            }
                        }
                        Hint { iconName: "finger"; title: "The mouse is your finger"; text: "Hold the button for a long press, move meanwhile to swipe. The right button goes back." }
                        Hint { iconName: "zoom"; title: "The wheel scrolls"; text: "With Ctrl it zooms" }
                        Hint { iconName: "keyboard"; title: "Just type"; text: "Tap into a text field first. Ctrl+C and Ctrl+V copy between phone and PC." }
                    }
                    Column {
                        id: missing
                        visible: page.control === "permission" || page.control === "off"
                        width: parent.width
                        spacing: 10
                        property bool asked: false
                        Heading { text: "Mouse and keyboard" }
                        Note {
                            width: parent.width
                            text: page.control === "off" ? "Using the phone from here is switched off in the settings of Symbolon on the phone. Its screen can still be shown."
                                : missing.asked ? "The question is waiting on the phone" : "To use the phone from here, Symbolon needs what Android calls accessibility. Its screen can be shown without it."
                        }
                        TextButton {
                            visible: page.control === "permission" && !missing.asked
                            text: "Ask on the phone"
                            onClicked: {
                                missing.asked = true
                                page.phone.askFor("control")
                            }
                        }
                    }
                }
            }
        }
    }
}
