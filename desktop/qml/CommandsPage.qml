import QtQuick
import QtQuick.Controls.Basic

// The deck: a board of buttons, on several pages if there are many. The phone shows the same board, and a tap there does it
// here. The second half are the rules, where nobody has to press anything
Item {
    id: page
    readonly property bool automatic: app.page === "commands/rules"
    readonly property Item inner: byItself.item ?? editor.item
    property bool editing: false
    readonly property bool writes: editing || automatic && byItself.item !== null && byItself.item.draft !== null
    readonly property var pages: settings.deckPages
    property string wanted: ""
    readonly property string at: pages.some(p => p.id === wanted) ? wanted : pages[0].id
    // what belongs to no page is on the first one
    readonly property var list: settings.commands.filter(c => c.page === at || at === pages[0].id && !pages.some(p => p.id === c.page))
    readonly property var ideas: [
        { name: "Copy", kind: "keys", command: "29+46 Ctrl+C", icon: "copy" },
        { name: "Sleep", kind: "do", command: "sleep", icon: "moon", ask: true },
        { name: "Free space", kind: "command", command: "df -h ~", icon: "archive" }
    ]
    // the one whose answer is shown
    property string shown
    readonly property var answer: commands.here[shown] ?? null

    function edit(entry, id) {
        editing = true
        editor.item.open(entry, id, at)
    }

    PageTitle {
        id: head
        width: parent.width
        title: "Deck"
        TextButton { visible: !page.writes && (page.automatic || settings.commands.length > 0); implicitHeight: 34; text: "Add"; iconName: "plus"; onClicked: page.automatic ? byItself.item.open(null) : page.edit(null) }
    }
    Choice {
        id: tabs
        visible: !page.editing
        anchors { left: parent.left; leftMargin: 26; top: head.bottom }
        options: [{ id: false, text: "Buttons" }, { id: true, text: "Rules" }]
        chosen: page.automatic
        onPicked: id => app.page = id ? "commands/rules" : "commands"
    }
    Loader {
        id: byItself
        active: page.automatic
        anchors { fill: parent; topMargin: head.height + 50 }
        source: active ? "RulesPage.qml" : ""
    }
    Loader {
        id: editor
        active: page.editing
        anchors { fill: parent; topMargin: head.height }
        sourceComponent: DeckEditor { onClosed: page.editing = false }
    }

    // --- pages ------------------------------------------------------------------------------------------------
    Flickable {
        id: pageRow
        visible: !page.automatic && !page.editing && settings.commands.length > 0
        anchors { left: tabs.right; leftMargin: 22; right: parent.right; rightMargin: 18; verticalCenter: tabs.verticalCenter }
        height: 36
        contentWidth: pageChips.width
        clip: true
        boundsBehavior: Flickable.StopAtBounds
        Row {
            id: pageChips
            spacing: 4
            Repeater {
                model: page.pages.length > 1 ? page.pages : []
                TextButton {
                    id: chip
                    required property var modelData
                    implicitHeight: 36
                    flat: page.at !== modelData.id
                    text: modelData.name
                    onClicked: page.at === modelData.id ? pageMenu.show(chip) : page.wanted = modelData.id
                    TapHandler { acceptedButtons: Qt.RightButton; onTapped: { page.wanted = chip.modelData.id; pageMenu.show(chip) } }
                }
            }
            IconButton { visible: page.pages.length < 10; implicitHeight: 36; iconName: "plus"; tip: "New page"; onClicked: pageName.ask("", "") }
        }
    }
    PopupMenu {
        id: pageMenu
        function show(chip) { popup(chip, 0, chip.height + 2) }
        PopupItem { text: "Rename"; iconName: "edit"; onTriggered: pageName.ask(page.at, page.pages.find(p => p.id === page.at).name) }
        PopupItem { text: "Remove this page"; iconName: "trash"; onTriggered: page.list.length > 0 ? pageGone.open() : commands.removePage(page.at) }
    }
    Question {
        id: pageName
        property string id
        function ask(id, name) { pageName.id = id; pageField.text = name; open() }
        title: id ? "Rename the page" : "New page"
        accept: id ? "Rename" : "Add"
        possible: pageField.text.trim().length > 0
        onOpened: pageField.forceActiveFocus()
        onAccepted: { const at = commands.savePage(id, pageField.text); if (at) page.wanted = at }
        Field { id: pageField; width: parent.width; placeholderText: "Name"; maximumLength: 30; onAccepted: if (pageName.possible) { pageName.close(); pageName.accepted() } }
    }
    Question {
        id: pageGone
        readonly property int index: page.pages.findIndex(p => p.id === page.at)
        readonly property var next: page.pages[index > 0 ? index - 1 : 1] ?? { name: "" }
        title: "Remove this page?"
        text: (page.list.length === 1 ? "Its button moves" : "Its " + page.list.length + " buttons move") + " to “" + next.name + "”"
        accept: "Remove"
        onAccepted: { const to = next.id; commands.removePage(page.at); page.wanted = to }
    }

    // --- nothing yet ------------------------------------------------------------------------------------------
    Column {
        visible: !page.automatic && !page.editing && page.list.length === 0
        y: page.height * 0.2
        width: parent.width
        spacing: 26
        Empty {
            iconName: "deck"
            title: settings.commands.length === 0 ? "No buttons yet" : "Nothing on this page yet"
            text: "Buttons press keys, start programs, run commands or do several things in a row, and the phone shows them too"
            action: "Add button"
            onClicked: page.edit(null)
        }
        Flow {
            anchors.horizontalCenter: parent.horizontalCenter
            width: Math.min(parent.width - 60, 560)
            spacing: 8
            TextButton { text: "Add the usual ones"; iconName: "deck"; onClicked: commands.addUsual(page.at) }
            Repeater {
                model: page.ideas
                TextButton { required property var modelData; text: modelData.name; iconName: modelData.icon; onClicked: page.edit(modelData) }
            }
        }
    }

    // --- the board ----------------------------------------------------------------------------------------------
    GridView {
        id: board
        visible: !page.automatic && !page.editing && page.list.length > 0
        anchors { left: parent.left; leftMargin: 20; right: parent.right; rightMargin: 14; top: tabs.bottom; topMargin: 8; bottom: output.visible ? output.top : parent.bottom }
        clip: true
        readonly property int across: Math.max(2, Math.floor(width / 172))
        property int over: -1     // where the one that is being moved would go
        cellWidth: width / across
        cellHeight: 126
        bottomMargin: 16
        boundsBehavior: Flickable.StopAtBounds
        interactive: over < 0
        ScrollBar.vertical: Bar {}
        model: page.list
        delegate: Item {
            id: cell
            required property var modelData
            required property int index
            readonly property string hue: modelData.hue ?? ""
            readonly property var here: commands.here[modelData.id] ?? null
            readonly property bool running: here !== null && here.running
            readonly property bool lit: commands.lit.indexOf(modelData.id) >= 0
            width: board.cellWidth
            height: board.cellHeight
            z: grip.active ? 2 : 1
            AbstractButton {
                id: key
                x: 6
                y: 6
                width: parent.width - 12
                height: parent.height - 12
                hoverEnabled: true
                padding: 0
                Accessible.name: cell.modelData.name
                onClicked: {
                    if ((cell.modelData.kind ?? "command") === "command") page.shown = cell.modelData.id
                    commands.start(cell.modelData.id)
                }
                scale: grip.active ? 1.04 : pressed && !Theme.calm ? 0.97 : 1
                opacity: grip.active ? 0.9 : 1
                Behavior on scale { NumberAnimation { duration: 90 } }
                DragHandler {
                    id: grip
                    dragThreshold: 8
                    onActiveChanged: {
                        if (active) return board.over = cell.index
                        const to = board.over
                        board.over = -1
                        key.x = key.y = 6
                        // in front of the one that lies there, or behind it when it comes from before
                        if (to >= 0 && to !== cell.index) commands.put(cell.modelData.id, page.at, (page.list[to > cell.index ? to + 1 : to] ?? { id: "" }).id)
                    }
                    onCentroidChanged: {
                        if (!active) return
                        const p = key.mapToItem(board.contentItem, key.width / 2, key.height / 2)
                        const column = Math.max(0, Math.min(board.across - 1, Math.floor(p.x / board.cellWidth)))
                        board.over = Math.max(0, Math.min(page.list.length - 1, Math.floor(p.y / board.cellHeight) * board.across + column))
                    }
                }
                background: Rectangle {
                    radius: Theme.radiusCard
                    color: cell.lit ? Theme.pen(cell.hue) : Theme.penPlate(cell.hue)
                    border { width: key.visualFocus || cell.running ? 2 : 0; color: cell.lit ? Theme.text : Theme.pen(cell.hue) }
                    Behavior on color { ColorAnimation { duration: Theme.animFast } }
                    Rectangle { anchors.fill: parent; radius: parent.radius; color: key.pressed ? Theme.surfacePressed : key.hovered ? Theme.surface : "transparent" }
                }
                contentItem: Item {
                    Icon { x: 16; y: 15; iconName: cell.modelData.icon ?? "command"; size: 27; color: cell.lit ? Theme.penPlate(cell.hue) : Theme.pen(cell.hue) }
                    Text {
                        anchors { left: parent.left; right: parent.right; bottom: parent.bottom; margins: 16; bottomMargin: 13 }
                        text: cell.modelData.name
                        textFormat: Text.PlainText
                        color: cell.lit ? Theme.penPlate(cell.hue) : Theme.text
                        font.pixelSize: 15
                        font.weight: Font.DemiBold
                        wrapMode: Text.WordWrap
                        maximumLineCount: 2
                        elide: Text.ElideRight
                    }
                    Text {
                        visible: cell.here !== null && !key.hovered
                        anchors { right: parent.right; rightMargin: 16; top: parent.top; topMargin: 18 }
                        text: cell.running ? "Running" : cell.here && cell.here.code !== 0 ? "Failed" : "Done"
                        color: cell.here && !cell.running && cell.here.code !== 0 ? Theme.warning : Theme.textDim
                        font.pixelSize: 12
                    }
                    IconButton {
                        id: more
                        visible: (key.hovered || hovered || key.visualFocus || menu.opened && menu.entry.id === cell.modelData.id) && !grip.active
                        anchors { right: parent.right; top: parent.top; margins: 8 }
                        iconName: "more"
                        tint: cell.lit ? Theme.penPlate(cell.hue) : "transparent"
                        tip: "More"
                        onClicked: menu.show(cell.modelData, more)
                    }
                }
                TapHandler { acceptedButtons: Qt.RightButton; onTapped: menu.show(cell.modelData, null) }
            }
            Rectangle {
                // where the one that is being moved will be
                visible: board.over === cell.index && !grip.active
                anchors { fill: parent; margins: 3 }
                radius: Theme.radiusCard + 3
                color: "transparent"
                border { width: 2; color: Theme.accent }
            }
        }
    }

    // --- what it has answered ------------------------------------------------------------------------------
    Rectangle {
        id: output
        visible: !page.automatic && !page.editing && page.answer !== null && page.list.length > 0
        anchors { left: parent.left; right: parent.right; bottom: parent.bottom; margins: 24 }
        height: Math.min(page.height * 0.42, 74 + Math.max(20, answerText.implicitHeight))
        radius: Theme.radiusCard
        color: Theme.card
        Text {
            id: answerTitle
            anchors { left: parent.left; leftMargin: 18; top: parent.top; topMargin: 15 }
            text: (settings.commands.find(c => c.id === page.shown) ?? { name: "" }).name
            textFormat: Text.PlainText
            color: Theme.text
            font.pixelSize: 14
            font.weight: Font.DemiBold
        }
        Text {
            anchors { left: answerTitle.right; leftMargin: 10; baseline: answerTitle.baseline }
            text: !page.answer ? "" : page.answer.running ? "Running" : page.answer.code === 0 ? "Done" : "Failed with code " + page.answer.code
            color: page.answer && !page.answer.running && page.answer.code !== 0 ? Theme.warning : Theme.textFaint
            font.pixelSize: 13
        }
        Row {
            anchors { right: parent.right; top: parent.top; margins: 8 }
            IconButton { visible: page.answer !== null && page.answer.running; iconName: "stop"; tip: "Stop it"; onClicked: commands.start(page.shown) }
            IconButton { visible: page.answer !== null && page.answer.text.length > 0; iconName: "copy"; tip: "Copy"; onClicked: app.copyText(page.answer.text) }
            IconButton { iconName: "close"; tip: "Close"; onClicked: page.shown = "" }
        }
        Flickable {
            id: answerFlick
            anchors { fill: parent; margins: 18; topMargin: 46; bottomMargin: 14 }
            contentHeight: answerText.implicitHeight
            clip: true
            boundsBehavior: Flickable.StopAtBounds
            onContentHeightChanged: contentY = Math.max(0, contentHeight - height)
            ScrollBar.vertical: Bar {}
            TextEdit {
                id: answerText
                width: answerFlick.width - 10
                readOnly: true
                selectByMouse: true
                ContextMenu.menu: EditMenu {}
                text: !page.answer ? "" : page.answer.text.length > 0 ? page.answer.text.replace(/\n+$/, "") : page.answer.running ? "" : "It did not say anything"
                textFormat: TextEdit.PlainText
                wrapMode: TextEdit.WrapAnywhere
                color: Theme.textDim
                selectionColor: Theme.accentStrong
                selectedTextColor: "#ffffff"
                font.family: "monospace"
                font.pixelSize: 13
            }
        }
    }

    PopupMenu {
        id: menu
        property var entry: ({})
        function show(which, button) {
            entry = which
            if (button)
                popup(button, button.width - implicitWidth, button.height)
            else
                popup()
        }
        PopupItem { text: "Edit"; iconName: "edit"; onTriggered: page.edit(menu.entry, menu.entry.id) }
        PopupItem { text: "Make a copy"; iconName: "copy"; onTriggered: commands.save("", menu.entry) }
        PopupItem { text: "Remove"; iconName: "trash"; onTriggered: commands.remove(menu.entry.id) }
    }
}
