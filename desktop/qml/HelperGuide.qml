import QtQuick
import QtQuick.Controls.Basic

// Leads to the helper on the phone, which needs a cable once, and to what keeps it running
Popup {
    id: guide
    readonly property var phone: app.current
    readonly property var helper: phone.helper
    readonly property bool there: helper.state === "yes"
    readonly property bool again: helper.state === "gone"  // the phone is set up already
    readonly property bool wireless: phone.can["helper-wireless"] === "yes"
    // what is being waited for is the step that shines
    readonly property string step: helper.starting ? helper.waits : ""

    parent: Overlay.overlay
    anchors.centerIn: parent
    width: Math.min(500, parent ? parent.width - 40 : 500)
    height: Math.min(implicitHeight, parent ? parent.height - 40 : implicitHeight)
    padding: 24
    modal: true
    focus: true
    Component.onCompleted: {
        open()
        // without a cable, there is nothing to do before
        if (again && wireless)
            helper.start()
    }
    onClosed: if (helper.starting || helper.problem.length > 0) helper.cancel()
    Overlay.modal: Rectangle { color: "#99000000"; radius: Theme.radius }
    background: Rectangle {
        radius: Theme.radius
        color: Theme.raised
        border.color: Theme.border
    }

    component Step: Item {
        id: step
        property int number
        property string text
        property bool now: false
        width: parent ? parent.width : 0
        height: Math.max(28, words.implicitHeight + 8)
        Rectangle {
            id: disc
            anchors { left: parent.left; top: parent.top }
            width: 26
            height: 26
            radius: 13
            color: step.now ? Theme.accentStrong : Theme.plate
            Behavior on color { ColorAnimation { duration: Theme.anim } }
            Text { anchors.centerIn: parent; text: step.number; color: step.now ? "#ffffff" : Theme.text; font.pixelSize: 13; font.weight: Font.DemiBold }
        }
        Text {
            id: words
            anchors { left: disc.right; leftMargin: 12; right: parent.right; top: parent.top; topMargin: 4 }
            text: step.text
            textFormat: Text.PlainText
            color: Theme.text
            font.pixelSize: 14
            lineHeight: 1.2
            wrapMode: Text.WordWrap
        }
    }

    // Something that keeps the helper running, with what it means for the phone
    component Offer: Rectangle {
        id: offer
        property string what
        property string title
        property string text
        property string button
        property string waits
        readonly property bool busy: guide.helper.changes === what
        width: parent ? parent.width : 0
        height: about.height + 26
        radius: 13
        color: Theme.plate
        Column {
            id: about
            anchors { left: parent.left; leftMargin: 14; right: parent.right; rightMargin: 14; top: parent.top; topMargin: 13 }
            spacing: 6
            Text { width: parent.width; text: offer.title; color: Theme.text; font.pixelSize: 14; font.weight: Font.DemiBold; wrapMode: Text.WordWrap }
            Note { width: parent.width; text: offer.text }
            Item {
                width: parent.width
                height: 38
                Row {
                    anchors { left: parent.left; bottom: parent.bottom; bottomMargin: 8 }
                    spacing: 12
                    visible: offer.busy
                    BusyDots { anchors.verticalCenter: parent.verticalCenter; color: Theme.accent }
                    Text { anchors.verticalCenter: parent.verticalCenter; text: offer.waits; color: Theme.textDim; font.pixelSize: 13 }
                }
                TextButton {
                    anchors { right: parent.right; bottom: parent.bottom }
                    visible: !offer.busy
                    enabled: guide.helper.changes.length === 0
                    implicitHeight: 34
                    text: offer.button
                    onClicked: guide.helper.change(offer.what)
                }
            }
        }
    }

    contentItem: Flickable {
        implicitHeight: rows.height
        contentHeight: rows.height
        clip: true
        boundsBehavior: Flickable.StopAtBounds
        ScrollBar.vertical: Bar {}
        Column {
            id: rows
            width: parent.width
            spacing: 14
            Text {
                width: parent.width
                text: guide.there ? "The helper is running" : guide.again ? "Start the helper again" : "A helper for the phone"
                color: Theme.text
                font.pixelSize: 19
                font.weight: Font.DemiBold
                wrapMode: Text.WordWrap
            }
            Note {
                width: parent.width
                text: guide.there ? "Apps of the phone now open in windows here, its screen comes without a question, and what you copy there arrives at once. The cable is no longer needed."
                    : guide.again ? "The phone has ended it. That happens with a restart, when USB debugging is switched off, and on some phones each time they are locked."
                                  : "With it, apps of the phone open in windows on this PC, its screen comes without a question each time, and what you copy there arrives at once. Wi-Fi, Bluetooth and the hotspot can be switched from here, too. Android only allows this to what a PC has started over a cable."
            }
            Offer {
                visible: guide.there && guide.phone.can["helper-ends"] === "yes"
                what: "stay"
                title: "This phone ends it each time it is locked"
                text: "It offers its files on every cable, and Android starts USB anew for that. The helper stays if the phone only charges until you choose file transfer on it."
                button: "Only charge"
                waits: "The phone is changing it"
            }
            Offer {
                visible: guide.there && guide.phone.can["helper-wireless"] === "no"
                what: "wireless"
                title: "Next time without a cable"
                text: "After a restart of the phone, this PC can start the helper over Wi-Fi. The phone asks once whether wireless debugging is all right in your network. Choose there that it always is."
                button: "Allow Wi-Fi"
                waits: "Waiting for the answer on the phone"
            }
            Column {
                visible: !guide.there && guide.step !== "wireless"
                width: parent.width
                spacing: 6
                topPadding: 4
                Step { visible: !guide.again; number: 1; text: "Open the settings of the phone, look for the build number and tap it seven times. On Samsung phones it is under About phone, Software information." }
                Step { visible: !guide.again; number: 2; text: "Go to Developer options, which are new in the settings, and switch on USB debugging" }
                Step { number: guide.again ? 1 : 3; now: guide.step === "cable"; text: guide.again ? "Connect the phone to this PC with a cable. USB debugging has to be on." : "Connect the phone to this PC with a cable" }
                Step { number: guide.again ? 2 : 4; now: guide.step === "allow"; text: guide.again ? "Start the helper" : "Start the helper here and allow this PC on the phone" }
            }
            Rectangle {
                visible: guide.helper.problem.length > 0
                width: parent.width
                height: trouble.implicitHeight + 22
                radius: 13
                color: Theme.plate
                Icon { id: sign; anchors { left: parent.left; leftMargin: 13; verticalCenter: parent.verticalCenter } iconName: "warning"; size: 18; color: Theme.warning }
                Note { id: trouble; anchors { left: sign.right; leftMargin: 12; right: parent.right; rightMargin: 13; verticalCenter: parent.verticalCenter } text: guide.helper.problem; textFormat: Text.PlainText; color: Theme.text }
            }
            Note {
                visible: !guide.there && guide.step !== "wireless"
                width: parent.width
                text: "It goes on without the cable. A PC that is allowed over USB can do nearly everything on the phone, so only allow your own."
            }
            Item {
                width: parent.width
                height: 44
                Row {
                    anchors { left: parent.left; verticalCenter: parent.verticalCenter }
                    spacing: 12
                    visible: guide.helper.starting
                    BusyDots { anchors.verticalCenter: parent.verticalCenter; color: Theme.accent }
                    Text {
                        anchors.verticalCenter: parent.verticalCenter
                        text: guide.step === "allow" ? "Waiting for the answer on the phone" : guide.step === "phone" ? "It is starting" : guide.step === "wireless" ? "Starting it over Wi-Fi" : "Looking for the phone"
                        color: Theme.textDim
                        font.pixelSize: 13
                    }
                }
                Row {
                    anchors { right: parent.right; bottom: parent.bottom }
                    spacing: 8
                    TextButton { visible: !guide.there; text: "Cancel"; onClicked: guide.close() }
                    TextButton {
                        text: guide.there ? "Done" : "Start the helper"
                        emphasized: true
                        enabled: !guide.helper.starting
                        onClicked: guide.there ? guide.close() : guide.helper.start()
                    }
                }
            }
        }
    }
}
