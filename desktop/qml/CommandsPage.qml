import QtQuick
import QtQuick.Controls.Basic

// Commands of this PC as a board of keys. The phone shows the same board; a tap there runs the command here.
Item {
    id: page
    readonly property bool automatic: app.page === "commands/rules"
    readonly property bool writes: automatic && byItself.item !== null && byItself.item.draft !== null
    readonly property var list: settings.commands
    readonly property var hues: ["rose", "amber", "moss", "petrol", "blue", "violet"]
    readonly property var signs: ["command", "terminal", "power", "lock", "moon", "sun", "music", "volume", "muted", "mic", "monitor", "camera", "home", "folder", "file", "archive",
                                  "photos", "globe", "wifi", "bluetooth", "sync", "calendar", "clock", "alarm", "message", "bolt", "torch", "game", "keyboard", "star", "wand", "play"]
    readonly property var ideas: [
        { name: "Lock the screen", command: "loginctl lock-session", icon: "lock", hue: "rose" },
        { name: "Sound off or on", command: "pactl set-sink-mute @DEFAULT_SINK@ toggle", icon: "muted", hue: "violet" },
        { name: "Free space", command: "df -h ~", icon: "archive", hue: "petrol" },
        { name: "Sleep", command: "systemctl suspend", icon: "moon", hue: "blue", ask: true }
    ]
    // the one whose answer is shown
    property string shown
    readonly property var answer: commands.here[shown] ?? null

    function edit(entry, id) {
        editor.id = id ?? ""
        editor.title = id ? "Edit command" : "New command"
        nameField.text = entry ? entry.name : ""
        commandField.text = entry ? entry.command : ""
        askField.checked = entry ? entry.ask ?? false : false
        editor.icon = entry && entry.icon ? entry.icon : "command"
        editor.hue = entry && entry.hue ? entry.hue : hues[list.length % hues.length]
        editor.open()
    }

    PageTitle {
        id: head
        width: parent.width
        title: "Commands"
        TextButton { visible: page.automatic ? !page.writes : page.list.length > 0; implicitHeight: 34; text: "Add"; iconName: "plus"; onClicked: page.automatic ? byItself.item.open(null) : page.edit(null) }
    }
    Choice {
        id: tabs
        anchors { left: parent.left; leftMargin: 26; top: head.bottom }
        options: [{ id: false, text: "Commands" }, { id: true, text: "Rules" }]
        chosen: page.automatic
        onPicked: id => app.page = id ? "commands/rules" : "commands"
    }
    Loader {
        id: byItself
        active: page.automatic
        anchors { fill: parent; topMargin: head.height + 50 }
        source: active ? "RulesPage.qml" : ""
    }

    Column {
        visible: !page.automatic && page.list.length === 0
        y: page.height * 0.2
        width: parent.width
        spacing: 26
        Empty {
            iconName: "command"
            title: "No commands yet"
            text: "A command that you add here appears on the phone as a key. One tap runs it on this PC and shows what it answers"
            action: "Add command"
            onClicked: page.edit(null)
        }
        Flow {
            anchors.horizontalCenter: parent.horizontalCenter
            width: Math.min(parent.width - 60, ideasWidth)
            readonly property real ideasWidth: 560
            spacing: 8
            Repeater {
                model: page.ideas
                TextButton { required property var modelData; text: modelData.name; iconName: modelData.icon; onClicked: page.edit(modelData) }
            }
        }
    }

    GridView {
        id: board
        visible: !page.automatic && page.list.length > 0
        anchors { left: parent.left; leftMargin: 20; right: parent.right; rightMargin: 14; top: tabs.bottom; topMargin: 8; bottom: output.visible ? output.top : parent.bottom }
        clip: true
        readonly property int across: Math.max(2, Math.floor(width / 190))
        cellWidth: width / across
        cellHeight: 132
        bottomMargin: 16
        boundsBehavior: Flickable.StopAtBounds
        ScrollBar.vertical: Bar {}
        model: page.list
        delegate: Item {
            id: cell
            required property var modelData
            required property int index
            readonly property string hue: modelData.hue ?? "rose"
            readonly property var here: commands.here[modelData.id] ?? null
            readonly property bool running: here !== null && here.running
            width: board.cellWidth
            height: board.cellHeight
            AbstractButton {
                id: key
                anchors { fill: parent; margins: 6 }
                hoverEnabled: true
                padding: 0
                Accessible.name: cell.modelData.name
                onClicked: {
                    page.shown = cell.modelData.id
                    commands.start(cell.modelData.id)
                }
                scale: pressed && !Theme.calm ? 0.97 : 1
                Behavior on scale { NumberAnimation { duration: 90 } }
                background: Rectangle {
                    radius: Theme.radiusCard
                    color: Theme.plate(cell.hue)
                    border { width: key.visualFocus || cell.running ? 2 : 0; color: Theme.hue(cell.hue) }
                    Rectangle { anchors.fill: parent; radius: parent.radius; color: key.pressed ? Theme.surfacePressed : key.hovered ? Theme.surface : "transparent" }
                }
                contentItem: Item {
                    Icon { x: 16; y: 16; iconName: cell.modelData.icon ?? "command"; size: 26; color: Theme.hue(cell.hue) }
                    Text {
                        anchors { left: parent.left; right: parent.right; bottom: parent.bottom; margins: 16; bottomMargin: 14 }
                        text: cell.modelData.name
                        textFormat: Text.PlainText
                        color: Theme.text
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
                        visible: key.hovered || hovered || key.visualFocus || menu.opened
                        anchors { right: parent.right; top: parent.top; margins: 8 }
                        iconName: "more"
                        tip: "More"
                        onClicked: menu.show(cell.modelData, cell.index, more)
                    }
                }
                TapHandler { acceptedButtons: Qt.RightButton; onTapped: menu.show(cell.modelData, cell.index, null) }
            }
        }
    }

    // --- what it has answered ------------------------------------------------------------------------------
    Rectangle {
        id: output
        visible: !page.automatic && page.answer !== null && page.list.length > 0
        anchors { left: parent.left; right: parent.right; bottom: parent.bottom; margins: 24 }
        height: Math.min(page.height * 0.42, 74 + Math.max(20, answerText.implicitHeight))
        radius: Theme.radiusCard
        color: Theme.card
        Text {
            id: answerTitle
            anchors { left: parent.left; leftMargin: 18; top: parent.top; topMargin: 15 }
            text: (page.list.find(c => c.id === page.shown) ?? { name: "" }).name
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
        property int at
        function show(which, index, button) {
            entry = which
            at = index
            if (button)
                popup(button, button.width - implicitWidth, button.height)
            else
                popup()
        }
        PopupItem { text: "Edit"; iconName: "edit"; onTriggered: page.edit(menu.entry, menu.entry.id) }
        PopupItem { visible: menu.at > 0; text: "Move forward"; iconName: "back"; onTriggered: commands.move(menu.entry.id, -1) }
        PopupItem { visible: menu.at < page.list.length - 1; text: "Move back"; iconName: "forward"; onTriggered: commands.move(menu.entry.id, 1) }
        PopupItem { text: "Remove"; iconName: "trash"; onTriggered: commands.remove(menu.entry.id) }
    }
    Question {
        id: editor
        property string id
        property string icon: "command"
        property string hue: "rose"
        accept: "Save"
        possible: nameField.text.trim().length > 0 && commandField.text.trim().length > 0
        onOpened: nameField.forceActiveFocus()
        onAccepted: commands.save(id, nameField.text, commandField.text, askField.checked, icon, hue)
        Row {
            width: parent.width
            spacing: 14
            Rectangle {
                id: sample
                width: 84
                height: 84
                radius: Theme.radiusCard
                color: Theme.plate(editor.hue)
                Icon { anchors.centerIn: parent; iconName: editor.icon; size: 34; color: Theme.hue(editor.hue) }
            }
            Column {
                width: parent.width - sample.width - 14
                spacing: 8
                Field { id: nameField; width: parent.width; placeholderText: "Name"; onAccepted: commandField.forceActiveFocus() }
                Field {
                    id: commandField
                    width: parent.width
                    placeholderText: "Command, as in a terminal"
                    font.family: "monospace"
                    onAccepted: if (editor.possible) {
                        editor.close()
                        editor.accepted()
                    }
                }
            }
        }
        Row {
            spacing: 8
            Repeater {
                model: page.hues
                AbstractButton {
                    id: colour
                    required property string modelData
                    width: 34
                    height: 34
                    Accessible.name: modelData
                    onClicked: editor.hue = modelData
                    background: Rectangle {
                        radius: 12
                        color: Theme.hue(colour.modelData)
                        border { width: editor.hue === colour.modelData || colour.visualFocus ? 3 : 0; color: Theme.text }
                    }
                }
            }
        }
        Grid {
            id: picker
            columns: 8
            spacing: 4
            Repeater {
                model: page.signs
                AbstractButton {
                    id: sign
                    required property string modelData
                    width: (sample.parent.width - 28) / 8
                    height: 38
                    hoverEnabled: true
                    Accessible.name: modelData
                    onClicked: editor.icon = modelData
                    background: Rectangle {
                        radius: 10
                        color: editor.icon === sign.modelData ? Theme.plate(editor.hue) : sign.hovered || sign.visualFocus ? Theme.surfaceHover : "transparent"
                    }
                    contentItem: Item { Icon { anchors.centerIn: parent; iconName: sign.modelData; size: 19; color: editor.icon === sign.modelData ? Theme.hue(editor.hue) : Theme.textDim } }
                }
            }
        }
        Toggle { id: askField; width: parent.width; text: "Ask on the phone before it runs" }
    }
}
