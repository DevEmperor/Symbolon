import QtQuick
import QtQuick.Controls.Basic
import Symbolon

// Rules: two halves that belong together. On the left what has to happen, on the right what follows from it, each in the
// colour of the device it is about
Item {
    id: page
    // the rule that is being written, or nothing
    property var draft: null
    property string draftId

    readonly property var causes: [
        { id: "away", side: "phone", icon: "phone", text: "The phone is away", amounts: [1, 3, 5, 10, 30], amount: 3, unit: "min" },
        { id: "connected", side: "phone", icon: "home", text: "The phone is back" },
        { id: "call", side: "phone", icon: "call", text: "The phone rings" },
        { id: "notification", side: "phone", icon: "bell", text: "A notification arrives" },
        { id: "battery", side: "phone", icon: "bolt", text: "The battery is low", amounts: [10, 15, 20, 30, 50], amount: 20, unit: "%" },
        { id: "full", side: "phone", icon: "check", text: "The battery is full", amounts: [80, 90, 100], amount: 80, unit: "%" },
        { id: "plugged", side: "phone", icon: "flash", text: "The phone is charging" },
        { id: "unplugged", side: "phone", icon: "minimize", text: "The phone is taken off the charger" },
        { id: "locked", side: "pc", icon: "lock", text: "This PC is locked" },
        { id: "unlocked", side: "pc", icon: "unlock", text: "This PC is unlocked" },
        { id: "time", side: "pc", icon: "clock", text: "At a certain time", amount: 1380 }
    ]
    readonly property var weekdays: ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]
    function clock(minutes) { return String(Math.floor(minutes / 60)).padStart(2, "0") + ":" + String(minutes % 60).padStart(2, "0") }
    function dayText(days) {
        const list = (days ?? "").split("").sort().join("")
        return list.length === 0 || list.length === 7 ? "every day" : list === "12345" ? "on workdays" : list === "67" ? "at the weekend"
            : "on " + list.split("").map(d => list.length === 1 ? weekdays[d - 1] : weekdays[d - 1].slice(0, 3)).join(", ")
    }
    readonly property var effects: [
        { id: "lock", side: "pc", icon: "lock", text: "Lock this PC" },
        { id: "pause", side: "pc", icon: "pause", text: "Pause the music" },
        { id: "mute", side: "pc", icon: "muted", text: "Mute this PC" },
        { id: "screen-off", side: "pc", icon: "monitor", text: "Turn off the screen" },
        { id: "sleep", side: "pc", icon: "moon", text: "Put this PC to sleep" },
        { id: "command", side: "pc", icon: "deck", text: "Press a button of the deck" },
        { id: "message", side: "pc", icon: "message", text: "Show a message" },
        { id: "ringer", side: "phone", icon: "vibrate", text: "Set the ringer of the phone", values: [{ id: "silent", text: "Silent" }, { id: "vibrate", text: "Vibrate" }, { id: "normal", text: "Sound" }], value: "silent" },
        { id: "dnd", side: "phone", icon: "bell-off", text: "Do not disturb on the phone", values: [{ id: "on", text: "On" }, { id: "off", text: "Off" }], value: "on" }
    ]
    readonly property var ideas: [
        { when: "away", amount: 3, act: "lock", value: "" },
        { when: "unlocked", act: "ringer", value: "vibrate" },
        { when: "locked", act: "ringer", value: "normal" },
        { when: "full", amount: 80, act: "message", value: "The phone can be unplugged" },
        { when: "time", amount: 1380, days: "", act: "ringer", value: "silent" }
    ].filter(idea => !rules.list.some(r => r.when === idea.when && r.act === idea.act))

    function cause(rule) { return causes.find(c => c.id === rule.when) ?? causes[0] }
    function effect(rule) { return effects.find(e => e.id === rule.act) ?? effects[0] }
    function causeText(rule) {
        switch (rule.when) {
        case "away": return "The phone is away for " + (rule.amount === 1 ? "a minute" : rule.amount + " minutes")
        case "battery": return "The battery falls to " + rule.amount + "%"
        case "full": return "The battery reaches " + rule.amount + "%"
        case "notification": return (rule.app ? rule.app + " sends a notification" : "A notification arrives") + (rule.words ? " with “" + rule.words + "”" : "")
        case "time": return "It is " + clock(rule.amount) + " " + dayText(rule.days)
        }
        return cause(rule).text
    }
    function effectText(rule) {
        const command = rule.act === "command" ? settings.commands.find(c => c.id === rule.value) : null
        switch (rule.act) {
        case "command": return command ? "Press “" + command.name + "”" : "Press a button that is gone"
        case "message": return rule.value ? "Say “" + rule.value + "”" : "Show a message"
        case "ringer": return rule.value === "silent" ? "Silence the phone" : rule.value === "vibrate" ? "Let the phone only vibrate" : "Turn on the sound of the phone"
        case "dnd": return rule.value === "on" ? "Turn on do not disturb" : "Turn off do not disturb"
        }
        return effect(rule).text
    }
    function open(rule, id) {
        draftId = id ?? ""
        draft = Object.assign({ when: "away", amount: 3, days: "", app: "", words: "", act: "lock", value: "" }, rule ?? {})
        appField.text = draft.app ?? ""
        wordsField.text = draft.words ?? ""
        valueField.text = draft.act === "message" ? draft.value ?? "" : ""
        editor.contentY = 0
    }
    function change(values) { draft = Object.assign({}, draft, values) }
    readonly property bool possible: draft !== null && (draft.when !== "notification" || (draft.app + draft.words).trim().length > 0)
        && (draft.act !== "command" || settings.commands.some(c => c.id === draft.value)) && !(draft.when === "away" && effect(draft).side === "phone")

    // The two halves of a rule
    component Pair: Joint {
        id: pair
        property var rule
        property real size: 14
        readonly property var from: page.cause(rule)
        readonly property var to: page.effect(rule)
        points: app.current ? app.current.seam : []
        swing: 9
        corner: Theme.radiusCard
        leftColor: from.side === "pc" ? Theme.pc : Theme.phone
        rightColor: to.side === "pc" ? Theme.pc : Theme.phone
        Row {
            anchors { left: parent.left; leftMargin: 18; right: parent.right; rightMargin: 14; verticalCenter: parent.verticalCenter }
            spacing: 13
            Icon { id: fromIcon; anchors.verticalCenter: parent.verticalCenter; iconName: pair.from.icon; size: 22; color: pair.from.side === "pc" ? Theme.pcMark : Theme.phoneMark }
            Text {
                anchors.verticalCenter: parent.verticalCenter
                width: parent.width - fromIcon.width - parent.spacing
                text: page.causeText(pair.rule)
                textFormat: Text.PlainText
                color: Theme.text
                font { pixelSize: pair.size; weight: Font.DemiBold }
                wrapMode: Text.Wrap
                maximumLineCount: 3
                elide: Text.ElideRight
            }
        }
        rightContent: Row {
            anchors { left: parent.left; leftMargin: 10; right: parent.right; rightMargin: 14; verticalCenter: parent.verticalCenter }
            spacing: 13
            Icon { id: toIcon; anchors.verticalCenter: parent.verticalCenter; iconName: pair.to.icon; size: 22; color: pair.to.side === "pc" ? Theme.pcMark : Theme.phoneMark }
            Text {
                anchors.verticalCenter: parent.verticalCenter
                width: parent.width - toIcon.width - parent.spacing
                text: page.effectText(pair.rule)
                textFormat: Text.PlainText
                color: Theme.text
                font { pixelSize: pair.size; weight: Font.DemiBold }
                wrapMode: Text.Wrap
                maximumLineCount: 3
                elide: Text.ElideRight
            }
        }
    }

    // --- the rules ------------------------------------------------------------------------------------------
    Flickable {
        id: overview
        visible: page.draft === null
        anchors.fill: parent
        contentHeight: all.height + 24
        boundsBehavior: Flickable.StopAtBounds
        clip: true
        ScrollBar.vertical: Bar {}
        Column {
            id: all
            x: 26
            width: Math.min(parent.width - 46, 860)
            spacing: 8
            Repeater {
                model: SyncedList { key: "id"; list: rules.list }
                Item {
                    id: entry
                    required property var modelData
                    width: all.width
                    height: 78
                    TapHandler { acceptedButtons: Qt.RightButton; onTapped: menu.show(entry.modelData, null) }
                    AbstractButton {
                        id: body
                        anchors { left: parent.left; right: tools.left; rightMargin: 6; top: parent.top; bottom: parent.bottom }
                        hoverEnabled: true
                        padding: 0
                        opacity: entry.modelData.on ? 1 : 0.5
                        Behavior on opacity { NumberAnimation { duration: Theme.animFast } }
                        Accessible.name: page.causeText(entry.modelData) + ", " + page.effectText(entry.modelData)
                        onClicked: page.open(entry.modelData, entry.modelData.id)
                        background: Rectangle { visible: body.visualFocus; anchors { fill: parent; margins: -3 } color: "transparent"; radius: Theme.radiusCard + 3; border { width: 2; color: Theme.accent } }
                        contentItem: Pair { rule: entry.modelData; closed: entry.modelData.on; gap: 8 }
                    }
                    Row {
                        id: tools
                        anchors { right: parent.right; verticalCenter: parent.verticalCenter }
                        IconButton {
                            id: more
                            iconName: "more"
                            tip: entry.modelData.last ? "Last time: " + entry.modelData.last : "More"
                            onClicked: menu.show(entry.modelData, more)
                        }
                        Toggle {
                            anchors.verticalCenter: parent.verticalCenter
                            width: 40
                            Accessible.name: "Use this rule"
                            checked: entry.modelData.on
                            onClicked: rules.turn(entry.modelData.id, checked)
                        }
                    }
                }
            }
            Text {
                visible: page.ideas.length > 0
                topPadding: rules.list.length > 0 ? 18 : 4
                bottomPadding: 2
                text: rules.list.length > 0 ? "Ideas" : "What the phone and this PC can do for each other by themselves"
                color: Theme.textDim
                font.pixelSize: 14
            }
            Repeater {
                model: page.ideas
                AbstractButton {
                    id: idea
                    required property var modelData
                    width: all.width - 90
                    height: 66
                    hoverEnabled: true
                    padding: 0
                    opacity: hovered || visualFocus ? 1 : 0.72
                    Behavior on opacity { NumberAnimation { duration: Theme.animFast } }
                    Accessible.name: "Add: " + page.causeText(modelData) + ", " + page.effectText(modelData)
                    onClicked: rules.save("", modelData)
                    background: null
                    contentItem: Pair { rule: idea.modelData; closed: idea.hovered; gap: 10 }
                    IconButton { anchors { left: parent.right; leftMargin: 8; verticalCenter: parent.verticalCenter }  iconName: "plus"; tip: "Add this rule"; onClicked: rules.save("", idea.modelData) }
                }
            }
        }
    }
    PopupMenu {
        id: menu
        property var rule: ({})
        function show(which, button) {
            rule = which
            if (button)
                popup(button, button.width - implicitWidth, button.height)
            else
                popup()
        }
        PopupItem { text: "Edit"; iconName: "edit"; onTriggered: page.open(menu.rule, menu.rule.id) }
        PopupItem { text: "Remove"; iconName: "trash"; onTriggered: rules.remove(menu.rule.id) }
    }

    // --- one of them ----------------------------------------------------------------------------------------
    Flickable {
        id: editor
        visible: page.draft !== null
        anchors { left: parent.left; right: parent.right; top: parent.top; bottom: buttons.top }
        contentHeight: form.height + 20
        boundsBehavior: Flickable.StopAtBounds
        clip: true
        ScrollBar.vertical: Bar {}
        readonly property bool narrow: width < 620

        component Way: AbstractButton {
            id: way
            property var entry
            property bool on
            width: parent.width
            height: 42
            hoverEnabled: true
            Accessible.role: Accessible.RadioButton
            Accessible.name: entry.text
            Accessible.checked: on
            background: Rectangle {
                radius: 12
                color: way.on ? (way.entry.side === "pc" ? Theme.pc : Theme.phone) : way.hovered ? Theme.surface : "transparent"
                border { width: way.visualFocus ? 2 : 0; color: Theme.accent }
                Behavior on color { ColorAnimation { duration: Theme.animFast } }
            }
            contentItem: Item {
                Icon { id: sign; x: 8; anchors.verticalCenter: parent.verticalCenter; iconName: way.entry.icon; size: 19; color: way.entry.side === "pc" ? Theme.pcMark : Theme.phoneMark }
                Text {
                    anchors { left: sign.right; leftMargin: 13; right: parent.right; rightMargin: 6; verticalCenter: parent.verticalCenter }
                    text: way.entry.text
                    color: Theme.text
                    font { pixelSize: 14; weight: way.on ? Font.DemiBold : Font.Normal }
                    elide: Text.ElideRight
                }
            }
        }

        Column {
            id: form
            x: 26
            width: Math.min(parent.width - 46, 860)
            spacing: 18
            Pair { width: parent.width; height: 104; size: 16; rule: page.draft ?? page.ideas[0] ?? { when: "away", amount: 3, act: "lock" }; closed: page.possible; gap: 12 }
            Grid {
                width: parent.width
                columns: editor.narrow ? 1 : 2
                columnSpacing: 24
                rowSpacing: 18
                readonly property real part: editor.narrow ? width : (width - columnSpacing) / 2
                Column {
                    width: parent.part
                    spacing: 2
                    Text { text: "When"; color: Theme.textDim; font.pixelSize: 13; bottomPadding: 4; leftPadding: 8 }
                    Repeater {
                        model: page.causes
                        Column {
                            id: causeEntry
                            required property var modelData
                            readonly property bool on: page.draft !== null && page.draft.when === modelData.id
                            width: parent.width
                            Way { entry: causeEntry.modelData; on: causeEntry.on; onClicked: if (!on) page.change({ when: entry.id, amount: entry.amount ?? 0 }) }
                            Choice {
                                visible: causeEntry.on && causeEntry.modelData.amounts !== undefined
                                x: 8
                                topPadding: 6
                                bottomPadding: 8
                                options: (causeEntry.modelData.amounts ?? []).map(n => ({ id: n, text: n + (causeEntry.modelData.unit === "%" ? "%" : " min") }))
                                chosen: page.draft ? page.draft.amount : 0
                                onPicked: id => page.change({ amount: id })
                            }
                            Item {
                                visible: causeEntry.on && causeEntry.modelData.id === "notification"
                                width: parent.width
                                height: fields.height + 14
                                onVisibleChanged: if (visible) fields.parent = this
                            }
                            // the time and the days
                            Loader {
                                active: causeEntry.on && causeEntry.modelData.id === "time"
                                visible: active
                                x: 8
                                width: parent.width - 8
                                sourceComponent: Column {
                                    topPadding: 6
                                    bottomPadding: 10
                                    spacing: 10
                                    TimeField { minutes: page.draft ? page.draft.amount : 0; onPicked: minutes => page.change({ amount: minutes }) }
                                    Row {
                                        spacing: 5
                                        Repeater {
                                            model: page.weekdays
                                            AbstractButton {
                                                id: day
                                                required property string modelData
                                                required property int index
                                                readonly property string key: String(index + 1)
                                                readonly property string days: page.draft && page.draft.days ? page.draft.days : "1234567"
                                                readonly property bool on: days.indexOf(key) >= 0
                                                width: 36
                                                height: 34
                                                hoverEnabled: true
                                                Accessible.role: Accessible.CheckBox
                                                Accessible.name: modelData
                                                Accessible.checked: on
                                                onClicked: {
                                                    const next = on ? days.replace(key, "") : (days + key).split("").sort().join("")
                                                    page.change({ days: next.length === 7 ? "" : next.length === 0 ? days : next })
                                                }
                                                Tip { text: day.modelData; wanted: day.hovered }
                                                background: Rectangle { radius: 10; color: day.on ? Theme.pc : day.hovered ? Theme.surfaceHover : Theme.surface; border { width: day.visualFocus ? 2 : 0; color: Theme.accent } }
                                                contentItem: Text { text: day.modelData.slice(0, 2); color: day.on ? Theme.text : Theme.textDim; font { pixelSize: 13; weight: day.on ? Font.DemiBold : Font.Normal } horizontalAlignment: Text.AlignHCenter; verticalAlignment: Text.AlignVCenter }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Column {
                    width: parent.part
                    spacing: 2
                    Text { text: "Then"; color: Theme.textDim; font.pixelSize: 13; bottomPadding: 4; leftPadding: 8 }
                    Repeater {
                        model: page.effects.filter(e => rules.missing.indexOf(e.id) < 0 && !(page.draft !== null && page.draft.when === "away" && e.side === "phone"))
                        Column {
                            id: effectEntry
                            required property var modelData
                            readonly property bool on: page.draft !== null && page.draft.act === modelData.id
                            width: parent.width
                            Way {
                                entry: effectEntry.modelData
                                on: effectEntry.on
                                onClicked: if (!on) page.change({ act: entry.id, value: entry.id === "command" ? (settings.commands[0] ?? { id: "" }).id : entry.id === "message" ? valueField.text : entry.value ?? "" })
                            }
                            Choice {
                                visible: effectEntry.on && effectEntry.modelData.values !== undefined
                                x: 8
                                topPadding: 6
                                bottomPadding: 8
                                options: effectEntry.modelData.values ?? []
                                chosen: page.draft ? page.draft.value : ""
                                onPicked: id => page.change({ value: id })
                            }
                            Item {
                                visible: effectEntry.on && effectEntry.modelData.id === "message"
                                width: parent.width
                                height: valueField.height + 14
                                onVisibleChanged: if (visible) valueField.parent = this
                            }
                            Flow {
                                visible: effectEntry.on && effectEntry.modelData.id === "command"
                                x: 8
                                width: parent.width - 8
                                topPadding: 6
                                bottomPadding: 8
                                spacing: 6
                                Repeater {
                                    model: effectEntry.on && effectEntry.modelData.id === "command" ? settings.commands : []
                                    TextButton { required property var modelData; implicitHeight: 34; iconName: modelData.icon ?? "command"; text: modelData.name; emphasized: page.draft !== null && page.draft.value === modelData.id; onClicked: page.change({ value: modelData.id }) }
                                }
                                TextButton { visible: settings.commands.length === 0; implicitHeight: 34; text: "Add a button first"; iconName: "plus"; onClicked: app.page = "commands" }
                            }
                        }
                    }
                }
            }
        }
    }
    // these live outside of the lists, so that they keep what was typed in
    Item {
        visible: false
        Column {
            id: fields
            x: 8
            y: 6
            width: parent.width - 8
            spacing: 6
            Field { id: appField; width: parent.width; placeholderText: "App, as it is called on the phone"; onTextChanged: if (page.draft) page.change({ app: text.trim() }) }
            Field { id: wordsField; width: parent.width; placeholderText: "Words in it"; onTextChanged: if (page.draft) page.change({ words: text.trim() }) }
        }
        Field { id: valueField; x: 8; y: 6; width: parent.width - 8; placeholderText: "What it says"; onTextChanged: if (page.draft && page.draft.act === "message") page.change({ value: text.trim() }) }
    }
    Row {
        id: buttons
        visible: page.draft !== null
        height: visible ? 62 : 0
        anchors { right: parent.right; rightMargin: 24; bottom: parent.bottom }
        spacing: 8
        TextButton { anchors.verticalCenter: parent.verticalCenter; text: "Cancel"; onClicked: page.draft = null }
        TextButton { anchors.verticalCenter: parent.verticalCenter; text: "Save"; emphasized: true; enabled: page.possible; onClicked: { rules.save(page.draftId, page.draft); page.draft = null } }
    }
}
