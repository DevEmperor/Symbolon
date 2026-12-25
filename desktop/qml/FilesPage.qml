import QtQuick
import QtQuick.Controls.Basic as Controls
import Symbolon

// Folders on the phone
Item {
    id: page
    readonly property var phone: app.current
    readonly property var files: phone.files
    readonly property bool synced: app.page === "files/sync"
    readonly property Item inner: inSync.item
    readonly property bool writes: synced && inSync.item !== null && inSync.item.draft !== null
    readonly property bool ready: !missing.blocked && !synced
    property var chosen: []  // paths
    // what the open menu belongs to: a path, or the place itself
    readonly property string menuOf: here.visible ? files.path : menu.visible ? menu.entry.path : ""

    onReadyChanged: if (ready) files.begin()
    onFilesChanged: if (ready) files.begin()
    Connections {
        target: page.files
        function onChanged() {
            const there = page.files.entries.map(e => e.path)
            page.chosen = page.chosen.filter(p => there.indexOf(p) >= 0)
        }
    }
    // how a file is drawn, by its ending
    readonly property var kinds: ({
        image: "jpg jpeg png gif webp heic avif bmp svg raw dng", video: "mp4 mkv webm mov avi 3gp", music: "mp3 ogg opus flac m4a wav aac mid", text: "txt md doc docx odt rtf csv xls xlsx ods html epub",
        archive: "zip 7z rar tar gz xz zst iso", extension: "apk apks xapk"
    })
    function signOf(file) {
        const end = file.lastIndexOf(".") > 0 ? file.split(".").pop().toLowerCase() : ""
        for (const sign in kinds)
            if (end.length > 0 && kinds[sign].split(" ").indexOf(end) >= 0)
                return sign
        return "file"
    }
    // the folders of a place stand above its files, unless there are very many of them
    readonly property var folders: files.entries.filter(e => e.folder)
    readonly property bool tiled: folders.length > 0 && folders.length <= 60
    readonly property var signs: ({ DCIM: "camera", Pictures: "photos", Movies: "video", Music: "music", Download: "receive", Downloads: "receive", Documents: "text", Recordings: "mic", Podcasts: "headphones", Alarms: "alarm", Ringtones: "bell", Notifications: "bell", Audiobooks: "headphones", Android: "extension" })

    function choose(path) {
        chosen = chosen.indexOf(path) >= 0 ? chosen.filter(p => p !== path) : chosen.concat([path])
    }
    function askToDelete(paths) {
        remove.paths = paths
        remove.title = paths.length === 1 ? "Delete " + paths[0].split("/").pop() + "?" : "Delete " + paths.length + " entries?"
        remove.open()
    }
    function askForFolder() {
        name.path = ""
        name.title = "New folder"
        name.accept = "Create"
        nameField.text = ""
        name.open()
    }

    PageTitle {
        id: head
        width: parent.width
        title: "Files"
        TextButton { visible: page.synced && !page.writes; implicitHeight: 34; text: "Add"; iconName: "plus"; onClicked: inSync.item.open(null) }
        IconButton {
            visible: page.ready
            iconName: "plus"
            label: head.roomy ? "New folder" : ""
            tip: "New folder"
            onClicked: page.askForFolder()
        }
        IconButton {
            visible: page.ready
            iconName: "send"
            label: head.roomy ? "Add files" : ""
            tip: "Copy files from this PC into this folder of the phone"
            onClicked: page.files.chooseUpload()
        }
        IconButton {
            visible: page.ready
            iconName: "open"
            label: head.roomy ? "File manager" : ""
            tip: "Open this folder of the phone in the file manager of this PC"
            onClicked: page.files.showInFileManager()
        }
        IconButton {
            visible: page.ready
            iconName: "refresh"
            tip: "Refresh the list"
            onClicked: page.files.refresh()
        }
    }
    Choice {
        id: tabs
        anchors { left: parent.left; leftMargin: 26; top: head.bottom }
        options: [{ id: false, text: "Storage" }, { id: true, text: "Synced folders" }]
        chosen: page.synced
        onPicked: id => app.page = id ? "files/sync" : "files"
    }
    Loader {
        id: inSync
        active: page.synced
        anchors { fill: parent; topMargin: head.height + 50 }
        source: active ? "SyncPage.qml" : ""
    }
    Missing {
        id: missing
        visible: blocked && !page.synced
        y: page.height * 0.36
        need: "files"
        permission: "to manage all files"
    }

    // --- where we are ---------------------------------------------------------------------------------------
    Row {
        id: places
        visible: page.ready
        anchors { left: tabs.right; leftMargin: 14; top: head.bottom; topMargin: 1 }
        spacing: 2
        Repeater {
            model: page.files.places
            TextButton {
                required property var modelData
                readonly property bool here: (page.files.path + "/").startsWith(modelData.path + "/")
                implicitHeight: 34
                flat: !here
                text: modelData.name
                onClicked: page.files.open(modelData.path)
            }
        }
    }
    Flickable {
        id: trail
        readonly property var steps: page.ready ? page.files.trail.slice(1) : []
        visible: steps.length > 0
        anchors { left: places.right; leftMargin: 8; right: parent.right; rightMargin: 16; top: places.top }
        height: 34
        contentWidth: steps_.width
        contentX: Math.max(0, contentWidth - width)
        clip: true
        Row {
            id: steps_
            Repeater {
                model: trail.steps
                Row {
                    id: step
                    required property var modelData
                    required property int index
                    Icon {
                        anchors.verticalCenter: parent.verticalCenter
                        iconName: "forward"
                        size: 14
                        color: Theme.textFaint
                    }
                    TextButton {
                        implicitHeight: 34
                        flat: true
                        text: step.modelData.name
                        enabled: step.index < trail.steps.length - 1
                        opacity: 1
                        onClicked: page.files.open(step.modelData.path)
                    }
                }
            }
        }
    }

    Empty {
        visible: page.ready && page.files.entries.length === 0 && !page.files.loading
        y: page.height * 0.4
        title: page.files.error ? "This folder cannot be shown" : "This folder is empty"
        text: page.files.error ? page.files.error : "Drop files here to copy them to the phone"
    }

    // --- a folder -------------------------------------------------------------------------------------------
    ListView {
        id: list
        visible: page.ready
        anchors { fill: parent; topMargin: head.height + 46; bottomMargin: bar.visible ? bar.height : 0 }
        clip: true
        boundsBehavior: Flickable.StopAtBounds
        model: SyncedList { key: "path"; list: !list.visible ? [] : page.tiled ? page.files.entries.filter(e => !e.folder) : page.files.entries }
        bottomMargin: 16
        Controls.ScrollBar.vertical: Bar {}
        // next to the entries, which have a menu of their own
        TapHandler {
            acceptedButtons: Qt.RightButton
            onTapped: event => {
                // a list hands this handler on to its content, so that is where the position belongs
                const at = event.position
                const tile = list.headerItem.tileAt(list.contentItem.mapToItem(list.headerItem, at))
                if (!list.itemAt(at.x, at.y) && !tile)
                    here.popup()
            }
        }
        header: Item {
            function tileAt(point) { return visible && tiles.childAt(point.x - tiles.x, point.y - tiles.y) }
            width: list.width
            height: page.tiled ? tiles.height + 14 : 0
            visible: page.tiled
            Grid {
                id: tiles
                x: 24
                y: 4
                columns: Math.max(2, Math.floor((list.width - 40) / 190))
                spacing: 8
                readonly property real cell: (list.width - 44 - spacing * (columns - 1)) / columns
                Repeater {
                    model: page.tiled ? page.folders : []
                    Controls.AbstractButton {
                        id: folder
                        required property var modelData
                        readonly property bool marked: page.chosen.indexOf(modelData.path) >= 0
                        width: tiles.cell
                        implicitHeight: 62
                        hoverEnabled: true
                        padding: 0
                        Accessible.name: modelData.name
                        onClicked: page.chosen.length > 0 ? page.choose(modelData.path) : page.files.open(modelData.path)
                        onPressAndHold: page.choose(modelData.path)
                        TapHandler { acceptedButtons: Qt.RightButton; onTapped: menu.show(folder.modelData, null) }
                        background: Rectangle {
                            radius: 14
                            color: folder.marked ? Theme.accentSoft : folder.pressed ? Theme.phoneTile : folder.hovered ? Theme.phoneTile : Theme.phone
                            border { width: folder.visualFocus || folder.marked ? 2 : 0; color: Theme.accent }
                            Behavior on color { ColorAnimation { duration: Theme.animFast } }
                        }
                        contentItem: Item {
                            Icon { id: mark; x: 16; anchors.verticalCenter: parent.verticalCenter; iconName: page.signs[folder.modelData.name] ?? "folder"; size: 22; color: Theme.phoneMark }
                            Text { anchors { left: mark.right; leftMargin: 12; right: parent.right; rightMargin: 34; verticalCenter: parent.verticalCenter } text: folder.modelData.name; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 14; font.weight: Font.Medium; elide: Text.ElideMiddle }
                            IconButton { id: folderMore; visible: folder.hovered || hovered; anchors { right: parent.right; rightMargin: 4; verticalCenter: parent.verticalCenter } iconName: "more"; tip: "More"; onClicked: menu.show(folder.modelData, folderMore) }
                        }
                    }
                }
            }
        }
        delegate: Item {
            id: entry
            required property var modelData
            readonly property bool marked: page.chosen.indexOf(modelData.path) >= 0
            width: list.width
            height: line.height + 1
            Line {
                id: line
                x: 26
                width: list.width - 52
                active: entry.marked
                plate: entry.modelData.folder ? Theme.plate : Theme.tile
                text: entry.modelData.name
                detail: entry.modelData.folder ? entry.modelData.time : entry.modelData.size + ", " + entry.modelData.time
                iconName: entry.modelData.folder ? "folder" : page.signOf(entry.modelData.name)
                picture: entry.modelData.thumb
                iconColor: Theme.accent
                onClicked: {
                    if (page.chosen.length > 0)
                        page.choose(entry.modelData.path)
                    else if (entry.modelData.folder)
                        page.files.open(entry.modelData.path)
                    else
                        page.files.openFile(entry.modelData.path)
                }
                onPressAndHold: page.choose(entry.modelData.path)
                IconButton {
                    iconName: "check"
                    visible: line.hovered || hovered || entry.marked
                    tip: entry.marked ? "Do not select" : "Select"
                    onClicked: page.choose(entry.modelData.path)
                }
                IconButton {
                    id: more
                    iconName: "more"
                    tip: "More"
                    onClicked: menu.show(entry.modelData, more)
                }
            }
            TapHandler {
                acceptedButtons: Qt.RightButton
                onTapped: menu.show(entry.modelData, null)
            }
        }
    }

    Controls.Action { shortcut: "Escape"; enabled: page.chosen.length > 0; onTriggered: page.chosen = [] }
    Controls.Action { shortcut: StandardKey.SelectAll; enabled: page.ready && page.files.entries.length > 0; onTriggered: page.chosen = page.files.entries.map(e => e.path) }
    Controls.Action { shortcut: StandardKey.Delete; enabled: page.chosen.length > 0; onTriggered: page.askToDelete(page.chosen) }
    SelectionBar {
        id: bar
        count: page.ready ? page.chosen.length : 0
        onCancelled: page.chosen = []
        TextButton { flat: true; text: "Delete"; onClicked: page.askToDelete(page.chosen) }
        TextButton { emphasized: true; text: "Save on this PC"; onClicked: { page.files.fetch(page.chosen); page.chosen = [] } }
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
        PopupItem {
            iconName: "open"
            text: menu.entry.folder ? "Open" : "Open on this PC"
            onTriggered: menu.entry.folder ? page.files.open(menu.entry.path) : page.files.openFile(menu.entry.path)
        }
        PopupItem {
            iconName: "receive"
            text: "Save on this PC"
            onTriggered: page.files.fetch([menu.entry.path])
        }
        PopupItem {
            iconName: "folder"
            text: "Save to a folder…"
            onTriggered: page.files.fetchTo([menu.entry.path])
        }
        PopupItem {
            iconName: "edit"
            text: "Rename"
            onTriggered: {
                name.path = menu.entry.path
                name.title = "Rename " + menu.entry.name
                name.accept = "Rename"
                nameField.text = menu.entry.name
                name.open()
            }
        }
        PopupItem {
            iconName: "trash"
            text: "Delete"
            onTriggered: page.askToDelete([menu.entry.path])
        }
    }
    PopupMenu {
        id: here
        PopupItem { iconName: "plus"; text: "New folder"; onTriggered: page.askForFolder() }
        PopupItem { iconName: "send"; text: "Add files"; onTriggered: page.files.chooseUpload() }
        PopupItem { iconName: "open"; text: "Open in the file manager"; onTriggered: page.files.showInFileManager() }
        PopupItem { iconName: "refresh"; text: "Refresh"; onTriggered: page.files.refresh() }
    }
    Question {
        id: name
        property string path  // empty for a new folder
        possible: nameField.text.trim().length > 0 && nameField.text.indexOf("/") < 0
        onOpened: {
            nameField.forceActiveFocus()
            const dot = path ? nameField.text.lastIndexOf(".") : 0
            nameField.select(0, dot > 0 ? dot : nameField.text.length)
        }
        onAccepted: path ? page.files.rename(path, nameField.text) : page.files.newFolder(nameField.text)
        Field {
            id: nameField
            width: parent.width
            placeholderText: "Name"
            onAccepted: if (name.possible) {
                name.close()
                name.accepted()
            }
        }
    }
    Question {
        id: remove
        property var paths: []
        text: "This cannot be undone"
        accept: "Delete"
        onAccepted: {
            page.files.remove(paths)
            page.chosen = []
        }
    }
}
