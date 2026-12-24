import QtQuick
import QtQuick.Controls.Basic
import Symbolon

// Text messages: conversations on the left, the one that is open on the right
Item {
    id: page
    readonly property var phone: app.current
    readonly property var messages: phone.messages
    readonly property string wanted: search.text.trim()
    readonly property bool isNumber: /^[+\d][\d\s\/()-]{2,}$/.test(wanted)

    // the phone that is asked to tell about new messages; it can be another one from one moment to the next
    property var watched: null
    function watch(which) {
        if (watched)
            watched.watch(false)
        watched = which
        if (watched)
            watched.watch(true)
        input.text = which ? which.draft : ""
    }
    onMessagesChanged: if (watched) watch(messages)
    Component.onCompleted: watch(messages)
    Component.onDestruction: if (watched) watched.watch(false)

    function choose(thread, person) {
        if (thread)
            messages.open(thread.id)
        else
            messages.write(person.number, person.name.startsWith("Write to ") ? "" : person.name)
        search.clear()
        input.forceActiveFocus()
    }

    // conversations first, then people without one
    readonly property var found: {
        const word = wanted.toLowerCase()
        let lines = messages.threads.filter(t => !word || t.name.toLowerCase().includes(word) || t.to.some(n => n.includes(word))).map(t => ({ key: "t" + t.id, thread: t }))
        if (!word)
            return lines
        // somebody with a conversation is not shown a second time; numbers are compared without the country code
        const short_ = number => number.replace(/\D/g, "").slice(-8)
        const known = lines.filter(l => l.thread.to.length === 1).map(l => short_(l.thread.to[0]))
        const people = messages.contacts.filter(p => known.indexOf(short_(p.number)) < 0)
        if (isNumber)
            lines.push({ key: "new", person: { name: "Write to " + wanted, number: wanted, kind: "" } })
        return lines.concat(people.map(p => ({ key: "p" + p.number + p.name, person: p })))
    }

    Missing {
        id: missing
        y: page.height * 0.36
        need: "sms"
        permission: "to read and send text messages"
    }
    PageTitle {
        visible: missing.blocked
        width: parent.width
        title: "Messages"
    }

    // --- conversations --------------------------------------------------------------------------------------
    Item {
        id: left
        visible: !missing.blocked
        width: Math.max(220, Math.min(280, page.width * 0.36))
        anchors { top: parent.top; bottom: parent.bottom }

        Field {
            id: search
            anchors { left: parent.left; right: parent.right; top: parent.top; margins: 12 }
            iconName: "search"
            placeholderText: "Name or number"
            onTextChanged: contactTimer.restart()
            // Escape empties the search first, before it closes the window
            Keys.onShortcutOverride: event => event.accepted = event.key === Qt.Key_Escape && text.length > 0
            Keys.onEscapePressed: clear()
        }
        Timer {
            id: contactTimer
            interval: 200
            onTriggered: page.messages.searchContacts(page.wanted)
        }
        ListView {
            id: threads
            anchors { fill: parent; topMargin: 58; leftMargin: 8; rightMargin: 4 }
            clip: true
            boundsBehavior: Flickable.StopAtBounds
            model: SyncedList { list: page.found }
            bottomMargin: 10
            ScrollBar.vertical: Bar {}
            delegate: AbstractButton {
                id: row
                required property var modelData
                readonly property var thread: modelData.thread ?? null
                readonly property var person: modelData.person ?? null
                readonly property bool open: thread !== null && page.messages.thread === thread.id
                readonly property bool unread: thread !== null && thread.unread > 0
                width: threads.width - 8
                implicitHeight: 56
                hoverEnabled: true
                Accessible.name: name.text
                onClicked: page.choose(thread, person)
                background: Rectangle {
                    radius: Theme.radiusSmall
                    color: row.open ? Theme.accentSoft : row.pressed ? Theme.surfacePressed : (row.hovered || row.visualFocus) ? Theme.surface : "transparent"
                }
                contentItem: Item {
                    Text {
                        id: name
                        anchors { left: parent.left; leftMargin: 6; right: time.left; rightMargin: 8; top: parent.top; topMargin: 8 }
                        text: row.thread ? row.thread.name : row.person.name
                        textFormat: Text.PlainText
                        color: Theme.text
                        font.pixelSize: 14
                        font.weight: row.unread ? Font.DemiBold : Font.Normal
                        elide: Text.ElideRight
                    }
                    Text {
                        id: time
                        anchors { right: parent.right; rightMargin: 6; baseline: name.baseline }
                        text: row.thread ? row.thread.time : ""
                        color: Theme.textFaint
                        font.pixelSize: 11
                    }
                    Text {
                        anchors { left: name.left; right: dot.left; rightMargin: 6; top: name.bottom; topMargin: 2 }
                        text: row.thread ? row.thread.text : row.person.kind ? row.person.number + ", " + row.person.kind : row.person.name.endsWith(row.person.number) ? "New conversation" : row.person.number
                        textFormat: Text.PlainText
                        color: row.unread ? Theme.textDim : Theme.textFaint
                        font.pixelSize: 12
                        elide: Text.ElideRight
                    }
                    Rectangle {
                        id: dot
                        visible: row.unread
                        anchors { right: parent.right; rightMargin: 8; bottom: parent.bottom; bottomMargin: 14 }
                        width: 8
                        height: 8
                        radius: 4
                        color: Theme.accent
                    }
                }
            }
        }
        Note {
            visible: threads.count === 0 && page.messages.loaded
            anchors { left: parent.left; right: parent.right; top: parent.top; margins: 20; topMargin: 76 }
            text: page.wanted ? "Nobody found" : "No messages on the phone yet"
            horizontalAlignment: Text.AlignHCenter
        }
        Rectangle {
            anchors { right: parent.right; top: parent.top; bottom: parent.bottom }
            width: 1
            color: Theme.border
        }
    }

    // --- the open one ---------------------------------------------------------------------------------------
    Empty {
        parent: right
        visible: right.visible && page.messages.thread === 0
        y: right.height * 0.36
        title: "Choose a conversation"
        text: "To write to somebody new, enter a name or a number on the left"
    }
    Item {
        id: right
        visible: !missing.blocked
        anchors { left: left.right; right: parent.right; top: parent.top; bottom: parent.bottom }

        PageTitle {
            id: head
            width: parent.width
            title: page.messages.name
        }

        // the lines stay the same objects while older ones come in, so nothing jumps
        ListModel { id: lines }
        function sync() {
            const n = page.messages.messages.length
            if (lines.count > n)
                lines.remove(n, lines.count - n)
            while (lines.count < n)
                lines.append({})
        }
        Connections {
            target: page.messages
            function onMessagesChanged() { right.sync() }
            function onDraftChanged() {
                if (input.text === page.messages.draft)
                    return
                input.text = page.messages.draft
                input.cursorPosition = input.length
            }
        }
        Component.onCompleted: sync()

        ListView {
            id: talk
            visible: page.messages.thread !== 0
            anchors { left: parent.left; right: parent.right; top: head.bottom; bottom: writer.top; leftMargin: 20; rightMargin: 6 }
            clip: true
            verticalLayoutDirection: ListView.BottomToTop
            boundsBehavior: Flickable.StopAtBounds
            model: lines
            topMargin: 10
            bottomMargin: 6
            ScrollBar.vertical: Bar {}
            // whoever reads the newest one still sees it when the field below grows
            property bool atNewest: true
            onMovementEnded: atNewest = atYEnd
            onHeightChanged: if (atNewest) positionViewAtBeginning()
            onContentHeightChanged: if (atNewest && !moving) positionViewAtBeginning()
            onContentYChanged: if (page.messages.more && contentY - originY < 300) page.messages.loadOlder()
            delegate: Column {
                id: message
                required property int index
                readonly property var entry: page.messages.messages[index] ?? null
                readonly property var before: page.messages.messages[index + 1] ?? null
                readonly property bool mine: entry !== null && entry.mine
                width: talk.width - 16
                topPadding: 4

                Text {
                    visible: message.entry !== null && (!message.before || message.before.day !== message.entry.day)
                    width: parent.width
                    text: message.entry ? message.entry.day : ""
                    color: Theme.textFaint
                    font.pixelSize: 12
                    horizontalAlignment: Text.AlignHCenter
                    topPadding: 12
                    bottomPadding: 8
                }
                Repeater {
                    model: message.entry ? message.entry.pictures : []
                    Rectangle {
                        id: frame
                        required property var modelData
                        readonly property string source: page.messages.pictures[String(modelData)] ?? ""
                        Component.onCompleted: page.messages.wantPicture(modelData)
                        anchors.right: message.mine ? parent.right : undefined
                        width: picture.status === Image.Ready ? picture.width : 180
                        height: picture.status === Image.Ready ? picture.height + 3 : 120
                        radius: 14
                        color: picture.status === Image.Ready ? "transparent" : Theme.surface
                        Image {
                            id: picture
                            readonly property real shrink: Math.min(1, 280 / Math.max(1, implicitWidth), 280 / Math.max(1, implicitHeight))
                            width: implicitWidth * shrink
                            height: implicitHeight * shrink
                            source: frame.source
                            mipmap: true
                        }
                    }
                }
                Rectangle {
                    visible: bubbleText.text.length > 0
                    anchors.right: message.mine ? parent.right : undefined
                    width: Math.min(parent.width * 0.78, bubbleText.implicitWidth + 26)
                    height: bubbleText.height + 16
                    radius: 14
                    color: message.mine ? Theme.accentStrong : Theme.surface
                    TextEdit {
                        id: bubbleText
                        x: 13
                        y: 8
                        width: parent.width - 26
                        text: message.entry ? message.entry.text + (message.entry.others.length ? (message.entry.text ? "\n" : "") + message.entry.others.join(", ") : "") : ""
                        textFormat: TextEdit.PlainText
                        color: message.mine ? "#ffffff" : Theme.text
                        selectionColor: message.mine ? Theme.bg : Theme.accentStrong
                        selectedTextColor: "#ffffff"
                        font.pixelSize: 14
                        wrapMode: TextEdit.Wrap
                        readOnly: true
                        selectByMouse: true
                    }
                }
                Text {
                    // one time for messages that belong together
                    readonly property var next: page.messages.messages[message.index - 1] ?? null
                    visible: message.entry !== null && (message.entry.failed || !next || next.mine !== message.entry.mine || next.time - message.entry.time > 300000)
                    anchors.right: message.mine ? parent.right : undefined
                    text: !message.entry ? "" : message.entry.failed ? "Not sent" : (message.entry.from ? message.entry.from + ", " : "") + message.entry.clock
                    color: message.entry && message.entry.failed ? Theme.accent : Theme.textFaint
                    font.pixelSize: 11
                    topPadding: 3
                    leftPadding: 4
                    rightPadding: 4
                    bottomPadding: 6
                }
            }
        }

        Column {
            id: writer
            visible: page.messages.thread !== 0
            anchors { left: parent.left; right: parent.right; bottom: parent.bottom; margins: 14; leftMargin: 20 }
            spacing: 6
            Text {
                visible: text.length > 0
                width: parent.width
                text: page.messages.error
                color: Theme.accent
                font.pixelSize: 12
                wrapMode: Text.WordWrap
            }
            SimChoice { phone: app.current; chosen: page.messages.sim; onPicked: id => page.messages.sim = id }
            Row {
                width: parent.width
                spacing: 6
                ScrollView {
                    id: scroll
                    width: parent.width - 48
                    height: Math.min(130, Math.max(42, input.implicitHeight))
                    TextArea {
                        id: input
                        color: Theme.text
                        onTextChanged: page.messages.draft = text
                        placeholderText: "Text message"
                        placeholderTextColor: Theme.textFaint
                        selectionColor: Theme.accentStrong
                        selectedTextColor: "#ffffff"
                        font.pixelSize: 14
                        wrapMode: TextArea.Wrap
                        leftPadding: 13
                        rightPadding: 13
                        topPadding: 11
                        bottomPadding: 11
                        Keys.onPressed: event => {
                            // Enter sends, Shift+Enter begins a new line
                            if ((event.key === Qt.Key_Return || event.key === Qt.Key_Enter) && !(event.modifiers & Qt.ShiftModifier)) {
                                event.accepted = true
                                page.messages.sendText(text)
                            }
                        }
                        background: null
                    }
                    background: Rectangle {
                        radius: 13
                        color: Theme.surface
                        border { width: input.activeFocus ? 1.5 : 1; color: input.activeFocus ? Theme.accent : Theme.border }
                    }
                }
                IconButton {
                    anchors.bottom: parent.bottom
                    implicitWidth: 42
                    implicitHeight: 42
                    iconName: "plane"
                    iconSize: 20
                    tip: "Send"
                    enabled: input.text.trim().length > 0 && !page.messages.sending
                    opacity: enabled ? 1 : 0.4
                    onClicked: page.messages.sendText(input.text)
                }
            }
        }
    }
}
