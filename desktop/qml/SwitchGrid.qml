import QtQuick

// The switches of the phone
Grid {
    id: tiles
    property var phone
    property int most: 8
    readonly property var controls: phone.controls
    readonly property var state: controls.state
    readonly property var can: controls.can
    readonly property var all: [
        { what: "ringer", text: state.ringer === "silent" ? "Silent" : state.ringer === "vibrate" ? "Vibrate" : "Sound on", icon: state.ringer === "silent" ? "bell-off" : state.ringer === "vibrate" ? "vibrate" : "bell",
          on: state.ringer !== undefined && state.ringer !== "normal", next: state.ringer === "normal" ? "vibrate" : state.ringer === "vibrate" ? "silent" : "normal" },
        { what: "dnd", text: "Quiet", icon: "moon", on: state.dnd === true, next: !state.dnd },
        { what: "torch", text: "Torch", icon: "torch", on: state.torch === true, next: !state.torch },
        { what: "rotate", text: "Rotate", icon: "rotate", on: state.rotate === true, next: !state.rotate },
        { what: "wifi", text: "Wi-Fi", icon: "wifi", on: state.wifi === true, next: !state.wifi },
        { what: "bluetooth", text: "Bluetooth", icon: "bluetooth", on: state.bluetooth === true, next: !state.bluetooth },
        { what: "hotspot", text: "Hotspot", icon: "hotspot", on: state.hotspot === true, next: !state.hotspot },
        { what: "awake", text: "Stay awake", icon: "sun", on: state.awake === true, next: !state.awake }
    ].filter(c => can[c.what] !== undefined).slice(0, most)

    // five fit into one row, so that none stands alone in a second one
    columns: all.length === 5 && width >= 330 ? 5 : Math.min(4, Math.max(1, all.length))
    spacing: 6
    Repeater {
        model: tiles.all.length
        ControlTile {
            id: one
            // a missing permission shows by itself
            Connections {
                target: tiles.controls
                function onRefused(what, reason) {
                    if (what === one.what && (reason === "" || reason === "phone" || reason === "mode"))
                        one.refusal = reason === "phone" ? "It was switched on at the phone, and an app may not end that. With the helper it works."
                            : reason === "mode" ? "A mode or a schedule on the phone keeps it on" : "The phone could not do it"
                }
            }
            required property int index
            readonly property var control: tiles.all[index] ?? ({})
            width: (tiles.width - 6 * (tiles.columns - 1)) / tiles.columns
            what: control.what ?? ""
            text: control.text ?? ""
            iconName: control.icon ?? ""
            on: control.on ?? false
            missing: (tiles.can[what] ?? "yes") !== "yes" ? tiles.can[what] : ""
            waiting: tiles.controls.waiting.indexOf(what) >= 0
            onClicked: {
                if (missing === "helper")
                    app.askForHelper(tiles.phone)
                else if (missing.length > 0)
                    tiles.phone.askFor(missing)
                else if ((what === "wifi" && !control.next) || (what === "hotspot" && control.next))
                    ask.begin(what, control.next)
                else
                    tiles.controls.set(what, control.next)
            }
        }
    }
    Question {
        id: ask
        property string what
        property bool next
        function begin(which, value) {
            what = which
            next = value
            open()
        }
        title: what === "wifi" ? "Switch off the Wi-Fi of the phone?" : "Switch on the hotspot of the phone?"
        text: what === "wifi" ? "The connection to this PC ends with it. Only the phone itself can switch it on again." : "Most phones leave their Wi-Fi for it, and the connection to this PC ends then"
        accept: what === "wifi" ? "Switch off" : "Switch on"
        onAccepted: tiles.controls.set(what, next)
    }
}
