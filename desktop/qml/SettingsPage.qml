import QtQuick
import QtQuick.Controls.Basic

// Settings in a few sections. Each begins with a picture that shows what its switches do at the moment.
Item {
    id: page
    readonly property var sections: [
        { id: "look", title: "Appearance", icon: "palette", part: lookPart },
        { id: "sharing", title: "Files and clipboard", icon: "folder", part: sharingPart },
        { id: "copies", title: "Copies of the phone", icon: "archive", part: copiesPart },
        { id: "notices", title: "Notifications and calls", icon: "bell", part: noticesPart },
        { id: "rights", title: "What the phone may do", icon: "unlock", part: rightsPart },
        { id: "phones", title: "Paired phones", icon: "phone", part: phonesPart },
        { id: "connection", title: "Connection", icon: "wifi", part: connectionPart },
        { id: "program", title: "This program", icon: "info", part: programPart }
    ]
    // "settings" or "settings/look"
    readonly property var section: sections.find(s => app.page.startsWith("settings/" + s.id)) ?? sections[0]
    readonly property bool narrow: width < 700

    component Switch: Toggle {
        property string key
        width: parent ? parent.width : 0
        checked: settings[key]
        onClicked: settings[key] = checked
    }
    component Group: Rectangle {
        default property alias content: rows.data
        width: parent.width
        height: rows.height + 16
        radius: Theme.radiusCard
        color: Theme.card
        Column { id: rows; x: 18; y: 8; width: parent.width - 36 }
    }
    component Band: Rectangle {
        width: parent.width
        height: 164
        radius: Theme.radiusCard + 2
        color: Theme.plate
        clip: true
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

    PageTitle { id: head; width: parent.width; title: page.narrow ? page.section.title : "Settings" }

    // --- the sections --------------------------------------------------------------------------------------
    Column {
        id: index
        anchors { left: parent.left; leftMargin: page.narrow ? 12 : 18; top: head.bottom; topMargin: 4 }
        width: page.narrow ? 48 : 218
        spacing: 2
        Repeater {
            model: page.sections
            AbstractButton {
                id: entry
                required property var modelData
                readonly property bool active: page.section.id === modelData.id
                width: index.width
                implicitHeight: 46
                hoverEnabled: true
                Accessible.role: Accessible.PageTab
                Accessible.name: modelData.title
                onClicked: app.page = "settings/" + modelData.id
                Tip { text: entry.modelData.title; beside: true; wanted: entry.hovered && page.narrow }
                background: Rectangle {
                    radius: 13
                    color: entry.active ? Theme.card : entry.pressed ? Theme.surfacePressed : entry.hovered ? Theme.surface : "transparent"
                    border { width: entry.visualFocus ? 2 : 0; color: Theme.accent }
                }
                contentItem: Item {
                    Rectangle {
                        id: plate
                        x: 8
                        anchors.verticalCenter: parent.verticalCenter
                        width: 30
                        height: 30
                        radius: 10
                        color: Theme.plate
                        Icon { anchors.centerIn: parent; iconName: entry.modelData.icon; size: 17; color: Theme.accent }
                    }
                    Text {
                        visible: !page.narrow
                        anchors { left: plate.right; leftMargin: 11; right: parent.right; rightMargin: 6; verticalCenter: parent.verticalCenter }
                        text: entry.modelData.title
                        color: entry.active ? Theme.text : Theme.textDim
                        font.pixelSize: 14
                        font.weight: Font.Medium
                        elide: Text.ElideRight
                    }
                }
            }
        }
    }

    Flickable {
        id: flick
        anchors { left: index.right; leftMargin: page.narrow ? 8 : 16; right: parent.right; top: head.bottom; bottom: parent.bottom }
        contentWidth: width
        contentHeight: part.height + 36
        boundsBehavior: Flickable.StopAtBounds
        clip: true
        ScrollBar.vertical: Bar {}
        Loader {
            id: part
            x: 4
            y: 4
            width: Math.min(flick.width - 24, 680)
            sourceComponent: page.section.part
            onLoaded: flick.contentY = 0
        }
    }

    // --- appearance ----------------------------------------------------------------------------------------
    Component {
        id: lookPart
        Column {
            spacing: 14
            Joint {
                width: parent.width
                height: 124
                points: app.current ? app.current.seam : undefined
                split: 0.5
                Column {
                    anchors { left: parent.left; leftMargin: 22; verticalCenter: parent.verticalCenter }
                    spacing: 6
                    Icon { iconName: "monitor"; size: 24; color: Theme.pcMark }
                    Text { text: "This PC"; color: Theme.text; font.pixelSize: 15; font.weight: Font.DemiBold }
                }
                rightContent: Column {
                    anchors { left: parent.left; leftMargin: 14; verticalCenter: parent.verticalCenter }
                    spacing: 6
                    Icon { iconName: "phone"; size: 24; color: Theme.phoneMark }
                    Text { text: "The phone"; color: Theme.text; font.pixelSize: 15; font.weight: Font.DemiBold }
                }
            }
            ThemeGrid { width: parent.width }
            TintStrip { visible: settings.theme === "own"; width: parent.width }
            Note { visible: settings.theme === "marble"; width: parent.width; text: "Marble takes the accent colour of your desktop" }
            Choice {
                options: [{ id: "system", text: "As the desktop", icon: "monitor" }, { id: "light", text: "Light", icon: "sun" }, { id: "dark", text: "Dark", icon: "moon" }]
                chosen: settings.appearance
                onPicked: id => settings.appearance = id
            }
            Group {
                Switch { key: "systemFont"; text: "Use the font of the desktop" }
                Switch { key: "lessMotion"; text: "Less movement"; detail: "Pages and lines change without gliding" }
            }
            Note { width: parent.width; text: "Pages in the list on the left. Hidden ones are still found with the search." }
            Rectangle {
                width: parent.width
                height: places.height + 28
                radius: Theme.radiusCard
                color: Theme.card
                Flow {
                    id: places
                    x: 14
                    y: 14
                    width: parent.width - 28
                    spacing: 8
                    Repeater {
                        model: Places.all.filter(place => place.fixed !== true)
                        TextButton {
                            required property var modelData
                            readonly property bool on: settings.hiddenPages.indexOf(modelData.page) < 0
                            implicitHeight: 36
                            text: modelData.text
                            iconName: on ? modelData.icon : "eye-off"
                            flat: !on
                            opacity: on ? 1 : 0.6
                            Accessible.checkable: true
                            Accessible.checked: on
                            onClicked: settings.setListed("hiddenPages", modelData.page, on)
                        }
                    }
                }
            }
        }
    }

    // --- files and clipboard -------------------------------------------------------------------------------
    Component {
        id: sharingPart
        Column {
            spacing: 14
            Band {
                // what is copied goes across, in the directions that are switched on
                Row {
                    anchors.centerIn: parent
                    spacing: 22
                    Rectangle {
                        width: 150
                        height: 92
                        radius: 14
                        color: Theme.pc
                        Icon { x: 14; y: 14; iconName: "monitor"; size: 20; color: Theme.pcMark }
                        Text { x: 14; y: 52; width: 122; text: "What you copy here"; color: Theme.text; font.pixelSize: 13; font.weight: Font.Medium; wrapMode: Text.WordWrap }
                    }
                    Column {
                        anchors.verticalCenter: parent.verticalCenter
                        spacing: 10
                        component Way: Row {
                            id: way
                            property bool on
                            property bool back
                            spacing: 5
                            layoutDirection: back ? Qt.RightToLeft : Qt.LeftToRight
                            opacity: on ? 1 : 0.25
                            Behavior on opacity { NumberAnimation { duration: Theme.anim } }
                            Repeater {
                                model: 3
                                Rectangle { required property int index; width: 7; height: 7; radius: 3.5; anchors.verticalCenter: parent.verticalCenter; color: way.back ? Theme.phoneMark : Theme.pcMark; opacity: 0.4 + index * 0.3 }
                            }
                            Icon { iconName: "forward"; rotation: way.back ? 180 : 0; size: 18; color: way.back ? Theme.phoneMark : Theme.pcMark }
                        }
                        Way { on: settings.clipboardToPhone }
                        Way { on: settings.clipboardFromPhone; back: true }
                    }
                    Rectangle {
                        width: 74
                        height: 116
                        anchors.verticalCenter: parent.verticalCenter
                        radius: 16
                        color: Theme.phone
                        Icon { anchors.centerIn: parent; iconName: "clipboard"; size: 24; color: Theme.phoneMark }
                    }
                }
            }
            Group {
                Switch { key: "clipboardToPhone"; text: "Copy to the phone's clipboard as well"; detail: "Passwords from password managers are left out" }
                Switch { key: "clipboardFromPhone"; text: "Take over the clipboard of the phone" }
                Switch { key: "clipHistory"; text: "Remember what was copied"; detail: "Kept on this PC only, the page Clipboard shows it" }
                Line {
                    visible: settings.clipHistory
                    text: "How much is remembered"
                    clickable: false
                    Choice { options: [{ id: 20, text: "20" }, { id: 50, text: "50" }, { id: 200, text: "200" }]; chosen: settings.clipCount; onPicked: id => settings.clipCount = id }
                }
            }
            Group {
                Line {
                    text: "Save received files in"
                    detail: settings.downloadFolder.length ? settings.downloadFolder : app.usualFolder
                    clickable: false
                    TextButton { visible: settings.downloadFolder.length > 0; implicitHeight: 34; flat: true; text: "Reset"; onClicked: settings.downloadFolder = "" }
                    TextButton { implicitHeight: 34; text: "Choose folder"; onClicked: app.chooseDownloadFolder() }
                }
                Switch { key: "askWhereToSave"; text: "Ask every time where to save"; detail: "The notification about a new file always offers another folder as well" }
                Switch { key: "openLinks"; text: "Open links from the phone at once" }
                Line {
                    text: "When the phone is away"
                    detail: settings.waitFor == 0 ? "Nothing can be sent until it is back" : "Files, links and texts wait this long and are sent as soon as it is back"
                    clickable: false
                }
                Item {
                    width: parent.width
                    height: 46
                    Choice { options: [{ id: 0, text: "Do not wait" }, { id: 1, text: "1 hour" }, { id: 24, text: "1 day" }, { id: 168, text: "1 week" }, { id: -1, text: "Always" }]; chosen: settings.waitFor; onPicked: id => settings.waitFor = id }
                }
                Switch { visible: app.dolphin; key: "showInDolphin"; text: "Show the phone in the sidebar of Dolphin"; detail: "While it is connected and allows access to its files" }
            }
            Group {
                Switch { key: "showNewPhotos"; text: "Show new photos and screenshots"; detail: "A pop-up with the picture and buttons to save or copy it" }
                Switch { key: "copyScreenshots"; text: "Copy new screenshots to the clipboard"; detail: "Ready to be pasted a moment after they are taken" }
            }
        }
    }

    // --- copies --------------------------------------------------------------------------------------------
    Component {
        id: copiesPart
        Column {
            id: copies
            readonly property var phone: app.current
            readonly property var kinds: [
                { what: "contacts", title: "Contacts", icon: "person", need: "contacts", more: "One file that any address book can read" },
                { what: "messages", title: "Messages", icon: "message", need: "sms", more: "All text messages, without pictures" },
                { what: "calls", title: "Calls", icon: "call", need: "calls", more: "The whole list, with names and times" }
            ]
            spacing: 14
            Band {
                // what lies on this PC already stands in full colour
                Row {
                    anchors.centerIn: parent
                    spacing: 26
                    PhoneDrawing { height: 118; width: implicitWidth; phone: copies.phone }
                    Row {
                        anchors.verticalCenter: parent.verticalCenter
                        spacing: 10
                        Repeater {
                            model: [{ what: "photos", icon: "photos" }].concat(copies.kinds)
                            Rectangle {
                                id: sheet
                                required property var modelData
                                readonly property bool saved: copies.phone !== null && (modelData.what === "photos" ? copies.phone.photos.backup.on : modelData.what in (settings.copies[copies.phone.id] ?? {}))
                                width: 60
                                height: 76
                                radius: 12
                                color: Theme.card
                                opacity: saved ? 1 : 0.45
                                Behavior on opacity { NumberAnimation { duration: Theme.anim } }
                                Icon { anchors.centerIn: parent; iconName: sheet.modelData.icon; size: 24; color: Theme.accent }
                                Rectangle {
                                    visible: sheet.saved
                                    anchors { right: parent.right; bottom: parent.bottom; margins: -5 }
                                    width: 22
                                    height: 22
                                    radius: 11
                                    color: Theme.accent
                                    Icon { anchors.centerIn: parent; iconName: "check"; size: 14; color: Theme.card }
                                }
                            }
                        }
                    }
                }
            }
            Group {
                visible: copies.phone !== null
                Line {
                    iconName: "photos"
                    iconColor: Theme.accent
                    plate: Theme.plate
                    text: "Photos and videos"
                    detail: copies.phone && copies.phone.photos.backup.on ? copies.phone.photos.backup.text : "New ones can be copied to this PC by themselves"
                    clickable: false
                    TextButton { implicitHeight: 34; text: "Open"; onClicked: app.page = "photos/copy" }
                }
                Repeater {
                    model: copies.phone ? copies.kinds : []
                    Line {
                        id: kind
                        required property var modelData
                        readonly property var maker: copies.phone.copies
                        readonly property bool making: maker.making === modelData.what
                        readonly property string can: copies.phone.can[modelData.need] ?? "yes"
                        iconName: modelData.icon
                        iconColor: Theme.accent
                        plate: Theme.plate
                        text: modelData.title
                        detail: maker.state[modelData.what] || modelData.more
                        clickable: false
                        TextButton {
                            implicitHeight: 34
                            enabled: copies.phone.connected && kind.maker.making === ""
                            text: kind.making ? "Saving" : kind.can === "permission" ? "Ask on the phone" : "Save a copy"
                            onClicked: kind.can === "permission" ? copies.phone.askFor(kind.modelData.need) : kind.maker.make(kind.modelData.what)
                        }
                    }
                }
            }
            Note { width: parent.width; text: copies.phone && !copies.phone.connected ? copies.phone.name + " is not connected" : "The files land where received files are saved. The app SMS Backup & Restore can put messages and calls back onto a phone." }
        }
    }

    // --- notifications and calls ---------------------------------------------------------------------------
    Component {
        id: noticesPart
        Column {
            spacing: 14
            Band {
                // how something from the phone appears here
                Rectangle {
                    anchors { horizontalCenter: parent.horizontalCenter; top: parent.top; topMargin: 26 }
                    width: Math.min(parent.width - 60, 360)
                    height: 72
                    radius: 14
                    color: Theme.card
                    opacity: settings.showNotifications ? 1 : 0.35
                    Behavior on opacity { NumberAnimation { duration: Theme.anim } }
                    Rectangle { id: face; x: 14; anchors.verticalCenter: parent.verticalCenter; width: 40; height: 40; radius: 12; color: Theme.phone; Icon { anchors.centerIn: parent; iconName: "message"; size: 20; color: Theme.phoneMark } }
                    Column {
                        anchors { left: face.right; leftMargin: 13; right: parent.right; rightMargin: 14; verticalCenter: parent.verticalCenter }
                        spacing: 2
                        Text { text: "Miriam"; color: Theme.text; font.pixelSize: 14; font.weight: Font.DemiBold }
                        Text { width: parent.width; text: settings.showNotifications ? "Shall I bring the cake tomorrow?" : "Stays on the phone"; color: Theme.textDim; font.pixelSize: 13; elide: Text.ElideRight }
                    }
                }
                Row {
                    anchors { horizontalCenter: parent.horizontalCenter; bottom: parent.bottom; bottomMargin: 16 }
                    spacing: 18
                    component Sign: Row {
                        property alias icon: symbol.iconName
                        property alias text: word.text
                        property bool on
                        spacing: 7
                        opacity: on ? 1 : 0.35
                        Icon { id: symbol; size: 17; color: Theme.accent }
                        Text { id: word; color: Theme.text; font.pixelSize: 13 }
                    }
                    Sign { icon: "call"; text: "Calls"; on: settings.showCalls }
                    Sign { icon: "music"; text: "Music"; on: settings.phoneMedia }
                    Sign { icon: "bolt"; text: "Battery"; on: settings.lowBattery }
                }
            }
            Group {
                Switch { key: "showNotifications"; text: "Show notifications of the phone" }
                Names { visible: settings.showNotifications && entries.length > 0; key: "quietApps"; title: "No pop-ups" }
                Names { visible: entries.length > 0; key: "hiddenApps"; title: "Not shown on this PC" }
                Switch { visible: settings.showNotifications; key: "quietLocked"; text: "No pop-ups while this PC is locked" }
                Switch { key: "showLive"; text: "Show what is running on the phone"; detail: "Deliveries, routes, timers and downloads with their progress" }
                Switch { key: "showCalls"; text: "Show incoming calls" }
                Switch { key: "pauseOnCall"; text: "Pause music during a call" }
                Switch { key: "phoneMedia"; text: "Music of the phone in the media controls"; detail: "Media keys and the player of the panel work with it" }
            }
            Group {
                Switch { key: "lowBattery"; text: "Tell me when the battery of the phone runs low" }
                Line {
                    visible: settings.lowBattery
                    clickable: false
                    text: "Low means"
                    Choice { options: [10, 15, 20, 30].map(n => ({ id: n, text: n + "%" })); chosen: settings.lowBatteryAt; onPicked: id => settings.lowBatteryAt = id }
                }
                Switch { key: "fullBattery"; text: "Tell me when the phone is charged" }
                Line {
                    visible: settings.fullBattery
                    clickable: false
                    text: "Charged means"
                    Choice { options: [80, 90, 100].map(n => ({ id: n, text: n + "%" })); chosen: settings.fullBatteryAt; onPicked: id => settings.fullBatteryAt = id }
                }
            }
            Group {
                Switch { key: "notificationsToPhone"; text: "Show notifications of this PC on the phone" }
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
            }
        }
    }

    // --- what the phone may do -----------------------------------------------------------------------------
    Component {
        id: rightsPart
        Column {
            spacing: 14
            Band {
                id: rights
                readonly property bool terminal: app.phones.some(p => p.terminal.allowed)
                // this PC, and the doors that are open
                Row {
                    anchors.centerIn: parent
                    spacing: 10
                    Repeater {
                        model: [
                            { icon: "touchpad", text: "Mouse", on: !app.paused }, { icon: "monitor", text: "Screen", on: settings.allowScreen }, { icon: "webcam", text: "Camera", on: settings.allowCamera }, { icon: "folder", text: "Files", on: settings.allowBrowsing }, { icon: "power", text: "Power", on: settings.allowPower },
                            { icon: "unlock", text: "Unlock", on: settings.allowUnlock }, { icon: "terminal", text: "Terminal", on: rights.terminal }
                        ]
                        Rectangle {
                            id: door
                            required property var modelData
                            width: Math.min(84, (rights.width - 100) / 7)
                            height: 100
                            radius: 14
                            color: modelData.on ? Theme.card : "transparent"
                            border { width: modelData.on ? 0 : 1.5; color: Theme.accent }
                            opacity: modelData.on ? 1 : 0.45
                            Behavior on opacity { NumberAnimation { duration: Theme.anim } }
                            Icon { anchors { horizontalCenter: parent.horizontalCenter; top: parent.top; topMargin: 24 } iconName: door.modelData.on || door.modelData.icon === "terminal" ? door.modelData.icon : door.modelData.icon === "unlock" ? "lock" : door.modelData.icon; size: 24; color: Theme.accent }
                            Text { anchors { horizontalCenter: parent.horizontalCenter; bottom: parent.bottom; bottomMargin: 16 } text: door.modelData.text; color: Theme.text; font.pixelSize: 12; font.weight: Font.Medium }
                        }
                    }
                }
            }
            Group {
                Toggle { width: parent.width; text: "Move the mouse and type"; checked: !app.paused; onClicked: app.paused = !checked }
                Switch { key: "allowScreen"; text: "See the screen and hear the sound of this PC"; detail: "A phone that asks for the first time has to be let in here" }
                Repeater {
                    model: settings.allowScreen ? app.phones : []
                    Toggle {
                        required property var modelData
                        width: parent.width
                        visible: modelData.pcScreen.allowed
                        text: modelData.name + " does not have to ask"
                        checked: modelData.pcScreen.allowed
                        onClicked: modelData.pcScreen.forbid()
                    }
                }
                Switch { key: "allowCamera"; text: "See through the camera of this PC"; detail: "Every phone has to be let in here as well" }
                Repeater {
                    model: settings.allowCamera ? app.phones : []
                    Toggle {
                        required property var modelData
                        width: parent.width
                        visible: modelData.pcScreen.mayLook
                        text: modelData.name + " does not have to ask"
                        checked: modelData.pcScreen.mayLook
                        onClicked: modelData.pcScreen.forbidCamera()
                    }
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
                        detail: enabled ? "With the fingerprint or the PIN of the phone, it can do everything that you can do here" : "To allow it, open the terminal on the phone first"
                        checked: modelData.terminal.allowed
                        onClicked: modelData.terminal.allow(checked)
                    }
                }
            }
            Group { Switch { key: "keepAwake"; text: "Keep the screen on while the phone controls the mouse" } }
        }
    }

    // --- phones --------------------------------------------------------------------------------------------
    Component {
        id: phonesPart
        Column {
            spacing: 14
            Repeater {
                model: app.phones
                Joint {
                    id: pair
                    required property var modelData
                    width: parent.width
                    height: 132
                    points: modelData.seam
                    closed: modelData.connected
                    split: 0.3
                    swing: 8
                    Icon { anchors.centerIn: parent; iconName: "monitor"; size: 30; color: Theme.pcMark }
                    rightContent: Item {
                        anchors { fill: parent; margins: 18; leftMargin: 14 }
                        PhoneDrawing { id: drawn; anchors { top: parent.top; bottom: parent.bottom } width: implicitWidth; phone: pair.modelData }
                        Column {
                            anchors { left: drawn.right; leftMargin: 16; right: deeds.left; rightMargin: 8; verticalCenter: parent.verticalCenter }
                            spacing: 4
                            Text { width: parent.width; text: pair.modelData.name; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 16; font.weight: Font.DemiBold; elide: Text.ElideRight }
                            Text { width: parent.width; text: pair.modelData.connected || pair.modelData.apart ? pair.modelData.absence : app.lastSeen(pair.modelData.id); color: Theme.textDim; font.pixelSize: 13; elide: Text.ElideRight }
                        }
                        Row {
                            id: deeds
                            anchors { right: parent.right; verticalCenter: parent.verticalCenter }
                            spacing: 2
                            TextButton {
                                readonly property bool apart: pair.modelData.apart === "here"
                                visible: apart || pair.modelData.connected
                                implicitHeight: 34
                                text: apart ? "Connect" : "Disconnect"
                                onClicked: app.setApart(pair.modelData.id, !apart)
                            }
                            IconButton { iconName: "edit"; tip: "Rename"; onClicked: rename.ask(pair.modelData) }
                            IconButton {
                                iconName: "trash"
                                tip: "Remove this phone"
                                onClicked: {
                                    remove.phone = pair.modelData.id
                                    remove.title = "Remove " + pair.modelData.name + "?"
                                    remove.open()
                                }
                            }
                        }
                    }
                }
            }
            Question {
                id: rename
                property var phone: null
                function ask(phone) { rename.phone = phone; nameField.text = phone.name; open(); nameField.selectAll() }
                title: "Name of the phone on this PC"
                text: phone ? "It calls itself " + phone.ownName : ""
                accept: "Rename"
                onOpened: nameField.forceActiveFocus()
                onAccepted: app.callPhone(phone.id, nameField.text)
                Field { id: nameField; width: parent.width; placeholderText: rename.phone ? rename.phone.ownName : ""; maximumLength: 60; onAccepted: { rename.close(); rename.accepted() } }
            }
            TextButton { text: "Pair a phone"; iconName: "plus"; emphasized: app.phones.length === 0; onClicked: app.openPairing() }
            Note { width: parent.width; text: "Every pair has its own line where the two halves meet. PC and phone draw the same one." }
            Group {
                visible: app.phones.length > 0
                Repeater {
                    model: app.phones
                    Line {
                        id: aide
                        required property var modelData
                        readonly property string how: modelData.helper.state
                        text: app.phones.length > 1 ? "Helper on " + modelData.name : "Helper on the phone"
                        // what would keep it running is still to be decided
                        readonly property bool open: how === "yes" && modelData.connected && (modelData.can["helper-ends"] === "yes" || modelData.can["helper-wireless"] === "no")
                        detail: how === "yes" && !modelData.connected ? "It was running when this phone was connected the last time"
                            : how === "yes" && modelData.can["helper-ends"] === "yes" ? "It is running, but this phone ends it each time it is locked"
                            : how === "yes" ? "It is running. Apps open in windows here, and Wi-Fi, Bluetooth and the hotspot can be switched."
                            : how === "gone" ? "The phone has ended it" : "Opens apps of the phone in windows on this PC and switches Wi-Fi, Bluetooth and the hotspot. It is started over a cable."
                        clickable: false
                        TextButton { visible: aide.how !== "yes" || aide.open; enabled: aide.modelData.connected; implicitHeight: 34; text: aide.open ? "Keep it running" : aide.how === "gone" ? "Start again" : "Set up"; onClicked: app.askForHelper(aide.modelData) }
                    }
                }
                Switch { key: "helperByItself"; text: "Start the helper again by itself"; detail: "Over Wi-Fi if the phone allows that, and otherwise as soon as it is connected with a cable" }
            }
        }
    }

    // --- the connection ------------------------------------------------------------------------------------
    Component {
        id: connectionPart
        Column {
            id: connection
            spacing: 14
            readonly property var speed: checkup.speed
            readonly property bool there: app.current?.connected ?? false
            readonly property bool measuring: speed.state === "measuring"
            readonly property bool measured: speed.state === "done"
            function rate(megabits) { return megabits >= 100 ? Math.round(megabits) : megabits.toFixed(1) }
            // what the numbers are good for
            function verdict() {
                if (!app.current) return "Pair a phone first"
                if (!there) return app.current.name + " is not connected"
                if (measuring) return "Measuring, this takes a few seconds"
                if (speed.state === "failed") return "The measurement was interrupted"
                if (!measured) return "Find out how fast the way to the phone is"
                const slow = Math.min(speed.in, speed.out)
                if (slow < 15) return "Enough for the mouse and texts. The screen of the phone will not run smoothly."
                if (speed.delay > 40) return "Fast enough, but slow to answer. The mouse may feel sluggish."
                return slow < 60 ? "Good for everything, large files take a moment" : "Very good for everything, also for videos and large files"
            }
            Component.onCompleted: checkup.look()

            Joint {
                width: parent.width
                height: 172
                points: app.current ? app.current.seam : undefined
                split: 0.5
                closed: connection.there
                searching: connection.measuring
                component Rate: Column {
                    property string title
                    property real value
                    property color mark
                    anchors { left: parent.left; leftMargin: 22; verticalCenter: parent.verticalCenter }
                    spacing: 2
                    Text { text: parent.title; color: Theme.textDim; font.pixelSize: 13 }
                    Text {
                        text: connection.measured ? connection.rate(parent.value) : "–"
                        color: Theme.text
                        font { pixelSize: 38; weight: Font.DemiBold; features: { "tnum": 1 } }
                    }
                    Text { text: "Mbit per second"; color: Theme.textDim; font.pixelSize: 12 }
                }
                Rate { title: "To the phone"; value: connection.speed.out ?? 0 }
                rightContent: Rate { title: "To this PC"; value: connection.speed.in ?? 0 }
            }
            Item {
                width: parent.width
                height: Math.max(40, words.height)
                Column {
                    id: words
                    anchors { left: parent.left; leftMargin: 4; right: measure.left; rightMargin: 14; verticalCenter: parent.verticalCenter }
                    spacing: 3
                    Text { visible: connection.measured; text: "Answers after " + (connection.speed.delay ?? 0).toFixed(connection.speed.delay < 10 ? 1 : 0) + " ms"; color: Theme.text; font.pixelSize: 14; font.weight: Font.Medium }
                    Note { width: parent.width; text: connection.verdict() }
                }
                TextButton {
                    id: measure
                    anchors { right: parent.right; verticalCenter: parent.verticalCenter }
                    emphasized: true
                    iconName: "wifi"
                    enabled: connection.there && !connection.measuring
                    text: connection.measured ? "Measure again" : "Measure"
                    onClicked: checkup.measure()
                }
            }
            Group {
                visible: far.possible
                Toggle {
                    width: parent.width
                    text: "Connect over the internet"
                    detail: "Also when the phone is not in the same Wi-Fi, for example with mobile data. The phone switches it on as well."
                    checked: settings.far
                    onClicked: far.set(checked)
                }
                Line {
                    readonly property var outside: app.phones.find(phone => phone.way.length > 0) ?? null
                    visible: settings.far
                    clickable: false
                    iconName: far.state === "ready" ? "globe" : far.state === "starting" || far.state === "waiting" ? "clock" : "warning"
                    iconColor: far.state === "ready" ? Theme.accent : far.state === "offline" || far.state === "failed" ? Theme.warning : Theme.textDim
                    text: ({ ready: "This PC can be reached from anywhere", starting: "Getting ready", waiting: "Waiting for a phone", offline: "No relay can be reached", failed: "It does not work at the moment" })[far.state] ?? ""
                    detail: far.state === "ready" ? (outside ? outside.name + (outside.way === "relay" ? " is connected over a relay" : " is connected directly") : "")
                        : far.state === "waiting" ? "The phone follows as soon as it is connected in the same Wi-Fi. It needs Symbolon 0.18 or newer."
                        : far.state === "offline" ? "Perhaps this PC has no internet, or the network here blocks it. It is tried again and again."
                        : far.state === "failed" ? far.problem : ""
                }
                Switch { visible: settings.far; key: "farCopies"; text: "Copy photos and folders that way, too"; detail: "Otherwise this waits until the phone is in the same Wi-Fi" }
                Line {
                    visible: settings.far
                    clickable: false
                    text: "Relays"
                    detail: settings.farRelays || "The public ones of the iroh project"
                    TextButton { implicitHeight: 34; flat: true; text: "Change"; onClicked: { relayField.text = settings.farRelays; relays.open() } }
                }
            }
            Note {
                visible: far.possible
                width: parent.width
                text: "Everything is encrypted from the phone to this PC. A relay helps the two to find each other, and carries the data if there is no direct way. The public relays cost nothing, but are slow: enough for the mouse, texts and small files. They see the internet addresses of both and how much is sent, but not what it is."
            }
            Question {
                id: relays
                title: "Relays"
                text: "The addresses of your own relays, with spaces between them. Without any, the public ones are used."
                accept: "Use them"
                possible: /^\s*(https?:\/\/[^\s\/]+\S*\s*)*$/.test(relayField.text)
                onOpened: relayField.forceActiveFocus()
                onAccepted: far.setRelays(relayField.text)
                Field { id: relayField; width: parent.width; placeholderText: "https://relay.example.org"; maximumLength: 500; onAccepted: if (relays.possible) { relays.close(); relays.accepted() } }
            }
            Group {
                Repeater {
                    model: checkup.list
                    Item {
                        id: check
                        required property var modelData
                        width: parent.width
                        height: Math.max(58, texts.height + 22)
                        readonly property color tone: modelData.state === "good" ? Theme.accent : Theme.warning
                        Rectangle {
                            id: sign
                            y: 13
                            width: 32
                            height: 32
                            radius: 11
                            color: Qt.alpha(check.tone, 0.16)
                            Icon { anchors.centerIn: parent; iconName: check.modelData.state === "good" ? "check" : check.modelData.state === "warning" ? "warning" : "close"; size: 18; color: check.tone }
                        }
                        Column {
                            id: texts
                            anchors { left: sign.right; leftMargin: 14; right: fix.visible ? fix.left : parent.right; rightMargin: fix.visible ? 12 : 0; verticalCenter: parent.verticalCenter }
                            spacing: 2
                            Text { width: parent.width; text: check.modelData.title; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 14; font.weight: Font.Medium; wrapMode: Text.WordWrap }
                            Note { width: parent.width; text: check.modelData.text; textFormat: Text.PlainText }
                        }
                        TextButton {
                            id: fix
                            readonly property bool mouse: check.modelData.action === "mouse"
                            visible: mouse || check.modelData.action === "firewall"
                            anchors { right: parent.right; verticalCenter: parent.verticalCenter }
                            text: mouse ? "Allow" : "Let it through"
                            onClicked: mouse ? checkup.allowMouse() : checkup.openFirewall()
                        }
                    }
                }
            }
            TextButton { text: "Check again"; iconName: "refresh"; flat: true; onClicked: checkup.look() }
        }
    }

    // --- this program --------------------------------------------------------------------------------------
    Component {
        id: programPart
        Column {
            spacing: 14
            Band {
                Row {
                    anchors.centerIn: parent
                    spacing: 20
                    Image { width: 96; height: 96; sourceSize: Qt.size(192, 192); source: look.iconSource }
                    Column {
                        anchors.verticalCenter: parent.verticalCenter
                        spacing: 5
                        Text { text: "Symbolon"; color: Theme.text; font.pixelSize: 24; font.weight: Font.DemiBold }
                        Text { text: "Version " + app.version; color: Theme.textDim; font.pixelSize: 14 }
                        Text { text: "Address of this PC " + app.address; color: Theme.textDim; font.pixelSize: 13 }
                    }
                }
            }
            Group {
                id: updates
                readonly property bool news: updater.version.length > 0 || updater.state === "failed"
                function looked() {
                    if (updater.state === "looking") return "Looking at GitHub"
                    if (updater.looked === 0) return "Not checked yet"
                    const then = new Date(updater.looked * 1000)
                    const today = then.toDateString() === new Date().toDateString()
                    return "This was the newest version " + (today ? "at " + then.toLocaleTimeString(Qt.locale(), Locale.ShortFormat) : "on " + then.toLocaleDateString(Qt.locale("en_GB"), "d MMMM"))
                }
                UpdateLine { visible: updates.news; width: parent.width; height: implicitHeight }
                Line {
                    visible: !updates.news
                    text: "Updates"
                    detail: updates.looked()
                    clickable: false
                    TextButton { implicitHeight: 34; enabled: updater.state === ""; text: "Check now"; onClicked: updater.look() }
                }
                Switch { key: "updates"; text: "Check once a day"; detail: "Asks GitHub for the newest version. " + (updater.able ? "Nothing is installed before you say so." : "Your package manager or the download page has it.") }
                Line { text: "What is new"; detail: "In this version and the ones before it"; onClicked: app.page = "settings/program/news"; Icon { anchors.verticalCenter: parent.verticalCenter; iconName: "forward" } }
            }
            Group {
                Toggle { width: parent.width; text: "Start when I log in"; checked: app.autostart; onClicked: app.autostart = checked }
                Switch { key: "trayPanel"; text: "Small panel at the tray"; detail: "A click on the symbol opens it instead of the window" }
                Line {
                    visible: installation.portable
                    text: installation.settled ? "Installed on this PC" : installation.outdated ? "Another version is installed" : "Not installed yet"
                    detail: installation.problem || (installation.settled ? "The program lies in " + installation.folder : "It runs from " + installation.file)
                    clickable: false
                    TextButton {
                        implicitHeight: 34
                        text: installation.settled ? "Remove" : installation.outdated ? "Replace" : "Install"
                        onClicked: installation.settled ? leave.open() : installation.wanted()
                    }
                }
            }
            Group {
                ShortcutLine { visible: shortcuts.possible; name: "panel"; text: "Shortcut for the small panel"; about: "Opens and closes it from everywhere on this PC" }
                ShortcutLine { visible: shortcuts.possible; name: "window"; text: "Shortcut for the window"; about: "Opens and closes it from everywhere on this PC" }
                ShortcutLine { visible: shortcuts.possible; name: "clipboard"; text: "Shortcut for the clipboard history"; about: "Choose with the arrow keys, and Enter copies it" }
                Line {
                    visible: !shortcuts.possible
                    text: "Shortcuts for the small panel, the window and the clipboard history"
                    detail: "In the keyboard settings of your desktop, let a shortcut run the command symbolon panel, symbolon window or symbolon clips"
                    clickable: false
                }
            }
            Group {
                Line {
                    text: "Copy of the settings"
                    detail: settingsCopy.news || "The settings, the deck and the rules in a file, for another PC or a new start. Paired phones are not in it."
                    clickable: false
                    TextButton { implicitHeight: 34; text: "Save"; onClicked: settingsCopy.save() }
                    TextButton { implicitHeight: 34; text: "Load"; onClicked: replace.open() }
                }
            }
            Group {
                Line { text: "Font"; detail: "Commissioner by Kostas Bartsokas, SIL Open Font License"; clickable: false }
                Line { text: "Licence"; detail: "Symbolon is free software under the GNU General Public License 3 or later"; clickable: false }
            }
        }
    }

    Loader {
        active: app.page === "settings/program/news"
        sourceComponent: WhatsNew { onClosed: app.page = "settings/program" }
    }

    Question {
        id: replace
        title: "Replace your settings?"
        text: "The settings, the deck and the rules of this PC are replaced by the ones in the file. Buttons and rules can start programs, so only take a file that you have saved yourself."
        accept: "Choose the file"
        onAccepted: settingsCopy.load()
    }

    Question {
        id: leave
        title: "Remove Symbolon from this PC?"
        text: "The program and its entries in the menus are deleted, and it ends. Paired phones and settings stay for the next time."
        accept: "Remove"
        onAccepted: app.leave()
    }

    Question {
        id: remove
        property string phone
        text: "To use it again, you have to pair it once more"
        accept: "Remove"
        onAccepted: app.forget(phone)
    }
}
