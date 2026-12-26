import QtQuick
import QtQuick.Controls.Basic

// Finds pages, actions, settings and commands by a few letters
Item {
    id: finder
    signal closed
    readonly property var phone: app.current
    readonly property bool there: phone && phone.connected

    // text, what it is, icon, words that also find it, and what happens
    readonly property var all: {
        const go = (page, text, icon, words) => ({ text: text, kind: "Page", icon: icon, words: words ?? "", run: () => app.page = page })
        const list = [
            go("overview", "Home", "home", "overview start"), go("notifications", "Notifications", "bell"), go("messages", "Messages", "message", "sms text"),
            go("calls", "Calls", "call", "dial number telephone contacts missed"), go("apps", "Apps", "grid", "install apk launcher"),
            go("photos", "Photos", "photos", "pictures videos albums gallery screenshots backup"), go("files", "Files", "folder", "storage folders documents"), go("files/sync", "Synced folders", "sync", "sync mirror same keep backup copy automatic"),go("clipboard", "Clipboard", "clipboard", "copy history paste"), go("notes", "Notes", "note", "write list todo memo"), go("share", "Share with any device", "qr", "code link browser iphone guest web upload quick share quickshare localsend airdrop nearby bluetooth"), go("control", "Screen", "phone", "mirror control mouse"),
            go("camera", "Camera and microphone", "webcam", "webcam video meeting voice"), go("commands", "Deck", "deck", "commands buttons keys scripts run macros"), go("commands/rules", "Rules", "wand", "automatic when then lock away battery"), go("settings", "Settings", "settings", "options theme colours dark light"),
            go("settings/copies", "Copies of the phone", "archive", "backup contacts vcard address book sms messages calls export save"),
            go("settings/connection", "Check the connection", "wifi", "speed test network firewall vpn problem trouble slow"),
            go("settings/connection", "Connect over the internet", "globe", "mobile data cellular outside away remote relay iroh anywhere"),
            go("settings/program", "This program", "info", "version update upgrade new autostart remove uninstall licence")
        ]
        const act = (text, icon, words, run) => list.push({ text: text, kind: "Action", icon: icon, words: words, run: run })
        const name = phone ? phone.name : ""
        if (phone) {
            act("Send files to " + name, "send", "share upload", () => phone.transfers.chooseFiles()), act("Send a folder to " + name, "folder", "share upload directory", () => phone.transfers.chooseFolder())
            act("Send the clipboard", "clipboard", "copy paste", () => share.sendClipboard(phone))
        }
        if (there) {
            act("Take a photo on " + name, "camera", "picture camera", () => { app.page = "photos"; phone.transfers.ask("photo") })
            act("Scan a document with " + name, "scan", "pdf paper camera", () => { app.page = "photos"; phone.transfers.ask("scan") })
            act(phone.ringing ? "Stop ringing" : "Ring " + name, "bell", "find lost where", () => phone.ring(!phone.ringing))
            act(phone.camera.state === "off" ? "Use the phone as camera" : "Stop the camera", "webcam", "webcam video", () => { if (phone.camera.state === "off") { app.page = "camera"; phone.camera.start() } else phone.camera.stop() })
            act(phone.microphone.state === "off" ? "Use the phone as microphone" : "Stop the microphone", "mic", "voice sound", () => { if (phone.microphone.state === "off") { app.page = "camera"; phone.microphone.start() } else phone.microphone.stop() })
            const c = phone.controls
            const names = { torch: ["Torch", "torch", "light lamp flashlight"], dnd: ["Do not disturb", "moon", "quiet"], rotate: ["Automatic rotation", "rotate", "turn"], wifi: ["Wi-Fi of the phone", "wifi", "wlan"],
                            bluetooth: ["Bluetooth of the phone", "bluetooth", ""], hotspot: ["Hotspot of the phone", "hotspot", "tethering"], awake: ["Keep the phone awake", "sun", ""] }
            for (const what in names) {
                if (c.can[what] === "yes")
                    act(names[what][0] + (c.state[what] ? ": switch off" : ": switch on"), names[what][1], names[what][2], () => c.set(what, !c.state[what]))
            }
            if (c.can.ringer === "yes") {
                act("Phone: ring", "bell", "sound loud ringer", () => c.set("ringer", "normal"))
                act("Phone: vibrate", "vibrate", "ringer", () => c.set("ringer", "vibrate"))
                act("Phone: silent", "bell-off", "mute ringer", () => c.set("ringer", "silent"))
            }
            if (phone.media.active)
                act(phone.media.playing ? "Pause the phone" : "Play on the phone", phone.media.playing ? "pause" : "play", "music", () => phone.media.act("play-pause", 0))
            if (phone.notifications.list.length > 0)
                act("Dismiss all notifications", "close", "clear", () => phone.notifications.dismissAll())
        }
        if (phone && (there || phone.apart !== ""))
            act(there ? "Disconnect " + name : "Connect " + name, there ? "unlink" : "link", "connection separate off on", () => app.setApart(phone.id, there))
        act(power.planned.action === undefined ? "Sleep timer" : "Change the sleep timer", "clock", "shut down later music pause lock night minutes", () => app.page = "overview/timer")
        if (settings.clipHistory)
            act(clips.paused ? "Remember copied things again" : "Remember no copied things for an hour", clips.paused ? "play" : "pause", "clipboard pause history private", () => clips.pause(clips.paused ? 0 : 60))
        for (const other of app.phones)
            if (other !== phone)
                list.push({ text: "Switch to " + other.name, kind: "Phone", icon: "phone", words: "device", run: () => app.current = other })
        act("Pair a phone", "plus", "connect new qr", () => app.openPairing())
        act(app.paused ? "Allow mouse and keyboard again" : "Pause mouse and keyboard", "touchpad", "control stop", () => app.paused = !app.paused)
        for (const mode of [["system", "Colours as the desktop"], ["light", "Light colours"], ["dark", "Dark colours"]])
            if (settings.appearance !== mode[0])
                list.push({ text: mode[1], kind: "Look", icon: "palette", words: "theme mode", run: () => settings.appearance = mode[0] })
        for (const theme of look.themes)
            if (theme.id !== settings.theme)
                list.push({ text: "Theme " + theme.name, kind: "Look", icon: "palette", words: "colours", run: () => settings.theme = theme.id })
        for (const command of settings.commands)
            list.push({ text: command.name, kind: "Deck", icon: command.icon ?? "terminal", words: command.command ?? "", run: () => commands.start(command.id) })
        if (there)
            for (const one of phone.apps.list)
                list.push({ text: one.name, kind: "App", icon: "grid", words: "open start", run: () => phone.apps.openNamed(one.id) })
        return list
    }
    // People are looked up on the phone while one types
    readonly property bool reaches: there && (phone.can.sms === "yes" || phone.can.calls === "yes")
    readonly property var people: {
        const list = []
        if (reaches && field.text.trim().length > 1)
            for (const person of phone.messages.contacts.slice(0, 30)) {
                const words = person.number.replace(/\s/g, "") + " " + (person.kind ?? "")
                if (phone.can.sms === "yes")
                    list.push({ text: "Write to " + person.name, who: person.name, kind: person.kind || "Contact", icon: "message", words: words, run: () => { app.page = "messages"; phone.messages.write(person.number, person.name) } })
                if (phone.can.calls === "yes")
                    list.push({ text: "Call " + person.name, who: person.name, kind: person.kind || "Contact", icon: "call", words: words, run: () => phone.calls.dial(person.number, person.name) })
            }
        return list
    }
    Timer { id: lookUp; interval: 160; onTriggered: if (finder.reaches && field.text.trim().length > 1) finder.phone.messages.searchContacts(field.text.trim()) }
    Component.onCompleted: if (there) phone.apps.look()
    readonly property var found: {
        const words = field.text.toLowerCase().split(/\s+/).filter(w => w.length > 0)
        if (words.length === 0)
            return all.slice(0, 40)
        const rated = []
        for (const entry of all.concat(people)) {
            const text = (entry.who ?? entry.text).toLowerCase(), more = (entry.words + " " + entry.kind).toLowerCase()
            let points = 0
            for (const word of words) {
                const at = text.indexOf(word)
                const hit = at === 0 ? 6 : at > 0 && text[at - 1] === " " ? 4 : at > 0 ? 2 : more.indexOf(word) >= 0 ? 1 : 0
                if (hit === 0) {
                    points = -1
                    break
                }
                points += hit
            }
            if (points > 0)
                rated.push([points, entry])
        }
        rated.sort((a, b) => b[0] - a[0])
        // what was typed can also go to the phone
        const more = phone ? [{ text: "Copy “" + field.text + "” to the phone", kind: "Text", icon: "send", words: "", run: () => share.sendText(phone, field.text) }] : []
        return rated.map(r => r[1]).concat(more)
    }
    function run(entry) {
        if (!entry)
            return
        closed()
        entry.run()
    }

    Rectangle {
        anchors.fill: parent
        radius: Theme.radius
        color: "#000000"
        opacity: 0.45
        TapHandler { onTapped: finder.closed() }
    }
    Rectangle {
        id: sheet
        // in the middle of the window as long as it is full. With fewer results only its lower edge moves, not what one types.
        readonly property real most: Math.min(field.height + 16 + 9 * 42, finder.height - 48)
        anchors.horizontalCenter: parent.horizontalCenter
        y: Math.round((finder.height - most) / 2)
        width: Math.min(620, finder.width - 40)
        height: Math.min(field.height + 16 + list.contentHeight, most)
        radius: Theme.radius
        color: Theme.raised
        border.color: Theme.border
        opacity: 0
        Component.onCompleted: { opacity = 1; field.forceActiveFocus() }
        Behavior on opacity { NumberAnimation { duration: Theme.animFast } }
        MouseArea { anchors.fill: parent }

        TextField {
            id: field
            width: parent.width
            height: 54
            leftPadding: 52
            rightPadding: 20
            placeholderText: finder.reaches ? "Search pages, actions, apps and contacts" : "Search pages, actions and the deck"
            placeholderTextColor: Theme.textFaint
            color: Theme.text
            selectionColor: Theme.accentStrong
            selectedTextColor: "#ffffff"
            font.pixelSize: 16
            ContextMenu.menu: EditMenu {}
            background: Item {
                Icon { x: 20; anchors.verticalCenter: parent.verticalCenter; iconName: "search"; size: 19 }
                Rectangle { anchors { left: parent.left; right: parent.right; bottom: parent.bottom } height: 1; color: Theme.border }
            }
            onTextChanged: { list.currentIndex = 0; lookUp.restart() }
            onAccepted: finder.run(finder.found[list.currentIndex])
            Keys.onShortcutOverride: event => event.accepted = event.key === Qt.Key_Escape
            Keys.onEscapePressed: finder.closed()
            Keys.onDownPressed: list.currentIndex = Math.min(list.count - 1, list.currentIndex + 1)
            Keys.onUpPressed: list.currentIndex = Math.max(0, list.currentIndex - 1)
        }
        ListView {
            id: list
            anchors { left: parent.left; right: parent.right; top: field.bottom; bottom: parent.bottom; margins: 8 }
            clip: true
            model: finder.found
            boundsBehavior: Flickable.StopAtBounds
            highlightMoveDuration: 0
            ScrollBar.vertical: Bar {}
            delegate: AbstractButton {
                id: row
                required property var modelData
                required property int index
                // the scroll bar has a place of its own
                width: list.width - (list.contentHeight > list.height ? 10 : 0)
                implicitHeight: 42
                hoverEnabled: true
                focusPolicy: Qt.NoFocus
                Accessible.name: modelData.text
                onHoveredChanged: if (hovered) list.currentIndex = index
                onClicked: finder.run(modelData)
                background: Rectangle { radius: 11; color: row.index === list.currentIndex ? Theme.surfaceHover : "transparent" }
                contentItem: Item {
                    Icon { id: sign; x: 12; anchors.verticalCenter: parent.verticalCenter; iconName: row.modelData.icon; size: 18; color: row.index === list.currentIndex ? Theme.accent : Theme.textDim }
                    Text { anchors { left: sign.right; leftMargin: 14; right: kind.left; rightMargin: 10; verticalCenter: parent.verticalCenter } text: row.modelData.text; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 14; elide: Text.ElideRight }
                    Text { id: kind; anchors { right: parent.right; rightMargin: 14; verticalCenter: parent.verticalCenter } text: row.modelData.kind; color: Theme.textFaint; font.pixelSize: 12 }
                }
            }
        }
    }
}
