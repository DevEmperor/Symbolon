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

    // whoever is chosen next joins the open conversation
    property bool adding: false
    // the picture that is shown large, as the number of its part
    property var shown: null
    Connections {
        target: page.messages
        function onThreadChanged() { page.adding = false; page.shown = null }
    }

    function choose(thread, person) {
        if (adding)
            messages.addPerson(thread ? thread.to[0] : person.number, thread ? thread.name : person.name.startsWith("Write to ") ? "" : person.name)
        else if (thread)
            messages.open(thread.id)
        else
            messages.write(person.number, person.name.startsWith("Write to ") ? "" : person.name)
        search.clear()
        input.forceActiveFocus()
    }

    // conversations first, then people without one
    readonly property var found: {
        const word = wanted.toLowerCase()
        let lines = messages.threads.filter(t => !adding || t.to.length === 1 && messages.to.indexOf(t.to[0]) < 0).filter(t => !word ||t.name.toLowerCase().includes(word) || t.to.some(n => n.includes(word))).map(t => ({ key: "t" + t.id, thread: t }))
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

    EditMenu { id: textMenu }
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
            placeholderText: page.adding ? "Who else?" : "Name or number"
            onTextChanged: contactTimer.restart()
            // Escape empties the search first, before it closes the window
            Keys.onShortcutOverride: event => event.accepted = event.key === Qt.Key_Escape && (text.length > 0 || page.adding)
            Keys.onEscapePressed: {
                page.adding = false
                clear()
            }
        }
        Timer {
            id: contactTimer
            interval: 200
            onTriggered: page.messages.searchContacts(page.wanted)
        }
        ListView {
            id: threads
            anchors { fill: parent; topMargin: 58; leftMargin: 12; rightMargin: 1 }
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
                width: threads.width - 11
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
                        anchors { left: parent.left; leftMargin: 13; right: time.left; rightMargin: 8; top: parent.top; topMargin: 8 }
                        text: row.thread ? row.thread.name : row.person.name
                        textFormat: Text.PlainText
                        color: Theme.text
                        font.pixelSize: 14
                        font.weight: row.unread ? Font.DemiBold : Font.Normal
                        elide: Text.ElideRight
                    }
                    Text {
                        id: time
                        anchors { right: parent.right; rightMargin: 13; baseline: name.baseline }
                        text: row.thread ? row.thread.time : ""
                        color: Theme.textFaint
                        font.pixelSize: 11
                    }
                    Text {
                        anchors { left: name.left; right: parent.right; rightMargin: row.unread ? 28 : 13; top: name.bottom; topMargin: 2 }
                        // a message may have several lines, and here is room for one
                        text: row.thread ? row.thread.text.replace(/\s+/g, " ") : row.person.kind ? row.person.number + ", " + row.person.kind : row.person.name.endsWith(row.person.number) ? "New conversation" : row.person.number
                        textFormat: Text.PlainText
                        color: row.unread ? Theme.textDim : Theme.textFaint
                        font.pixelSize: 12
                        elide: Text.ElideRight
                    }
                    Rectangle {
                        id: dot
                        visible: row.unread
                        anchors { right: parent.right; rightMargin: 14; bottom: parent.bottom; bottomMargin: 14 }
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
            IconButton {
                visible: page.messages.thread !== 0
                iconName: "person-add"
                label: head.width > 480 ? "Add somebody" : ""
                tip: "Write to somebody else as well"
                tint: page.adding ? Theme.accent : "transparent"
                onClicked: {
                    page.adding = !page.adding
                    if (page.adding)
                        search.forceActiveFocus()
                }
            }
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
            onMovementStarted: atNewest = false
            onMovementEnded: atNewest = atYEnd
            onHeightChanged: if (atNewest) positionViewAtBeginning()
            onContentHeightChanged: if (atNewest) positionViewAtBeginning()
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
                            HoverHandler { cursorShape: Qt.PointingHandCursor }
                            TapHandler { onTapped: page.shown = frame.modelData }
                        }
                        // round corners, see Picture.qml
                        Rectangle {
                            visible: picture.status === Image.Ready
                            anchors { fill: picture; margins: -8 }
                            radius: 22
                            color: "transparent"
                            border { width: 8; color: Theme.bg }
                        }
                    }
                }
                Repeater {
                    model: message.entry ? message.entry.others : []
                    AbstractButton {
                        id: other
                        required property var modelData
                        readonly property string sort: modelData.kind.split("/")[0]
                        readonly property string label: modelData.name || (sort === "video" ? "Video" : sort === "audio" ? "Sound" : modelData.kind.toLowerCase().includes("vcard") ? "Contact" : "File")
                        anchors.right: message.mine ? parent.right : undefined
                        implicitWidth: Math.min(280, 58 + label_.implicitWidth)
                        implicitHeight: 46
                        hoverEnabled: true
                        Accessible.name: "Save " + label
                        Tip { text: "Save on this PC"; wanted: other.hovered }
                        onClicked: page.messages.save(modelData.part)
                        background: Rectangle { radius: 14; color: other.pressed ? Theme.surfacePressed : other.hovered ? Theme.surfaceHover : Theme.surface; border { width: other.visualFocus ? 2 : 0; color: Theme.accent } }
                        contentItem: Item {
                            Icon { id: sign; anchors { left: parent.left; leftMargin: 8; verticalCenter: parent.verticalCenter } iconName: other.sort === "video" ? "video" : other.sort === "audio" ? "music" : other.label === "Contact" ? "person" : "file"; size: 20; color: Theme.accent }
                            Text { id: label_; anchors { left: sign.right; leftMargin: 10; right: parent.right; rightMargin: 6; verticalCenter: parent.verticalCenter } text: other.label; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 13; elide: Text.ElideMiddle }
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
                        text: message.entry ? message.entry.text : ""
                        textFormat: TextEdit.PlainText
                        color: message.mine ? "#ffffff" : Theme.text
                        selectionColor: message.mine ? Theme.bg : Theme.accentStrong
                        selectedTextColor: "#ffffff"
                        font.pixelSize: 14
                        wrapMode: TextEdit.Wrap
                        readOnly: true
                        selectByMouse: true
                        ContextMenu.menu: textMenu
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
            Choice {
                visible: page.messages.to.length > 1 && page.messages.attached.length === 0
                height: visible ? implicitHeight : 0
                options: [{ id: false, text: "One SMS to each" }, { id: true, text: "One MMS to all" }]
                chosen: page.messages.together
                onPicked: id => page.messages.together = id
            }
            Note {
                visible: page.messages.mms
                width: parent.width
                text: "Goes out as an MMS, which can cost extra"
            }
            Flow {
                visible: page.messages.attached.length > 0
                width: parent.width
                spacing: 6
                Repeater {
                    model: SyncedList { list: page.messages.attached.map(file => Object.assign({ key: file.id }, file)) }
                    Rectangle {
                        id: file
                        required property var modelData
                        width: modelData.thumb ? 68 : Math.min(220, 74 + fileName.implicitWidth)
                        height: 68
                        radius: 12
                        color: Theme.surface
                        Picture { visible: file.modelData.thumb.length > 0; anchors.fill: parent; radius: 12; ground: Theme.bg; source: file.modelData.thumb }
                        Icon { id: fileIcon; visible: !file.modelData.thumb; x: 14; anchors.verticalCenter: parent.verticalCenter; iconName: file.modelData.kind.startsWith("video/") ? "video" : file.modelData.kind.startsWith("audio/") ? "music" : "person"; size: 20; color: Theme.accent }
                        Text { id: fileName; visible: fileIcon.visible; anchors { left: fileIcon.right; leftMargin: 9; right: parent.right; rightMargin: 30; verticalCenter: parent.verticalCenter } text: file.modelData.name; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 13; elide: Text.ElideMiddle }
                        AbstractButton {
                            id: away
                            anchors { right: parent.right; top: parent.top }
                            implicitWidth: 30
                            implicitHeight: 30
                            hoverEnabled: true
                            Accessible.name: "Remove " + file.modelData.name
                            Tip { text: "Do not send this"; wanted: away.hovered }
                            onClicked: page.messages.detach(file.modelData.id)
                            background: Item { Rectangle { anchors.centerIn: parent; width: 22; height: 22; radius: 11; color: away.hovered || away.visualFocus ? "#e6201c1c" : "#a6201c1c" } }
                            contentItem: Item { Icon { anchors.centerIn: parent; iconName: "close"; size: 12; color: "#ffffff" } }
                        }
                    }
                }
            }
            Row {
                width: parent.width
                spacing: 6
                IconButton {
                    id: plus
                    visible: (app.current.sims.mms ?? 1) > 0
                    anchors.bottom: parent.bottom
                    implicitWidth: 42
                    implicitHeight: 42
                    iconName: "image"
                    iconSize: 20
                    tip: "Add pictures"
                    onClicked: page.messages.chooseFiles()
                }
                ScrollView {
                    id: scroll
                    width: parent.width - 48 - (plus.visible ? 48 : 0)
                    height: Math.min(130, Math.max(42, input.implicitHeight))
                    TextArea {
                        id: input
                        ContextMenu.menu: textMenu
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
                            } else if (event.matches(StandardKey.Paste)) {
                                event.accepted = page.messages.paste()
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
                    enabled: (input.text.trim().length > 0 || page.messages.attached.length > 0) && !page.messages.sending
                    opacity: enabled ? 1 : 0.4
                    onClicked: page.messages.sendText(input.text)
                }
            }
        }
    }

    // --- one picture ----------------------------------------------------------------------------------------
    Rectangle {
        id: large
        visible: page.shown !== null
        anchors.fill: parent
        radius: Theme.radius
        color: "#0c0a0a"
        MouseArea { anchors.fill: parent; hoverEnabled: true; onClicked: page.shown = null; onWheel: event => event.accepted = true }
        Shortcut { enabled: large.visible; sequence: "Escape"; onActivated: page.shown = null }
        Image {
            anchors { fill: parent; margins: 20; topMargin: 56 }
            source: page.shown !== null ? page.messages.pictures[String(page.shown)] ?? "" : ""
            fillMode: Image.PreserveAspectFit
            mipmap: true
        }
        Row {
            anchors { right: parent.right; rightMargin: 134; top: parent.top; topMargin: 12 }
            spacing: 4
            Repeater {
                model: [{ icon: "receive", tip: "Save on this PC", run: () => page.messages.save(page.shown) }, { icon: "close", tip: "Back", run: () => page.shown = null }]
                AbstractButton {
                    id: tool
                    required property var modelData
                    implicitWidth: 40
                    implicitHeight: 40
                    hoverEnabled: true
                    Accessible.name: modelData.tip
                    Tip { text: tool.modelData.tip; wanted: tool.hovered }
                    onClicked: modelData.run()
                    background: Rectangle { radius: 20; color: tool.pressed ? "#80ffffff" : tool.hovered || tool.visualFocus ? "#50ffffff" : "transparent" }
                    contentItem: Item { Icon { anchors.centerIn: parent; iconName: tool.modelData.icon; size: 18; color: "#ffffff" } }
                }
            }
        }
    }
}
