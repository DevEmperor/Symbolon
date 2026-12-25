import QtQuick
import QtQuick.Controls.Basic

// One button of the deck: on the left how it looks, on the right what it does
Item {
    id: page
    property string id            // empty for a new one
    property string where         // the page it belongs to
    property string kind: "command"
    property string value
    property string icon: "command"
    property string picture       // of the user, instead of the icon
    property string hue
    property bool ownName: false  // typed in by the user, so nothing else changes it
    property bool ownIcon: false
    signal closed

    readonly property var signs: ["terminal", "search", "play", "previous", "next", "music", "volume", "muted", "mic", "mic-off", "headphones", "video", "camera", "record", "plus", "minus",
                                  "power", "lock", "moon", "sun", "torch", "bolt", "monitor", "grid", "home", "folder", "file", "archive", "photos", "crop", "copy", "text",
                                  "globe", "wifi", "bluetooth", "sync", "calendar", "clock", "alarm", "message", "call", "bell", "game", "keyboard", "pen", "star", "wand", "location"]
    readonly property var kinds: [
        { id: "command", text: "Command", icon: "terminal" }, { id: "keys", text: "Keys", icon: "keyboard" }, { id: "text", text: "Text", icon: "text" }, { id: "open", text: "Open", icon: "globe" },
        { id: "do", text: "This PC", icon: "monitor" }, { id: "several", text: "In a row", icon: "wand" }, { id: "switch", text: "On and off", icon: "power" }
    ]
    readonly property bool inSteps: kind === "several" || kind === "switch"
    readonly property bool possible: nameField.text.trim().length > 0 && (inSteps ? filled > 0 && (kind === "several" || filled === 2) : value.trim().length > 0 || kind === "text" && value.length > 0)
    property int filled: 0        // steps that do something
    readonly property bool narrow: width < 640

    function open(entry, id, where) {
        page.id = id ?? ""
        page.where = entry && entry.page ? entry.page : where
        ownName = ownIcon = page.id !== ""
        kind = entry && entry.kind ? entry.kind : "command"
        value = entry && entry.command ? entry.command : ""
        icon = entry && entry.icon ? entry.icon : "terminal"
        picture = entry && entry.picture ? entry.picture : ""
        hue = entry && entry.hue ? entry.hue : ""
        nameField.text = entry && entry.name ? entry.name : ""
        askField.checked = entry && entry.ask ? true : false
        steps.clear()
        for (const step of entry && entry.steps ? entry.steps : []) steps.append({ kind: step.kind, command: step.command, wait: step.wait })
        count()
        form.contentY = 0
        if (page.id === "") nameField.forceActiveFocus()
    }
    function entry() {
        const all = []
        for (let i = 0; i < steps.count; ++i) all.push({ kind: steps.get(i).kind, command: steps.get(i).command, wait: steps.get(i).wait })
        return { name: nameField.text, kind: kind, command: value, steps: all, ask: askField.checked, icon: icon, picture: picture, hue: hue, page: where }
    }
    Connections { target: commands; function onPictureChosen(name) { page.picture = name } }
    function choose(id) {
        if (id === kind) return
        const stepsStay = inSteps && (id === "several" || id === "switch")
        kind = id
        value = ""
        if (!ownIcon) icon = kinds.find(k => k.id === id).icon
        if (!ownName) nameField.text = ""
        if (!stepsStay) steps.clear()
        while (inSteps && steps.count < 2) steps.append({ kind: "keys", command: "", wait: 0 })
        while (id === "switch" && steps.count > 2) steps.remove(steps.count - 1)
        count()
        if (!inSteps) deed.focusField()
    }
    function count() {
        let n = 0
        for (let i = 0; i < steps.count; ++i) n += steps.get(i).command.length > 0 ? 1 : 0
        filled = n
    }
    function suggest(name, sign) {
        if (!ownName) nameField.text = name
        if (!ownIcon) icon = sign
    }
    ListModel { id: steps }

    component KindKey: AbstractButton {
        id: kindKey
        property var entry
        property bool on
        property bool small: false
        hoverEnabled: true
        padding: 0
        implicitHeight: small ? 34 : 58
        Accessible.role: Accessible.RadioButton
        Accessible.name: entry.text
        Accessible.checked: on
        background: Rectangle {
            radius: kindKey.small ? 10 : 14
            color: kindKey.on ? Theme.penPlate(page.hue) : kindKey.pressed ? Theme.surfacePressed : kindKey.hovered ? Theme.surfaceHover : Theme.surface
            border { width: kindKey.visualFocus ? 2 : 0; color: Theme.accent }
            Behavior on color { ColorAnimation { duration: Theme.animFast } }
        }
        contentItem: Item {
            Icon {
                anchors { horizontalCenter: parent.horizontalCenter; verticalCenter: parent.verticalCenter; verticalCenterOffset: kindKey.small ? 0 : -10 }
                iconName: kindKey.entry.icon
                size: kindKey.small ? 17 : 20
                color: kindKey.on ? Theme.pen(page.hue) : Theme.textDim
            }
            Text {
                visible: !kindKey.small
                anchors { horizontalCenter: parent.horizontalCenter; bottom: parent.bottom; bottomMargin: 8 }
                text: kindKey.entry.text
                color: Theme.text
                font { pixelSize: 12; weight: kindKey.on ? Font.DemiBold : Font.Normal }
            }
        }
        Tip { text: kindKey.entry.text; wanted: kindKey.small && kindKey.hovered }
    }

    Flickable {
        id: form
        anchors { left: parent.left; right: parent.right; top: parent.top; bottom: buttons.top }
        contentHeight: sheet.height + 20
        boundsBehavior: Flickable.StopAtBounds
        clip: true
        ScrollBar.vertical: Bar {}
        Grid {
            id: sheet
            x: 26
            width: Math.min(parent.width - 46, 900)
            columns: page.narrow ? 1 : 2
            columnSpacing: 28
            rowSpacing: 20
            readonly property real first: page.narrow ? width : 268
            Column {
                id: looks
                width: sheet.first
                spacing: 14
                Rectangle {
                    width: page.narrow ? 180 : parent.width
                    height: page.narrow ? 124 : 164
                    radius: 22
                    color: Theme.penPlate(page.hue)
                    Behavior on color { ColorAnimation { duration: Theme.animFast } }
                    DeckSign { x: 22; y: 22; entry: ({ icon: page.icon, picture: page.picture }); size: (page.narrow ? 32 : 44) + (page.picture ? 12 : 0); color: Theme.pen(page.hue) }
                    Text {
                        anchors { left: parent.left; right: parent.right; bottom: parent.bottom; margins: 20 }
                        text: nameField.text.trim() || "Name"
                        textFormat: Text.PlainText
                        color: nameField.text.trim() ? Theme.text : Theme.textDim
                        font { pixelSize: 18; weight: Font.DemiBold }
                        wrapMode: Text.Wrap
                        maximumLineCount: 2
                        elide: Text.ElideRight
                    }
                }
                Row {
                    id: colours
                    spacing: 7
                    Repeater {
                        model: Theme.pens
                        AbstractButton {
                            id: colour
                            required property string modelData
                            width: Math.min(36, (sheet.first - colours.spacing * (Theme.pens.length - 1)) / Theme.pens.length)   // as wide as the picture above
                            height: width
                            hoverEnabled: true
                            readonly property string name: Theme.penName(modelData)
                            Accessible.name: name
                            Tip { text: colour.name; wanted: colour.hovered }
                            onClicked: page.hue = modelData
                            background: Rectangle {
                                radius: 12
                                color: Theme.pen(colour.modelData)
                                border { width: page.hue === colour.modelData || colour.visualFocus ? 3 : 0; color: Theme.text }
                            }
                        }
                    }
                }
                Grid {
                    columns: Math.max(6, Math.floor(looks.width / 44))
                    readonly property real cell: Math.min(46, looks.width / columns)
                    Repeater {
                        model: page.signs
                        AbstractButton {
                            id: sign
                            required property string modelData
                            readonly property bool on: page.icon === modelData && !page.picture
                            width: parent.cell
                            height: 40
                            hoverEnabled: true
                            Accessible.name: modelData
                            onClicked: { page.icon = modelData; page.ownIcon = true; page.picture = "" }
                            background: Rectangle { anchors { fill: parent; margins: 1 } radius: 11; color: sign.on ? Theme.penPlate(page.hue) : sign.hovered || sign.visualFocus ? Theme.surfaceHover : "transparent" }
                            contentItem: Item { Icon { anchors.centerIn: parent; iconName: sign.modelData; size: 19; color: sign.on ? Theme.pen(page.hue) : Theme.textDim } }
                        }
                    }
                }
                TextButton { text: page.picture ? "Another picture" : "Use a picture"; iconName: "photos"; onClicked: commands.choosePicture() }
            }
            Column {
                id: does
                width: page.narrow ? sheet.width : sheet.width - sheet.first - sheet.columnSpacing
                spacing: 14
                Field { id: nameField; width: parent.width; implicitHeight: 44; font.pixelSize: 16; placeholderText: "Name"; onTextEdited: page.ownName = text.length > 0; onAccepted: deed.focusField() }
                Grid {
                    id: kindGrid
                    width: parent.width
                    spacing: 6
                    columns: width > 520 ? 7 : 4
                    Repeater {
                        model: page.kinds
                        KindKey {
                            required property var modelData
                            width: (kindGrid.width - (kindGrid.columns - 1) * kindGrid.spacing) / kindGrid.columns
                            entry: modelData
                            on: page.kind === modelData.id
                            onClicked: page.choose(modelData.id)
                        }
                    }
                }
                Deed {
                    id: deed
                    visible: !page.inSteps
                    width: parent.width
                    kind: page.inSteps ? "" : page.kind
                    value: page.value
                    onChanged: value => page.value = value
                    onPicked: (name, icon) => page.suggest(name, icon)
                    onConfirmed: if (page.possible) save.clicked()
                }
                Repeater {
                    model: steps
                    Rectangle {
                        id: stepCard
                        required property int index
                        required property var model
                        width: does.width
                        height: stepContent.height + 24
                        radius: Theme.radiusCard
                        color: Theme.card
                        Column {
                            id: stepContent
                            x: 14
                            y: 12
                            width: parent.width - 28
                            spacing: 10
                            Item {
                                width: parent.width
                                height: 34
                                Text {
                                    visible: page.kind === "switch"
                                    anchors.verticalCenter: parent.verticalCenter
                                    text: stepCard.index === 0 ? "On" : "Off"
                                    color: Theme.text
                                    font { pixelSize: 14; weight: Font.DemiBold }
                                }
                                Row {
                                    x: page.kind === "switch" ? 44 : 0
                                    spacing: 4
                                    Repeater {
                                        model: page.kinds.slice(0, 5)
                                        KindKey {
                                            required property var modelData
                                            small: true
                                            width: 40
                                            entry: modelData
                                            on: stepCard.model.kind === modelData.id
                                            onClicked: if (!on) { steps.set(stepCard.index, { kind: modelData.id, command: "" }); page.count() }
                                        }
                                    }
                                }
                                Row {
                                    visible: page.kind === "several"
                                    anchors.right: parent.right
                                    IconButton { visible: stepCard.index > 0; iconName: "up"; tip: "Earlier"; onClicked: steps.move(stepCard.index, stepCard.index - 1, 1) }
                                    IconButton { iconName: "close"; tip: "Remove"; onClicked: { steps.remove(stepCard.index); page.count() } }
                                }
                            }
                            Deed {
                                width: parent.width
                                several: true
                                kind: stepCard.model.kind
                                value: stepCard.model.command
                                onChanged: value => { steps.setProperty(stepCard.index, "command", value); page.count() }
                                onPicked: (name, icon) => { if (stepCard.index === 0) page.suggest(name, icon) }
                            }
                            Row {
                                visible: page.kind === "several" && stepCard.index < steps.count - 1
                                spacing: 10
                                Text { anchors.verticalCenter: parent.verticalCenter; text: "Then wait"; color: Theme.textDim; font.pixelSize: 13 }
                                Choice {
                                    options: [{ id: 0, text: "Not at all" }, { id: 300, text: "0.3 s" }, { id: 1000, text: "1 s" }, { id: 3000, text: "3 s" }, { id: 10000, text: "10 s" }]
                                    chosen: stepCard.model.wait
                                    onPicked: id => steps.setProperty(stepCard.index, "wait", id)
                                }
                            }
                        }
                    }
                }
                TextButton { visible: page.kind === "several" && steps.count < 20; text: "Add a step"; iconName: "plus"; onClicked: steps.append({ kind: "keys", command: "", wait: 0 }) }
                Row {
                    visible: settings.deckPages.length > 1
                    spacing: 10
                    Text { anchors.verticalCenter: parent.verticalCenter; text: "On the page"; color: Theme.textDim; font.pixelSize: 14 }
                    Choice { options: settings.deckPages.map(p => ({ id: p.id, text: p.name })); chosen: page.where; onPicked: id => page.where = id }
                }
                Toggle { id: askField; width: parent.width; text: "Ask on the phone before it is done" }
            }
        }
    }
    Row {
        id: buttons
        height: 62
        anchors { right: parent.right; rightMargin: 24; bottom: parent.bottom }
        spacing: 8
        TextButton { anchors.verticalCenter: parent.verticalCenter; flat: true; text: "Try it"; iconName: "play"; enabled: page.possible; onClicked: commands.tryOut(page.entry()) }
        TextButton { anchors.verticalCenter: parent.verticalCenter; text: "Cancel"; onClicked: page.closed() }
        TextButton { id: save; anchors.verticalCenter: parent.verticalCenter; text: "Save"; emphasized: true; enabled: page.possible; onClicked: { commands.save(page.id, page.entry()); page.closed() } }
    }
}
