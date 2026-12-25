import QtQuick
import QtQuick.Controls.Basic

// Everything that was copied lately, as notes on a wall
Item {
    id: page
    readonly property var list: {
        const words = field.text.toLowerCase()
        return clips.list.filter(c => (only === "" || (only === "phone" ? c.from.length > 0 : only === "image" ? c.kind === "image" : c.kind === "link")) && (words.length === 0 || c.text.toLowerCase().indexOf(words) >= 0))
    }
    property string only: ""
    // Opened by its shortcut: only to choose something, and then the window closes again
    readonly property bool picking: app.page === "clipboard/pick"
    readonly property bool writes: picking  // the Escape key closes it as well

    function begin() {
        if (!picking)
            return
        field.clear()
        only = ""
        wall.currentIndex = 0
        wall.positionViewAtBeginning()
        field.forceActiveFocus()
    }
    function take(id) {
        clips.copy(id)
        if (picking)
            Window.window.close()
    }
    function look(clip) {
        sheet.one = clip
        whole.text = clips.textOf(clip.id)
        whole.cursorPosition = 0
        sheet.open()
    }
    Component.onCompleted: begin()
    onPickingChanged: begin()
    Shortcut { sequences: ["Escape", StandardKey.Close]; enabled: page.picking && !menu.opened && !rest.opened && !sheet.opened && !empty.opened; onActivated: page.Window.window.close() }

    PageTitle {
        id: head
        width: parent.width
        title: "Clipboard"
        TextButton { visible: !page.picking && clips.list.some(c => !c.pinned); implicitHeight: 32; flat: true; text: "Clear"; onClicked: empty.open() }
        IconButton {
            id: halt
            visible: settings.clipHistory
            iconName: clips.paused ? "play" : "pause"
            tint: clips.paused ? Theme.accent : "transparent"
            label: !head.roomy ? "" : clips.paused ? "Go on" : "Pause"
            tip: clips.paused ? "Remember what is copied again" : "Remember nothing for a while"
            onClicked: clips.paused ? clips.pause(0) : rest.popup(halt, halt.width - rest.implicitWidth, halt.height)
        }
    }
    PopupMenu {
        id: rest
        PopupItem { text: "For 10 minutes"; iconName: "clock"; onTriggered: clips.pause(10) }
        PopupItem { text: "For an hour"; iconName: "clock"; onTriggered: clips.pause(60) }
        PopupItem { text: "For the rest of the day"; iconName: "moon"; onTriggered: { const now = new Date(); clips.pause(Math.max(1, 1439 - now.getHours() * 60 - now.getMinutes())) } }
        PopupItem { text: "Until I go on"; iconName: "pause"; onTriggered: clips.pause(-1) }
    }
    Flow {
        id: filters
        visible: clips.list.length > 0
        anchors { left: parent.left; leftMargin: 26; right: parent.right; rightMargin: 20; top: head.bottom; topMargin: 2 }
        spacing: 8
        Field {
            id: field
            width: page.width < 640 ? parent.width : 260
            iconName: "search"
            placeholderText: "Search"
            onTextChanged: wall.currentIndex = 0
            Keys.onDownPressed: wall.moveCurrentIndexDown()
            Keys.onUpPressed: wall.moveCurrentIndexUp()
            // inside of a word, these two belong to the text
            Keys.onLeftPressed: event => { if (text.length > 0) event.accepted = false; else wall.moveCurrentIndexLeft() }
            Keys.onRightPressed: event => { if (text.length > 0) event.accepted = false; else wall.moveCurrentIndexRight() }
            onAccepted: if (page.list[wall.currentIndex]) page.take(page.list[wall.currentIndex].id)
        }
        Choice {
            options: [{ id: "", text: "All" }, { id: "link", text: "Links" }, { id: "image", text: "Pictures" }, { id: "phone", text: "From the phone" }]
            chosen: page.only
            onPicked: id => page.only = id
        }
        Note { visible: clips.paused.length > 0; height: 38; verticalAlignment: Text.AlignVCenter; leftPadding: 6; text: clips.paused; color: Theme.accent }
        Note { visible: page.picking && page.width >= 640 && !clips.paused; height: 38; verticalAlignment: Text.AlignVCenter; leftPadding: 6; text: "Enter copies" }
    }
    Empty {
        visible: clips.list.length > 0 && page.list.length === 0
        y: page.height * 0.32
        iconName: "search"
        title: "Nothing found"
        text: field.text.length > 0 ? "Nothing that was copied contains this" : "Nothing of this kind was copied lately"
    }
    Empty {
        visible: clips.list.length === 0
        y: page.height * 0.32
        iconName: "clipboard"
        title: settings.clipHistory ? "Nothing copied yet" : "The history is switched off"
        text: clips.paused ? clips.paused : settings.clipHistory ? "Texts, links and pictures that you copy on this PC or on the phone are collected here. Passwords from password managers are left out." : "Copied texts still go from one device to the other, but nothing is kept"
        action: settings.clipHistory ? "" : "Switch it on"
        onClicked: settings.clipHistory = true
    }

    GridView {
        id: wall
        visible: clips.list.length > 0
        anchors { left: parent.left; leftMargin: 20; right: parent.right; rightMargin: 14; top: filters.bottom; topMargin: 12; bottom: parent.bottom }
        clip: true
        readonly property int across: Math.max(1, Math.floor(width / 230))
        cellWidth: width / across
        cellHeight: 148
        bottomMargin: 16
        boundsBehavior: Flickable.StopAtBounds
        ScrollBar.vertical: Bar {}
        model: page.list
        delegate: Item {
            id: cell
            required property var modelData
            required property int index
            readonly property var clip: modelData
            readonly property bool phone: clip.from.length > 0
            // the one that Enter takes
            readonly property bool next: field.activeFocus && GridView.isCurrentItem && (page.picking || index > 0 || field.text.length > 0)
            width: wall.cellWidth
            height: wall.cellHeight
            AbstractButton {
                id: note
                anchors { fill: parent; margins: 6 }
                hoverEnabled: true
                padding: 0
                property bool copied: false
                Accessible.name: "Copy " + (cell.clip.kind === "image" ? "picture" : cell.clip.text)
                onClicked: { copied = true; back.restart(); page.take(cell.clip.id) }
                TapHandler { acceptedButtons: Qt.RightButton; onTapped: { menu.one = cell.clip; menu.popup() } }
                Timer { id: back; interval: 1400; onTriggered: note.copied = false }
                background: Rectangle {
                    radius: Theme.radiusCard
                    color: cell.phone ? (note.hovered ? Theme.phoneTile : Theme.phone) : (note.hovered ? Theme.pcTile : Theme.pc)
                    border { width: note.visualFocus || cell.next ? 2 : 0; color: Theme.accent }
                    Behavior on color { ColorAnimation { duration: Theme.animFast } }
                }
                contentItem: Item {
                    Picture {
                        visible: cell.clip.kind === "image"
                        anchors { left: parent.left; right: parent.right; top: parent.top; bottom: foot.top; margins: 8; bottomMargin: 2 }
                        radius: 10
                        ground: note.background.color
                        placeholder: "transparent"
                        source: cell.clip.picture
                    }
                    Text {
                        visible: cell.clip.kind !== "image"
                        anchors { left: parent.left; right: parent.right; top: parent.top; bottom: foot.top; margins: 14; bottomMargin: 2 }
                        text: cell.clip.text
                        textFormat: Text.PlainText
                        color: cell.clip.kind === "link" ? Theme.accent : Theme.text
                        font.pixelSize: cell.clip.text.length < 24 ? 18 : 13
                        font.weight: cell.clip.text.length < 24 ? Font.DemiBold : Font.Normal
                        lineHeight: 1.2
                        wrapMode: Text.Wrap
                        elide: Text.ElideRight
                        clip: true
                    }
                    Rectangle {
                        visible: cell.clip.kind === "color"
                        anchors { right: parent.right; top: parent.top; margins: 12 }
                        width: 34
                        height: 34
                        radius: 10
                        color: cell.clip.kind === "color" ? cell.clip.text : "transparent"
                    }
                    Item {
                        id: foot
                        anchors { left: parent.left; right: parent.right; bottom: parent.bottom; leftMargin: 14; rightMargin: 8; bottomMargin: 6 }
                        height: 34
                        Icon { id: where; anchors.verticalCenter: parent.verticalCenter; iconName: note.copied ? "check" : cell.phone ? "phone" : "monitor"; size: 15; color: cell.phone ? Theme.phoneMark : Theme.pcMark }
                        Text {
                            anchors { left: where.right; leftMargin: 7; right: tools.visible ? tools.left : parent.right; verticalCenter: parent.verticalCenter }
                            text: note.copied ? "Copied" : cell.clip.time
                            color: Theme.textDim
                            font.pixelSize: 12
                            elide: Text.ElideRight
                        }
                        Row {
                            id: tools
                            visible: note.hovered || note.visualFocus || cell.clip.pinned
                            anchors { right: parent.right; verticalCenter: parent.verticalCenter }
                            IconButton { visible: note.hovered && app.current !== null; iconName: "send"; iconSize: 16; tip: "Send to the phone"; onClicked: share.sendClip(app.current, cell.clip.id) }
                            IconButton { visible: note.hovered; iconName: "trash"; iconSize: 16; tip: "Remove"; onClicked: clips.remove(cell.clip.id) }
                            IconButton { iconName: "pin"; iconSize: 16; tip: cell.clip.pinned ? "Unpin" : "Pin"; tint: cell.clip.pinned ? Theme.accent : "transparent"; onClicked: clips.pin(cell.clip.id, !cell.clip.pinned) }
                        }
                    }
                }
            }
        }
    }
    PopupMenu {
        id: menu
        property var one: ({})
        PopupItem { text: "Copy"; iconName: "copy"; onTriggered: page.take(menu.one.id) }
        PopupItem { visible: menu.one.kind !== "image"; text: "Show and edit"; iconName: "edit"; onTriggered: page.look(menu.one) }
        PopupItem { visible: menu.one.kind === "link"; text: "Open the link"; iconName: "globe"; onTriggered: Qt.openUrlExternally(menu.one.text) }
        PopupItem { text: "Send to the phone"; iconName: "send"; enabled: app.current !== null && app.current.connected; onTriggered: share.sendClip(app.current, menu.one.id) }
        PopupItem { text: menu.one.pinned ? "Unpin" : "Pin"; iconName: "pin"; onTriggered: clips.pin(menu.one.id, !menu.one.pinned) }
        PopupItem { text: "Save as a file"; iconName: "file"; onTriggered: clips.saveAs(menu.one.id) }
        PopupItem { text: "Remove"; iconName: "trash"; onTriggered: clips.remove(menu.one.id) }
    }
    // The whole of a long text, which can be changed here
    Question {
        id: sheet
        property var one: ({})
        readonly property bool other: whole.text !== clips.textOf(one.id ?? "")
        readonly property int lines: whole.text.split("\n").length  // lineCount would count the wrapped ones as well
        width: Math.min(660, page.width - 40)
        title: "Copied text"
        refuse: "Close"
        accept: other ? "Keep and copy" : "Copy"
        possible: whole.text.trim().length > 0
        onOpened: whole.forceActiveFocus()
        onAccepted: page.take(clips.change(one.id, whole.text))
        Rectangle {
            width: parent.width
            height: Math.min(Math.max(120, whole.implicitHeight), page.height - 260)
            radius: 11
            color: Theme.surface
            border { width: whole.activeFocus ? 1.5 : 1; color: whole.activeFocus ? Theme.accent : Theme.border }
            ScrollView {
                anchors { fill: parent; margins: 2 }
                ScrollBar.horizontal.policy: ScrollBar.AlwaysOff
                TextArea {
                    id: whole
                    padding: 12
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
        }
        Note { width: parent.width; text: whole.text.length === 1 ? "1 character" : whole.text.length.toLocaleString(Qt.locale("en"), "f", 0) + " characters, " + sheet.lines + (sheet.lines === 1 ? " line" : " lines") }
    }
    Question {
        id: empty
        title: "Clear the clipboard history?"
        text: "What is pinned stays"
        accept: "Clear"
        onAccepted: clips.clear()
    }
}
