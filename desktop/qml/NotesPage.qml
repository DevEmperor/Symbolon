import QtQuick
import QtQuick.Controls.Basic
import Symbolon

// Sheets of paper on a desk. The same ones lie on the phone
Item {
    id: page
    readonly property var list: {
        const words = field.text.toLowerCase()
        return notes.list.filter(n => words.length === 0 || n.text.toLowerCase().indexOf(words) >= 0)
    }
    readonly property bool writes: edited.length > 0 || draft.activeFocus
    property string edited      // the sheet that is being written on
    property string removed     // for a moment, it can be taken back
    property string hue         // of the next one
    property int most: 40       // so many sheets lie there, more of them once the end comes near

    function put() {
        if (draft.text.trim().length === 0)
            return
        notes.add(draft.text, hue)
        draft.clear()
        hue = ""
        wall.contentY = 0
    }

    // Enter in a list to tick off begins the next line of it, and in an empty line it ends the list
    function goOn(area) {
        const start = area.text.lastIndexOf("\n", area.cursorPosition - 1) + 1
        const line = area.text.substring(start, area.cursorPosition)
        if (area.selectedText.length > 0 || !/^- \[[ xX]\]/.test(line))
            return false
        if (line.length > 6)
            area.insert(area.cursorPosition, "\n- [ ] ")
        else
            area.remove(start, area.cursorPosition)
        return true
    }

    component Dots: Row {
        id: dots
        property string chosen
        signal picked(string hue)
        Repeater {
            model: Theme.pens
            AbstractButton {
                id: dot
                required property string modelData
                width: 24
                height: 32
                focusPolicy: Qt.TabFocus
                hoverEnabled: true
                readonly property string name: modelData ? modelData.charAt(0).toUpperCase() + modelData.slice(1) : "Colour of the theme"
                Accessible.name: name
                Tip { text: dot.name; wanted: dot.hovered }
                onClicked: dots.picked(modelData)
                background: null
                contentItem: Item {
                    Rectangle {
                        readonly property bool on: dots.chosen === dot.modelData
                        anchors.centerIn: parent
                        width: on ? 18 : dot.hovered ? 16 : 13
                        height: width
                        radius: width / 2
                        color: Theme.pen(dot.modelData)
                        border { width: on || dot.visualFocus ? 2 : 0; color: Theme.text }
                        Behavior on width { NumberAnimation { duration: Theme.animFast } }
                    }
                }
            }
        }
    }

    PageTitle {
        id: head
        width: parent.width
        title: "Notes"
        Field { id: field; visible: notes.list.length > 4; width: page.width < 640 ? 150 : 220; implicitHeight: 34; iconName: "search"; placeholderText: "Search" }
    }

    Flickable {
        id: wall
        anchors { fill: parent; topMargin: head.height }
        contentWidth: width
        contentHeight: sheets.y + sheets.height + 24
        boundsBehavior: Flickable.StopAtBounds
        clip: true
        ScrollBar.vertical: Bar {}
        onContentYChanged: if (page.most < page.list.length && contentY > contentHeight - 2 * height) page.most += 40

        // next to the sheets: whatever is being written is finished
        MouseArea { width: wall.width; height: Math.max(wall.height, wall.contentHeight); onClicked: wall.forceActiveFocus() }

        // --- the blank sheet --------------------------------------------------------------------------------
        Rectangle {
            id: blank
            x: 26
            width: Math.min(parent.width - 46, 620)
            height: area.height + (open ? 48 : 0)
            radius: Theme.radiusCard
            color: Theme.penPlate(page.hue)
            readonly property bool open: draft.activeFocus || draft.text.length > 0
            Behavior on height { enabled: !Theme.calm; NumberAnimation { duration: Theme.animFast } }
            Behavior on color { ColorAnimation { duration: Theme.anim } }
            clip: true
            ScrollView {
                id: area
                width: parent.width
                height: Math.min(Math.max(50, draft.implicitHeight), 260)
                TextArea {
                    id: draft
                    padding: 16; leftPadding: 16; rightPadding: 16
                    topPadding: 15
                    ContextMenu.menu: EditMenu {}
                    placeholderText: "Write a note"
                    placeholderTextColor: Theme.textDim
                    color: Theme.text
                    font.pixelSize: 15
                    wrapMode: TextArea.Wrap
                    selectByMouse: true
                    selectionColor: Theme.accentStrong
                    selectedTextColor: "#ffffff"
                    background: null
                    Keys.onReturnPressed: event => { if (event.modifiers & Qt.ControlModifier) page.put(); else event.accepted = page.goOn(draft) }
                    Keys.onEscapePressed: { clear(); focus = false }
                }
            }
            Item {
                visible: blank.open
                anchors { left: parent.left; right: parent.right; bottom: parent.bottom; margins: 8; leftMargin: 12 }
                height: 34
                Dots { anchors.verticalCenter: parent.verticalCenter; chosen: page.hue; onPicked: hue => page.hue = hue }
                Row {
                    anchors { right: parent.right; verticalCenter: parent.verticalCenter }
                    spacing: 4
                    IconButton {
                        iconName: "check"
                        tip: "Line to tick off"
                        onClicked: {
                            const start = draft.text.lastIndexOf("\n", draft.cursorPosition - 1) + 1
                            draft.insert(start, "- [ ] ")
                            draft.forceActiveFocus()
                        }
                    }
                    TextButton { implicitHeight: 34; emphasized: true; enabled: draft.text.trim().length > 0; text: "Keep"; onClicked: page.put() }
                }
            }
        }

        // --- the others, in columns -------------------------------------------------------------------------
        Item {
            id: sheets
            x: 20
            y: blank.height + 14
            width: parent.width - 34
            readonly property int across: Math.max(1, Math.floor(width / 250))
            height: Math.max(0, ...heights)
            property var heights: [0]
            // every sheet goes where there is most room
            function arrange() {
                const heights = new Array(across).fill(0)
                for (let i = 0; i < all.count; ++i) {
                    const sheet = all.itemAt(i)
                    if (!sheet)
                        continue
                    const column = heights.indexOf(Math.min(...heights))
                    sheet.x = column * (width / across)
                    sheet.y = heights[column]
                    heights[column] += sheet.height
                }
                sheets.heights = heights
            }
            onWidthChanged: Qt.callLater(arrange)
            Repeater {
                id: all
                model: SyncedList { key: "id"; list: page.list.slice(0, page.most); onListChanged: Qt.callLater(sheets.arrange) }
                Item {
                    id: sheet
                    required property var modelData
                    readonly property bool edited: page.edited === modelData.id
                    width: sheets.width / sheets.across
                    height: paper.height + 12
                    onHeightChanged: Qt.callLater(sheets.arrange)
                    Behavior on x { enabled: !Theme.calm && sheet.y > 0; NumberAnimation { duration: Theme.anim; easing.type: Easing.OutCubic } }
                    Behavior on y { enabled: !Theme.calm && sheet.y > 0; NumberAnimation { duration: Theme.anim; easing.type: Easing.OutCubic } }

                    function finish() {
                        if (!edited)
                            return
                        page.edited = ""
                        notes.write(modelData.id, writing.text)
                    }
                    function begin() {
                        writing.text = modelData.text
                        page.edited = modelData.id
                        writing.forceActiveFocus()
                        writing.cursorPosition = writing.length
                    }

                    Rectangle {
                        id: paper
                        x: 6
                        y: 6
                        width: parent.width - 12
                        height: (sheet.edited ? writing.implicitHeight : text.height + 28) + 38
                        radius: Theme.radiusCard
                        color: Theme.penPlate(sheet.modelData.hue)
                        border { width: sheet.edited || paper.activeFocus ? 2 : 0; color: Theme.pen(sheet.modelData.hue) }
                        Behavior on color { ColorAnimation { duration: Theme.anim } }
                        activeFocusOnTab: true
                        Accessible.role: Accessible.Note
                        Accessible.name: sheet.modelData.text
                        Keys.onReturnPressed: sheet.begin()
                        Keys.onDeletePressed: notes.remove(sheet.modelData.id)
                        HoverHandler { id: over }
                        TapHandler { enabled: !sheet.edited; onTapped: sheet.begin() }
                        TapHandler { enabled: !sheet.edited; acceptedButtons: Qt.RightButton; onTapped: { menu.sheet = sheet; menu.popup() } }

                        Column {
                            id: text
                            visible: !sheet.edited
                            x: 16
                            y: 14
                            width: parent.width - 32
                            spacing: 3
                            Repeater {
                                model: sheet.modelData.lines
                                Item {
                                    id: line
                                    required property var modelData
                                    required property int index
                                    width: text.width
                                    height: Math.max(words.height, modelData.check ? 26 : 0)
                                    AbstractButton {
                                        id: box
                                        visible: line.modelData.check
                                        x: -8
                                        y: -5
                                        width: 34
                                        height: 34
                                        hoverEnabled: true
                                        checkable: false
                                        Accessible.role: Accessible.CheckBox
                                        Accessible.name: line.modelData.text
                                        onClicked: notes.tick(sheet.modelData.id, line.index)
                                        background: null
                                        contentItem: Item {
                                            Rectangle {
                                                anchors.centerIn: parent
                                                width: 18
                                                height: 18
                                                radius: 6
                                                color: line.modelData.done ? Theme.pen(sheet.modelData.hue) : box.hovered ? Theme.surface : "transparent"
                                                border { width: line.modelData.done ? 0 : 1.6; color: Theme.pen(sheet.modelData.hue) }
                                                Icon { visible: line.modelData.done; anchors.centerIn: parent; iconName: "check"; size: 12; color: Theme.penPlate(sheet.modelData.hue) }
                                            }
                                        }
                                    }
                                    Text {
                                        id: words
                                        x: line.modelData.check ? 28 : 0
                                        y: line.modelData.check ? 3 : 0
                                        width: parent.width - x
                                        text: line.modelData.text
                                        textFormat: Text.PlainText
                                        color: line.modelData.done ? Theme.textDim : Theme.text
                                        font.pixelSize: 14
                                        // the first line is the title of a longer note
                                        font.weight: line.index === 0 && !line.modelData.check && sheet.modelData.lines.length > 1 ? Font.DemiBold : Font.Normal
                                        font.strikeout: line.modelData.done
                                        lineHeight: 1.15
                                        wrapMode: Text.Wrap
                                        maximumLineCount: 12
                                        elide: Text.ElideRight
                                    }
                                }
                            }
                        }
                        TextArea {
                            id: writing
                            visible: sheet.edited
                            width: parent.width
                            padding: 16; leftPadding: 16; rightPadding: 16
                            topPadding: 14
                            bottomPadding: 10
                            color: Theme.text
                            font.pixelSize: 14
                            wrapMode: TextArea.Wrap
                            selectByMouse: true
                            selectionColor: Theme.accentStrong
                            selectedTextColor: "#ffffff"
                            background: null
                            ContextMenu.menu: EditMenu { id: edits }
                            // the menu of the text takes the focus for a while and gives it back
                            onActiveFocusChanged: if (!activeFocus) Qt.callLater(writing.lookAway)
                            function lookAway() { if (!activeFocus && visible && !edits.visible) sheet.finish() }
                            Keys.onEscapePressed: sheet.finish()
                            Keys.onReturnPressed: event => { if (event.modifiers & Qt.ControlModifier) sheet.finish(); else event.accepted = page.goOn(writing) }
                        }
                        Item {
                            anchors { left: parent.left; right: parent.right; bottom: parent.bottom; leftMargin: 14; rightMargin: 8; bottomMargin: 4 }
                            height: 34
                            readonly property bool awake: over.hovered || sheet.edited || paper.activeFocus
                            Text { visible: !parent.awake; x: 2; anchors.verticalCenter: parent.verticalCenter; text: sheet.modelData.when; color: Theme.textDim; font.pixelSize: 12 }
                            Dots { visible: parent.awake; x: -5; anchors.verticalCenter: parent.verticalCenter; chosen: sheet.modelData.hue; onPicked: hue => notes.paint(sheet.modelData.id, hue) }
                            Row {
                                anchors { right: parent.right; verticalCenter: parent.verticalCenter }
                                IconButton { visible: parent.parent.awake; width: 32; iconName: "trash"; iconSize: 16; tip: "Delete"; onClicked: page.drop(sheet.modelData.id) }
                                IconButton { visible: parent.parent.awake || sheet.modelData.pinned; width: 32; iconName: "pin"; iconSize: 16; tip: sheet.modelData.pinned ? "Unpin" : "Pin"; tint: sheet.modelData.pinned ? Theme.accent : "transparent"; onClicked: notes.pin(sheet.modelData.id, !sheet.modelData.pinned) }
                            }
                        }
                    }
                }
            }
        }
    }
    Empty {
        visible: notes.list.length === 0
        y: page.height * 0.36
        iconName: "note"
        title: "No notes yet"
        text: "What you write here is also on the phone, and the other way round"
    }
    Empty {
        visible: notes.list.length > 0 && page.list.length === 0
        y: page.height * 0.36
        iconName: "search"
        title: "Nothing found"
        text: "No note contains these words"
    }

    function drop(id) {
        removed = id
        notes.remove(id)
        back.restart()
    }
    PopupMenu {
        id: menu
        property var sheet: null
        readonly property var note: sheet?.modelData ?? ({})
        PopupItem { text: "Edit"; iconName: "edit"; onTriggered: menu.sheet.begin() }
        PopupItem { text: "Copy the text"; iconName: "copy"; onTriggered: app.copyText(menu.note.text) }
        PopupItem { text: menu.note.pinned ? "Unpin" : "Pin"; iconName: "pin"; onTriggered: notes.pin(menu.note.id, !menu.note.pinned) }
        PopupItem { text: "Delete"; iconName: "trash"; onTriggered: page.drop(menu.note.id) }
    }
    Timer { id: back; interval: 6000; onTriggered: page.removed = "" }
    Rectangle {
        visible: opacity > 0
        opacity: page.removed.length > 0 ? 1 : 0
        anchors { horizontalCenter: parent.horizontalCenter; bottom: parent.bottom; bottomMargin: 18 }
        width: undo.width + 14
        height: 46
        radius: 14
        color: Theme.raised
        border.color: Theme.border
        Behavior on opacity { NumberAnimation { duration: Theme.animFast } }
        Row {
            id: undo
            x: 16
            anchors.verticalCenter: parent.verticalCenter
            spacing: 10
            Text { anchors.verticalCenter: parent.verticalCenter; text: "Note deleted"; color: Theme.text; font.pixelSize: 14 }
            TextButton { implicitHeight: 34; flat: true; text: "Undo"; onClicked: { notes.restore(); page.removed = "" } }
        }
    }
}
