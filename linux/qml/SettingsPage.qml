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

    Heading { text: "Sharing"; topPadding: 0 }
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
    Switch { key: "openLinks"; text: "Open links from the phone at once" }
    Switch { key: "clipboardToPhone"; text: "Copy to the phone's clipboard as well"; detail: "Passwords from password managers are left out." }
    Switch { key: "clipboardFromPhone"; text: "Take over the clipboard of the phone" }

    Heading { text: "Phone" }
    Switch { key: "lowBattery"; text: "Tell me when its battery is nearly empty" }

    Heading { text: "This program" }
    Toggle {
        width: parent.width
        text: "Start when I log in"
        checked: app.autostart
        onClicked: app.autostart = checked
    }
    Toggle {
        width: parent.width
        text: "Pause mouse and keyboard"
        detail: "The phone cannot move or type anything until you switch this off."
        checked: app.paused
        onClicked: app.paused = checked
    }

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
        text: "To use it again, you have to pair it once more."
        accept: "Remove"
        onAccepted: app.forget(phone)
    }
}
