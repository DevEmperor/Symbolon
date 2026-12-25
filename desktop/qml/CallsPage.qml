import QtQuick
import QtQuick.Controls.Basic
import Symbolon

// Calls: who was on the phone lately, and the keys to call somebody. The phone does the calling
Item {
    id: page
    readonly property var phone: app.current
    readonly property var calls: phone.calls
    readonly property bool wide: width > 700
    property bool keys: false       // in a narrow window, the keys only come when they are wanted
    property string only: ""
    property string person: ""      // whose number has been picked
    property int picked: -1         // the SIM card somebody has chosen
    readonly property int sim: (phone.sims.sims ?? []).some(card => card.id === picked) ? picked : phone.sims.call ?? -1
    readonly property string wanted: number.text.trim()
    readonly property bool searching: wanted.length > 0 && person.length === 0
    readonly property bool dialable: /^[+\d*#][\d\s\/()*#.-]*$/.test(wanted)

    property var watched: null
    function watch(which) {
        if (watched)
            watched.watch(false)
        watched = which
        if (watched)
            watched.watch(true)
    }
    onCallsChanged: if (watched) watch(calls)
    Component.onCompleted: watch(calls)
    Component.onDestruction: if (watched) watched.watch(false)

    function pick(entry) {
        number.text = entry.number
        person = entry.name !== entry.number ? entry.name : ""
        keys = true
        number.forceActiveFocus()
    }
    function write(entry) {
        phone.messages.write(entry.number, entry.name)
        app.page = "messages"
    }

    readonly property var found: {
        const list = calls.log.filter(c => only === "" || c.kind === "missed")
        if (!searching)
            return list
        const word = wanted.toLowerCase(), digits = wanted.replace(/\D/g, "")
        const fits = p => p.name.toLowerCase().indexOf(word) >= 0 || digits.length > 1 && p.number.replace(/\D/g, "").indexOf(digits) >= 0
        const seen = {}
        const short_ = n => n.replace(/\D/g, "").slice(-8)
        const people = phone.messages.contacts.filter(fits).concat(list.filter(fits)).filter(p => {
            const key = short_(p.number)
            if (!key || seen[key])
                return false
            return seen[key] = true
        })
        return people.map(p => ({ name: p.name, number: p.number, kind: "", note: p.name === p.number ? "" : p.kind && p.day === undefined ? p.number + ", " + p.kind : p.number }))
    }

    PopupMenu {
        id: menu
        property var call: ({})
        PopupItem { text: "Call"; iconName: "call"; onTriggered: page.calls.dial(menu.call.number, menu.call.name, page.sim) }
        PopupItem { visible: page.phone.can.sms === "yes"; text: "Write a message"; iconName: "message"; onTriggered: page.write(menu.call) }
        PopupItem { text: "Copy the number"; iconName: "copy"; onTriggered: app.copyText(menu.call.number) }
    }
    Missing {
        id: missing
        y: page.height * 0.36
        need: "calls"
        permission: "to see calls and to make them"
    }
    PageTitle {
        id: head
        width: parent.width
        title: "Calls"
        IconButton {
            visible: !page.wide && !missing.blocked
            iconName: "dialpad"
            label: page.keys ? "Calls" : "Dial"
            tip: page.keys ? "Hide the keys" : "Show the keys"
            onClicked: page.keys = !page.keys
        }
    }

    // --- the calls ------------------------------------------------------------------------------------------
    Item {
        visible: !missing.blocked && (page.wide || !page.keys)
        anchors { left: parent.left; right: page.wide ? pad.left : parent.right; top: head.bottom; bottom: parent.bottom }

        CallCard {
            id: now
            visible: page.calls.state.length > 0
            anchors { left: parent.left; right: parent.right; top: parent.top; leftMargin: 26; rightMargin: 20 }
            call: page.calls
        }
        Choice {
            id: filter
            visible: !page.searching && page.calls.log.length > 0
            anchors { left: parent.left; leftMargin: 26; top: now.visible ? now.bottom : parent.top; topMargin: now.visible ? 14 : 2 }
            options: [{ id: "", text: "All" }, { id: "missed", text: "Missed" }]
            chosen: page.only
            onPicked: id => page.only = id
        }
        BusyDots { visible: !page.calls.loaded && !page.searching; anchors.centerIn: parent }
        ListView {
            id: list
            anchors { left: parent.left; right: parent.right; top: filter.visible ? filter.bottom : now.visible ? now.bottom : parent.top; bottom: parent.bottom; leftMargin: 18; rightMargin: 8; topMargin: 6 }
            clip: true
            boundsBehavior: Flickable.StopAtBounds
            bottomMargin: 16
            ScrollBar.vertical: Bar {}
            model: SyncedList { list: page.found.map(c => Object.assign({ key: c.id === undefined ? "p" + c.number + c.name : "c" + c.id }, c)) }
            onContentYChanged: if (!page.searching && page.calls.more && contentHeight - contentY - height < 400) page.calls.loadOlder()
            delegate: Column {
                id: entry
                required property var modelData
                required property int index
                readonly property var call: modelData
                readonly property var before: index > 0 ? page.found[index - 1] : null
                readonly property bool missed: call.kind === "missed"
                width: list.width - 10

                Text {
                    visible: entry.call.day !== undefined && (!entry.before || entry.before.day !== entry.call.day)
                    leftPadding: 10
                    topPadding: entry.index === 0 ? 8 : 18
                    bottomPadding: 6
                    text: entry.call.day ?? ""
                    color: Theme.textDim
                    font.pixelSize: 13
                    font.weight: Font.DemiBold
                }
                AbstractButton {
                    id: row
                    width: parent.width
                    implicitHeight: 58
                    hoverEnabled: true
                    enabled: entry.call.number.length > 0
                    Accessible.name: entry.call.name
                    onClicked: page.pick(entry.call)
                    TapHandler { acceptedButtons: Qt.RightButton; onTapped: { menu.call = entry.call; menu.popup() } }
                    Component.onCompleted: page.calls.wantFace(entry.call.number)
                    background: Rectangle {
                        radius: Theme.radiusSmall + 3
                        color: row.pressed ? Theme.surfacePressed : (row.hovered || row.visualFocus) ? Theme.surface : "transparent"
                    }
                    contentItem: Item {
                        Face {
                            id: face
                            anchors { left: parent.left; leftMargin: 4; verticalCenter: parent.verticalCenter }
                            name: entry.call.number.length > 0 ? entry.call.name : ""  // "Unknown number" is nobody's name
                            source: page.calls.faces[entry.call.number] ?? ""
                        }
                        Text {
                            id: name
                            anchors { left: face.right; leftMargin: 14; right: tools.visible ? tools.left : time.left; rightMargin: 10; top: parent.top; topMargin: 9 }
                            text: entry.call.name + (entry.call.count > 1 ? " (" + entry.call.count + ")" : "")
                            textFormat: Text.PlainText
                            color: entry.missed ? Theme.accent : Theme.text
                            font.pixelSize: 15
                            font.weight: entry.missed ? Font.DemiBold : Font.Medium
                            elide: Text.ElideRight
                        }
                        Icon {
                            id: way
                            visible: entry.call.kind.length > 0
                            anchors { left: name.left; verticalCenter: how.verticalCenter }
                            iconName: ({ "in": "call-in", out: "call-out", missed: "call-missed", declined: "call-missed", blocked: "call-missed" })[entry.call.kind] ?? "call"
                            size: 14
                            color: entry.missed ? Theme.accent : Theme.textDim
                        }
                        Text {
                            id: how
                            anchors { left: way.visible ? way.right : name.left; leftMargin: way.visible ? 7 : 0; right: name.right; top: name.bottom; topMargin: 3 }
                            text: entry.call.note ?? ({ "in": "Incoming", out: "Outgoing", missed: "Missed", declined: "Declined", blocked: "Blocked" })[entry.call.kind] + (entry.call.length ? ", " + entry.call.length : "")
                            textFormat: Text.PlainText
                            color: Theme.textDim
                            font.pixelSize: 13
                            elide: Text.ElideRight
                        }
                        Text {
                            id: time
                            visible: !tools.visible
                            anchors { right: parent.right; rightMargin: 8; verticalCenter: parent.verticalCenter }
                            text: entry.call.clock ?? ""
                            color: Theme.textFaint
                            font.pixelSize: 13
                            font.features: { "tnum": 1 }
                        }
                        Row {
                            id: tools
                            visible: row.hovered && entry.call.number.length > 0
                            anchors { right: parent.right; rightMargin: 4; verticalCenter: parent.verticalCenter }
                            IconButton { visible: page.phone.can.sms === "yes"; iconName: "message"; tip: "Write a message"; onClicked: page.write(entry.call) }
                            IconButton { iconName: "call"; tint: Theme.accent; tip: "Call " + entry.call.name; onClicked: page.calls.dial(entry.call.number, entry.call.name, page.sim) }
                        }
                    }
                }
            }
        }
        Empty {
            visible: list.count === 0 && (page.searching || page.calls.loaded)
            y: parent.height * 0.3
            iconName: page.searching ? "" : "call"
            title: page.searching ? "Nobody found" : page.only === "missed" ? "No missed calls" : "No calls yet"
            text: page.searching && page.dialable ? "You can call the number all the same" : ""
        }
    }

    // --- the keys -------------------------------------------------------------------------------------------
    Rectangle {
        id: pad
        visible: !missing.blocked && (page.wide || page.keys)
        width: page.wide ? 292 : Math.min(320, page.width - 40)
        height: inside.height + 40
        x: page.wide ? page.width - width - 20 : (page.width - width) / 2
        anchors { top: head.bottom; topMargin: 4 }
        radius: Theme.radius
        color: Theme.phone

        Column {
            id: inside
            x: 18
            y: 18
            width: parent.width - 36
            spacing: 10

            TextField {
                id: number
                width: parent.width
                height: 46
                horizontalAlignment: TextInput.AlignHCenter
                placeholderText: "Name or number"
                placeholderTextColor: Theme.textDim
                color: Theme.text
                selectionColor: Theme.accentStrong
                selectedTextColor: "#ffffff"
                font.pixelSize: text.length === 0 ? 17 : text.length > 14 ? 19 : 24
                font.weight: Font.Medium
                background: null
                ContextMenu.menu: EditMenu {}
                onTextEdited: page.person = ""
                onTextChanged: contactTimer.restart()
                onAccepted: if (page.dialable) page.calls.dial(text, page.person, page.sim); else if (page.found.length > 0) page.pick(page.found[0])
                // Escape empties the line first, before it closes the window
                Keys.onShortcutOverride: event => event.accepted = event.key === Qt.Key_Escape && text.length > 0
                Keys.onEscapePressed: { clear(); page.person = "" }
            }
            Timer {
                id: contactTimer
                interval: 200
                onTriggered: page.phone.messages.searchContacts(page.wanted)
            }
            Text {
                width: parent.width
                height: 18
                text: page.calls.news || page.person
                textFormat: Text.PlainText
                color: Theme.textDim
                font.pixelSize: 13
                horizontalAlignment: Text.AlignHCenter
                elide: Text.ElideRight
            }
            SimChoice { anchors.horizontalCenter: parent.horizontalCenter; phone: page.phone; chosen: page.sim; onPicked: id => page.picked = id }
            Grid {
                columns: 3
                spacing: 6
                Repeater {
                    model: [["1", ""], ["2", "ABC"], ["3", "DEF"], ["4", "GHI"], ["5", "JKL"], ["6", "MNO"], ["7", "PQRS"], ["8", "TUV"], ["9", "WXYZ"], ["*", ""], ["0", "+"], ["#", ""]]
                    AbstractButton {
                        id: key
                        required property var modelData
                        width: (inside.width - 12) / 3
                        height: 52
                        hoverEnabled: true
                        focusPolicy: Qt.NoFocus
                        Accessible.name: modelData[0]
                        function put(what) { page.person = ""; number.insert(number.cursorPosition, what); number.forceActiveFocus() }
                        onClicked: put(modelData[0])
                        onPressAndHold: if (modelData[0] === "0") put("+")
                        background: Rectangle { radius: 14; color: key.pressed ? Qt.darker(Theme.phoneTile, 1.08) : key.hovered ? Qt.tint(Theme.phoneTile, Theme.surface) : Theme.phoneTile }
                        contentItem: Item {
                            Text {
                                anchors { horizontalCenter: parent.horizontalCenter; verticalCenter: parent.verticalCenter; verticalCenterOffset: key.modelData[1] ? -6 : 0 }
                                text: key.modelData[0]
                                color: Theme.text
                                font.pixelSize: 21
                                font.weight: Font.Medium
                            }
                            Text {
                                visible: key.modelData[1].length > 0
                                anchors { horizontalCenter: parent.horizontalCenter; verticalCenter: parent.verticalCenter; verticalCenterOffset: 12 }
                                text: key.modelData[1]
                                color: Theme.textDim
                                font.pixelSize: 12
                                font.letterSpacing: 0.8
                            }
                        }
                    }
                }
            }
            Item {
                width: parent.width
                height: 48
                IconButton {
                    anchors { left: parent.left; leftMargin: 18; verticalCenter: parent.verticalCenter }
                    enabled: page.dialable && page.phone.can.sms === "yes"
                    opacity: enabled ? 1 : 0.35
                    iconName: "message"
                    tip: "Write a message"
                    onClicked: page.write({ number: page.wanted, name: page.person })
                }
                AbstractButton {
                    id: go
                    anchors.centerIn: parent
                    width: (inside.width - 12) / 3
                    height: 48
                    enabled: page.dialable
                    opacity: enabled ? 1 : 0.4
                    hoverEnabled: true
                    Accessible.name: "Call"
                    Tip { text: "Call"; wanted: go.hovered }
                    onClicked: page.calls.dial(page.wanted, page.person, page.sim)
                    background: Rectangle { radius: 16; color: go.hovered ? Theme.accentOver : Theme.accentStrong; border { width: go.visualFocus ? 2 : 0; color: Theme.text } }
                    contentItem: Item { Icon { anchors.centerIn: parent; iconName: "call"; size: 21; color: "#ffffff" } }
                }
                IconButton {
                    anchors { right: parent.right; rightMargin: 18; verticalCenter: parent.verticalCenter }
                    enabled: number.text.length > 0
                    opacity: enabled ? 1 : 0.35
                    iconName: "backspace"
                    tip: "Delete"
                    onClicked: { page.person = ""; number.remove(Math.max(0, number.cursorPosition - 1), number.cursorPosition); number.forceActiveFocus() }
                }
            }
        }
    }
}
