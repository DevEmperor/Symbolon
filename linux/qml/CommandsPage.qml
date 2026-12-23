import QtQuick

// Commands of this PC that the phone may start
Page {
    id: page
    readonly property var list: settings.commands
    title: "Commands"
    tools: TextButton {
        visible: page.list.length > 0
        implicitHeight: 32
        text: "Add"
        iconName: "plus"
        onClicked: page.edit(null)
    }

    function edit(entry) {
        editor.id = entry ? entry.id : ""
        editor.title = entry ? "Edit command" : "New command"
        nameField.text = entry ? entry.name : ""
        commandField.text = entry ? entry.command : ""
        askField.checked = entry ? entry.ask : false
        editor.open()
    }

    Item { visible: page.list.length === 0; width: 1; height: 120 }
    Empty {
        visible: page.list.length === 0
        title: "No commands yet"
        text: "A command that you add here appears on the phone with its name. One tap there runs it on this PC and shows what it answers."
        action: "Add command"
        onClicked: page.edit(null)
    }
    Repeater {
        model: page.list
        Line {
            id: entry
            required property var modelData
            required property int index
            text: modelData.name
            detail: modelData.command
            iconName: "command"
            onClicked: page.edit(modelData)
            IconButton {
                id: more
                iconName: "more"
                tip: "More"
                onClicked: {
                    menu.entry = entry.modelData
                    menu.first = entry.index === 0
                    menu.last = entry.index === page.list.length - 1
                    menu.popup(more, more.width - menu.implicitWidth, more.height)
                }
            }
        }
    }
    Note {
        visible: page.list.length > 0
        topPadding: 14
        width: parent.width
        text: "The phone can only run what is written here."
    }

    PopupMenu {
        id: menu
        property var entry: ({})
        property bool first
        property bool last
        PopupItem { text: "Edit"; onTriggered: page.edit(menu.entry) }
        PopupItem { visible: !menu.first; text: "Move up"; onTriggered: commands.move(menu.entry.id, -1) }
        PopupItem { visible: !menu.last; text: "Move down"; onTriggered: commands.move(menu.entry.id, 1) }
        PopupItem { text: "Remove"; onTriggered: commands.remove(menu.entry.id) }
    }
    Dialog {
        id: editor
        property string id
        accept: "Save"
        possible: nameField.text.trim().length > 0 && commandField.text.trim().length > 0
        onOpened: nameField.forceActiveFocus()
        onAccepted: commands.save(id, nameField.text, commandField.text, askField.checked)
        Field {
            id: nameField
            width: parent.width
            placeholderText: "Name"
            onAccepted: commandField.forceActiveFocus()
        }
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
        Toggle {
            id: askField
            width: parent.width
            text: "Ask on the phone before it runs"
        }
    }
}
