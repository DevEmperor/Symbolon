import QtQuick

Page {
    id: page
    title: "Settings"

    component Switch: Toggle {
        property string key
        width: parent.width
        checked: settings[key]
        onClicked: settings[key] = checked
    }
    // Names in a row, each with a button that takes it off the list
    component Names: Column {
        id: names
        property string key
        property string title
        readonly property var entries: settings[key]
        width: parent.width
        visible: entries.length > 0
        Repeater {
            model: names.entries
            Line {
                id: name
                required property string modelData
                text: modelData
                detail: names.title
                clickable: false
                TextButton {
                    implicitHeight: 32
                    flat: true
                    text: "Allow again"
                    onClicked: settings.setListed(names.key, name.modelData, false)
                }
            }
        }
    }

    Heading { text: "Files and clipboard"; topPadding: 0 }
    Line {
        text: "Save received files in"
        detail: settings.downloadFolder.length ? settings.downloadFolder : app.usualFolder
        clickable: false
        TextButton {
            visible: settings.downloadFolder.length > 0
            implicitHeight: 32
            flat: true
            text: "Reset"
            onClicked: settings.downloadFolder = ""
        }
        TextButton {
            implicitHeight: 32
            text: "Choose folder"
            onClicked: app.chooseDownloadFolder()
        }
    }
    Switch { key: "askWhereToSave"; text: "Ask every time where to save"; detail: "The notification about a new file always offers another folder as well" }
    Switch { key: "openLinks"; text: "Open links from the phone at once" }
    Switch { key: "clipboardToPhone"; text: "Copy to the phone's clipboard as well"; detail: "Passwords from password managers are left out" }
    Switch { key: "clipboardFromPhone"; text: "Take over the clipboard of the phone" }
    Switch { visible: app.dolphin; key: "showInDolphin"; text: "Show the phone in the sidebar of Dolphin"; detail: "While it is connected and allows access to its files" }

    Heading { text: "Shown on this PC" }
    Switch { key: "showNotifications"; text: "Notifications of the phone" }
    Names { visible: settings.showNotifications && entries.length > 0; key: "quietApps"; title: "No pop-ups" }
    Switch { key: "showCalls"; text: "Incoming calls" }
    Switch { key: "pauseOnCall"; text: "Pause music during a call" }
    Switch { key: "phoneMedia"; text: "Music of the phone in the media controls"; detail: "Media keys and the player of the panel work with it" }
    Switch { key: "lowBattery"; text: "Tell me when the battery of the phone is nearly empty" }

    Heading { text: "Shown on the phone" }
    Switch { key: "notificationsToPhone"; text: "Notifications of this PC" }
    Switch { visible: settings.notificationsToPhone; key: "notificationsOnlyLocked"; text: "Only while the screen is locked" }
    Repeater {
        model: settings.notificationsToPhone ? settings.seenPcApps : []
        Toggle {
            required property string modelData
            width: parent.width
            text: modelData
            checked: settings.quietPcApps.indexOf(modelData) < 0
            onClicked: settings.setListed("quietPcApps", modelData, !checked)
        }
    }

    Heading { text: "What the phone may do" }
    Toggle {
        width: parent.width
        text: "Move the mouse and type"
        checked: !app.paused
        onClicked: app.paused = !checked
    }
    Switch { key: "allowBrowsing"; text: "Look through my home folder"; detail: "Hidden files and everything outside of it stay invisible" }
    Switch { key: "allowPower"; text: "Restart, shut down, put to sleep"; detail: "Locking the screen always works" }
    Switch { key: "allowUnlock"; text: "Unlock the screen"; detail: "Whoever can open Symbolon on the phone can then unlock this PC without its password" }
    Repeater {
        model: app.phones
        Toggle {
            required property var modelData
            width: parent.width
            enabled: modelData.terminal.allowed || modelData.terminal.wanted
            opacity: enabled ? 1 : 0.6
            text: app.phones.length > 1 ? "Open a terminal on " + modelData.name : "Open a terminal"
            detail: enabled ? "With the fingerprint or the PIN of the phone, it can do everything that you can do here"
                            : "To allow it, open the terminal on the phone first"
            checked: modelData.terminal.allowed
            onClicked: modelData.terminal.allow(checked)
        }
    }

    Heading { text: "This program" }
    Toggle {
        width: parent.width
        text: "Start when I log in"
        checked: app.autostart
        onClicked: app.autostart = checked
    }
    Switch { key: "keepAwake"; text: "Keep the screen on while the phone controls the mouse" }

    Heading { text: "Paired phones" }
    Repeater {
        model: app.phones
        Line {
            id: entry
            required property var modelData
            text: modelData.name
            detail: modelData.connected ? "Connected" : app.lastSeen(modelData.id)
            iconName: "phone"
            iconColor: modelData.connected ? Theme.accent : Theme.textDim
            clickable: false
            IconButton {
                iconName: "trash"
                tip: "Remove phone"
                onClicked: {
                    remove.phone = entry.modelData.id
                    remove.title = "Remove " + entry.modelData.name + "?"
                    remove.open()
                }
            }
        }
    }
    Item { width: 1; height: 6 }
    TextButton {
        text: "Pair another phone"
        iconName: "plus"
        onClicked: app.openPairing()
    }
    Note {
        topPadding: 22
        text: "Symbolon " + app.version + ", address of this PC: " + app.address
    }

    Dialog {
        id: remove
        property string phone
        text: "To use it again, you have to pair it once more"
        accept: "Remove"
        onAccepted: app.forget(phone)
    }
}
