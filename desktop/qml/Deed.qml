import QtQuick
import QtQuick.Controls.Basic

// What a button of the deck does: a command, keys, a text, something that opens, or one of the things the desktop can do.
// Each kind has its own way to be entered. `picked` suggests a name and a sign for it
Column {
    id: deed
    property string kind: "command"
    property string value
    property bool several: false   // as one step among others, a little smaller
    signal changed(string value)
    signal picked(string name, string icon)
    signal confirmed

    readonly property var deeds: [
        { id: "play-pause", text: "Play or pause", icon: "play" }, { id: "previous", text: "Previous", icon: "previous" }, { id: "next", text: "Next", icon: "next" },
        { id: "louder", text: "Louder", icon: "plus" }, { id: "quieter", text: "Quieter", icon: "minus" }, { id: "mute", text: "Sound off", icon: "muted" },
        { id: "microphone", text: "Microphone off", icon: "mic-off" }, { id: "brighter", text: "Brighter", icon: "sun" }, { id: "darker", text: "Darker", icon: "moon" },
        { id: "show-desktop", text: "Show desktop", icon: "monitor" }, { id: "overview", text: "All windows", icon: "grid" }, { id: "desktop-left", text: "Desktop to the left", icon: "left" },
        { id: "desktop-right", text: "Desktop to the right", icon: "forward" }, { id: "screenshot", text: "Screenshot", icon: "crop" }, { id: "lock", text: "Lock", icon: "lock" },
        { id: "screen-off", text: "Screen off", icon: "eye-off" }, { id: "sleep", text: "Sleep", icon: "power" }
    ]
    spacing: 8

    function focusField() {
        if (kind === "command") line.forceActiveFocus()
        else if (kind === "keys") recorder.forceActiveFocus()
        else if (kind === "text") words.forceActiveFocus()
        else if (kind === "open") place.forceActiveFocus()
    }

    // --- a command -------------------------------------------------------------------------------------------
    Field {
        id: line
        visible: deed.kind === "command"
        width: parent.width
        placeholderText: "Command, as in a terminal"
        font.family: "monospace"
        text: visible ? deed.value : ""
        onTextEdited: deed.changed(text)
        onAccepted: deed.confirmed()
    }

    // --- keys -------------------------------------------------------------------------------------------------
    AbstractButton {
        id: recorder
        visible: deed.kind === "keys"
        width: parent.width
        height: deed.several ? 48 : 84
        hoverEnabled: true
        padding: 0
        readonly property var parts: deed.value.indexOf(" ") > 0 ? deed.value.slice(deed.value.indexOf(" ") + 1).split(/\+(?!$)/) : []
        property var holding: []
        Accessible.name: parts.length ? "Keys: " + parts.join(" ") : "Press the keys"
        onClicked: forceActiveFocus()
        readonly property var modifiers: ({ [Qt.Key_Control]: [29, "Ctrl"], [Qt.Key_Shift]: [42, "Shift"], [Qt.Key_Alt]: [56, "Alt"], [Qt.Key_Meta]: [125, "Meta"], [Qt.Key_AltGr]: [100, "AltGr"] })
        readonly property var names: ({ [Qt.Key_Space]: "Space", [Qt.Key_Return]: "Enter", [Qt.Key_Enter]: "Enter", [Qt.Key_Escape]: "Esc", [Qt.Key_Tab]: "Tab", [Qt.Key_Backtab]: "Tab", [Qt.Key_Backspace]: "Backspace",
            [Qt.Key_Delete]: "Del", [Qt.Key_Insert]: "Ins", [Qt.Key_Home]: "Home", [Qt.Key_End]: "End", [Qt.Key_PageUp]: "Page up", [Qt.Key_PageDown]: "Page down", [Qt.Key_Left]: "Left", [Qt.Key_Right]: "Right",
            [Qt.Key_Up]: "Up", [Qt.Key_Down]: "Down", [Qt.Key_Print]: "Print" })
        function nameOf(event) {
            if (names[event.key]) return names[event.key]
            if (event.key >= Qt.Key_F1 && event.key <= Qt.Key_F24) return "F" + (event.key - Qt.Key_F1 + 1)
            if (event.key > 32 && event.key < 0x3000) return String.fromCharCode(event.key).toUpperCase()
            return "Key " + (event.nativeScanCode - 8)
        }
        function save(key, name) {
            const all = holding.concat(key ? [[key, name]] : [])
            deed.changed(all.map(k => k[0]).join("+") + " " + all.map(k => k[1]).join("+"))
        }
        Keys.priority: Keys.BeforeItem
        Keys.onPressed: event => {
            event.accepted = true
            if (event.isAutoRepeat) return
            const modifier = modifiers[event.key]
            if (modifier) {
                if (!holding.some(k => k[0] === modifier[0])) holding = holding.concat([modifier])
            } else if (event.nativeScanCode > 8) {
                // the place of the key on the keyboard, whatever is written on it
                save(event.nativeScanCode - 8, nameOf(event))
            }
        }
        Keys.onReleased: event => {
            event.accepted = true
            const modifier = modifiers[event.key]
            if (!modifier || event.isAutoRepeat) return
            // only Meta, or Ctrl and Shift, can be meant as well
            if (deed.value === "" || recorder.parts.length === 0) save(0, "")
            holding = holding.filter(k => k[0] !== modifier[0])
        }
        onActiveFocusChanged: if (!activeFocus) holding = []
        background: Rectangle {
            radius: 14
            color: recorder.activeFocus ? Theme.accentSoft : recorder.hovered ? Theme.surfaceHover : Theme.surface
            border { width: recorder.activeFocus ? 1.5 : 0; color: Theme.accent }
        }
        contentItem: Item {
            Row {
                visible: recorder.parts.length > 0
                anchors.centerIn: parent
                spacing: 6
                Repeater {
                    model: recorder.parts
                    Rectangle {
                        id: cap
                        required property string modelData
                        width: Math.max(height, capText.width + 22)
                        height: deed.several ? 30 : 42
                        radius: 9
                        color: Theme.raised
                        border { width: 1; color: Theme.edge }
                        Text { id: capText; anchors.centerIn: parent; text: cap.modelData; color: Theme.text; font { pixelSize: deed.several ? 13 : 16; weight: Font.DemiBold } }
                    }
                }
            }
            Text {
                visible: recorder.parts.length === 0
                anchors.centerIn: parent
                text: recorder.activeFocus ? "Press the keys now" : "Click here and press the keys"
                color: recorder.activeFocus ? Theme.accent : Theme.textDim
                font.pixelSize: 14
            }
        }
    }
    Flow {
        visible: deed.kind === "keys" && !deed.several
        width: parent.width
        spacing: 6
        Text { height: 32; verticalAlignment: Text.AlignVCenter; rightPadding: 6; text: "Taken by the desktop itself"; color: Theme.textDim; font.pixelSize: 13 }
        Repeater {
            model: [["125", "Meta"], ["125+38", "Meta+L"], ["125+15", "Meta+Tab"], ["56+15", "Alt+Tab"], ["56+62", "Alt+F4"]]
            TextButton { required property var modelData; implicitHeight: 32; text: modelData[1].split("+").join(" "); onClicked: deed.changed(modelData[0] + " " + modelData[1]) }
        }
    }

    // --- a text ----------------------------------------------------------------------------------------------
    Rectangle {
        visible: deed.kind === "text"
        width: parent.width
        height: Math.max(deed.several ? 48 : 96, words.implicitHeight)
        radius: 11
        color: Theme.surface
        border { width: words.activeFocus ? 1.5 : 1; color: words.activeFocus ? Theme.accent : Theme.border }
        TextArea {
            id: words
            anchors.fill: parent
            leftPadding: 13
            rightPadding: 13
            topPadding: 11
            bottomPadding: 11
            text: visible ? deed.value : ""
            // only what was typed, not what was put in from outside
            onTextChanged: if (activeFocus && text !== deed.value) deed.changed(text)
            placeholderText: "What it types"
            placeholderTextColor: Theme.textFaint
            color: Theme.text
            selectionColor: Theme.accentStrong
            selectedTextColor: "#ffffff"
            font.pixelSize: 14
            wrapMode: TextEdit.Wrap
            textFormat: TextEdit.PlainText
            selectByMouse: true
            ContextMenu.menu: EditMenu {}
            background: null
        }
    }

    // --- something that opens --------------------------------------------------------------------------------
    Row {
        visible: deed.kind === "open"
        width: parent.width
        spacing: 8
        Field {
            id: place
            visible: !program.visible
            width: parent.width - choose.width - 8
            placeholderText: "Address, file or folder"
            text: visible ? deed.value : ""
            onTextEdited: deed.changed(text)
            onAccepted: deed.confirmed()
        }
        Rectangle {
            id: program
            visible: deed.value.startsWith("app:")
            width: parent.width - choose.width - 8
            height: 38
            radius: 11
            color: Theme.surface
            Icon { x: 12; anchors.verticalCenter: parent.verticalCenter; iconName: "grid"; size: 17; color: Theme.textDim }
            Text {
                anchors { left: parent.left; leftMargin: 40; right: clear.left; verticalCenter: parent.verticalCenter }
                text: program.visible ? (programs.all.find(p => "app:" + p.id === deed.value) ?? { name: "Not installed any more" }).name : ""
                textFormat: Text.PlainText
                color: Theme.text
                font.pixelSize: 14
                elide: Text.ElideRight
            }
            IconButton { id: clear; anchors { right: parent.right; rightMargin: 2; verticalCenter: parent.verticalCenter } iconName: "close"; tip: "Something else"; onClicked: deed.changed("") }
        }
        TextButton { id: choose; text: "Programs"; iconName: "grid"; onClicked: programs.open() }
    }
    Popup {
        id: programs
        property var all: deed.kind === "open" ? app.programs() : []
        readonly property var found: all.filter(p => p.name.toLowerCase().includes(search.text.trim().toLowerCase()))
        y: choose.parent.y + 44
        width: deed.width
        height: 300
        padding: 10
        modal: true
        focus: true
        Overlay.modal: Item {}
        onOpened: { search.text = ""; search.forceActiveFocus() }
        background: Rectangle { radius: Theme.radiusCard; color: Theme.raised; border.color: Theme.border }
        function take(entry) {
            deed.changed("app:" + entry.id)
            deed.picked(entry.name, "star")
            close()
        }
        contentItem: Item {
            Field { id: search; width: parent.width; iconName: "search"; placeholderText: "Search"; onAccepted: if (programs.found.length) programs.take(programs.found[0]) }
            Text { visible: programs.found.length === 0; anchors.centerIn: parent; text: "No such program"; color: Theme.textDim; font.pixelSize: 14 }
            ListView {
                anchors { fill: parent; topMargin: 46 }
                clip: true
                model: programs.found
                boundsBehavior: Flickable.StopAtBounds
                ScrollBar.vertical: Bar {}
                delegate: AbstractButton {
                    id: one
                    required property var modelData
                    width: ListView.view.width
                    height: 38
                    hoverEnabled: true
                    Accessible.name: modelData.name
                    onClicked: programs.take(modelData)
                    background: Rectangle { radius: 10; color: one.hovered || one.visualFocus ? Theme.surfaceHover : "transparent" }
                    contentItem: Text { leftPadding: 12; text: one.modelData.name; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 14; verticalAlignment: Text.AlignVCenter; elide: Text.ElideRight }
                }
            }
        }
    }

    // --- one of the things the desktop can do -----------------------------------------------------------------
    Flow {
        visible: deed.kind === "do"
        width: parent.width
        spacing: 6
        Repeater {
            model: deed.kind === "do" ? deed.deeds : []
            AbstractButton {
                id: act
                required property var modelData
                readonly property bool on: deed.value === modelData.id
                implicitHeight: 36
                implicitWidth: inside.implicitWidth + 24
                hoverEnabled: true
                padding: 0
                Accessible.role: Accessible.RadioButton
                Accessible.name: modelData.text
                Accessible.checked: on
                onClicked: { deed.changed(modelData.id); deed.picked(modelData.text, modelData.icon) }
                background: Rectangle {
                    radius: 11
                    color: act.on ? Theme.accentSoft : act.pressed ? Theme.surfacePressed : act.hovered ? Theme.surfaceHover : Theme.surface
                    border { width: act.visualFocus ? 2 : 0; color: Theme.accent }
                }
                contentItem: Item {
                    Row {
                        id: inside
                        anchors.centerIn: parent
                        spacing: 8
                        Icon { anchors.verticalCenter: parent.verticalCenter; iconName: act.modelData.icon; size: 16; color: act.on ? Theme.accent : Theme.textDim }
                        Text { anchors.verticalCenter: parent.verticalCenter; text: act.modelData.text; color: act.on ? Theme.accent : Theme.text; font.pixelSize: 13 }
                    }
                }
            }
        }
    }
}
