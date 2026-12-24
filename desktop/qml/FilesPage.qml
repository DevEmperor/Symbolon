import QtQuick
import QtQuick.Controls.Basic as Controls
import Symbolon

// Folders and photos on the phone
Item {
    id: page
    readonly property var phone: app.current
    readonly property var files: phone.files
    readonly property bool ready: !missing.blocked
    property var chosen: []  // paths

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
        image: { icon: "image", hue: "blue", ends: "jpg jpeg png gif webp heic avif bmp svg raw dng" }, video: { icon: "video", hue: "violet", ends: "mp4 mkv webm mov avi 3gp" },
        sound: { icon: "music", hue: "violet", ends: "mp3 ogg opus flac m4a wav aac mid" }, text: { icon: "text", hue: "petrol", ends: "txt md doc docx odt rtf csv xls xlsx ods html epub" },
        pdf: { icon: "file", hue: "rose", ends: "pdf ps ppt pptx odp" }, pack: { icon: "archive", hue: "amber", ends: "zip 7z rar tar gz xz zst iso" }, app: { icon: "extension", hue: "moss", ends: "apk apks xapk" }
    })
    function kindOf(file) {
        const end = file.lastIndexOf(".") > 0 ? file.split(".").pop().toLowerCase() : ""
        for (const kind in kinds)
            if (end.length > 0 && kinds[kind].ends.split(" ").indexOf(end) >= 0)
                return kinds[kind]
        return { icon: "file", hue: "" }
    }
    // the folders of a place stand above its files, unless there are very many of them
    readonly property var folders: files.photos ? [] : files.entries.filter(e => e.folder)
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

    PageTitle {
        id: head
        width: parent.width
        title: "Files"
        IconButton {
            visible: page.ready && !page.files.photos
            iconName: "plus"
            tip: "New folder"
            onClicked: {
                name.path = ""
                name.title = "New folder"
                name.accept = "Create"
                nameField.text = ""
                name.open()
            }
        }
        IconButton {
            visible: page.ready && !page.files.photos
            iconName: "send"
            tip: "Copy files into this folder"
            onClicked: page.files.chooseUpload()
        }
        IconButton {
            visible: page.ready
            iconName: "open"
            tip: "Open in the file manager"
            onClicked: page.files.showInFileManager()
        }
        IconButton {
            visible: page.ready
            iconName: "refresh"
            tip: "Refresh"
            onClicked: page.files.refresh()
        }
    }
    Missing {
        id: missing
        y: page.height * 0.36
        need: "files"
        permission: "to manage all files"
    }

    // --- where we are ---------------------------------------------------------------------------------------
    Row {
        id: places
        visible: page.ready
        anchors { left: parent.left; leftMargin: 16; top: head.bottom }
        spacing: 2
        TextButton {
            implicitHeight: 34
            flat: !page.files.photos
            text: "Photos"
            onClicked: page.files.openPhotos()
        }
        Repeater {
            model: page.files.places
            TextButton {
                required property var modelData
                readonly property bool here: !page.files.photos && (page.files.path + "/").startsWith(modelData.path + "/")
                implicitHeight: 34
                flat: !here
                text: modelData.name
                onClicked: page.files.open(modelData.path)
            }
        }
    }
    Flickable {
        id: trail
        readonly property var steps: page.ready && !page.files.photos ? page.files.trail.slice(1) : []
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
        title: page.files.error ? "This folder cannot be shown" : page.files.photos ? "No photos" : "This folder is empty"
        text: page.files.error ? page.files.error : page.files.photos ? "Photos and videos on the phone appear here" : "Drop files here to copy them to the phone"
    }

    // --- a folder -------------------------------------------------------------------------------------------
    ListView {
        id: list
        visible: page.ready && !page.files.photos
        anchors { fill: parent; topMargin: head.height + 42; bottomMargin: bar.visible ? bar.height : 0 }
        clip: true
        boundsBehavior: Flickable.StopAtBounds
        model: SyncedList { key: "path"; list: !list.visible ? [] : page.tiled ? page.files.entries.filter(e => !e.folder) : page.files.entries }
        bottomMargin: 16
        Controls.ScrollBar.vertical: Bar {}
        header: Item {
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
                readonly property var kind: entry.modelData.folder ? { icon: "folder", hue: "" } : page.kindOf(entry.modelData.name)
                plate: entry.modelData.folder ? Theme.phone : kind.hue.length > 0 ? Theme.plate(kind.hue) : Theme.tile
                text: entry.modelData.name
                detail: entry.modelData.folder ? entry.modelData.time : entry.modelData.size + ", " + entry.modelData.time
                iconName: kind.icon
                picture: entry.modelData.thumb
                iconColor: entry.modelData.folder ? Theme.phoneMark : kind.hue.length > 0 ? Theme.hue(kind.hue) : Theme.textDim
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

    // --- photos ---------------------------------------------------------------------------------------------
    GridView {
        id: grid
        readonly property int columns: Math.max(3, Math.floor((page.width - 40) / 132))
        visible: page.ready && page.files.photos
        anchors { fill: parent; topMargin: head.height + 42; leftMargin: 24; rightMargin: 14; bottomMargin: bar.visible ? bar.height : 0 }
        clip: true
        boundsBehavior: Flickable.StopAtBounds
        cellWidth: Math.floor((width - 10) / columns)
        cellHeight: cellWidth
        cacheBuffer: 400
        model: SyncedList { key: "path"; list: grid.visible ? page.files.entries : [] }
        Controls.ScrollBar.vertical: Bar {}
        delegate: Controls.AbstractButton {
            id: photo
            required property var modelData
            readonly property bool marked: page.chosen.indexOf(modelData.path) >= 0
            width: grid.cellWidth
            height: grid.cellHeight
            hoverEnabled: true
            Accessible.name: modelData.name
            onClicked: page.chosen.length > 0 ? page.choose(modelData.path) : page.files.openFile(modelData.path)
            onPressAndHold: page.choose(modelData.path)
            TapHandler {
                acceptedButtons: Qt.RightButton
                onTapped: menu.show(photo.modelData, null)
            }
            background: null
            contentItem: Item {
                Rectangle {
                    anchors { fill: parent; margins: 2 }
                    color: Theme.surface
                    Column {
                        visible: picture.status === Image.Error && !photo.modelData.video
                        anchors { left: parent.left; right: parent.right; margins: 10; verticalCenter: parent.verticalCenter }
                        spacing: 8
                        Icon { anchors.horizontalCenter: parent.horizontalCenter; iconName: "image"; size: 22; color: Theme.textFaint }
                        Text {
                            width: parent.width
                            horizontalAlignment: Text.AlignHCenter
                            elide: Text.ElideMiddle
                            text: photo.modelData.name
                            color: Theme.textDim
                            font.pixelSize: 12
                        }
                    }
                    Image {
                        id: picture
                        anchors { fill: parent; margins: photo.marked ? 8 : 0 }
                        source: photo.modelData.thumb
                        sourceSize: Qt.size(256, 256)
                        fillMode: Image.PreserveAspectCrop
                        asynchronous: true
                        opacity: status === Image.Ready ? 1 : 0
                        Behavior on opacity { NumberAnimation { duration: Theme.anim } }
                        Behavior on anchors.margins { NumberAnimation { duration: Theme.animFast } }
                    }
                    Rectangle {
                        visible: photo.modelData.video
                        anchors.centerIn: parent
                        width: 34
                        height: 34
                        radius: 17
                        color: "#a0000000"
                        Icon { anchors.centerIn: parent; iconName: "play"; size: 18; color: "#ffffff" }
                    }
                    Controls.AbstractButton {
                        visible: photo.hovered || hovered || photo.marked
                        anchors { right: parent.right; top: parent.top; margins: 5 }
                        width: 26
                        height: 26
                        hoverEnabled: true
                        Accessible.name: "Select"
                        onClicked: page.choose(photo.modelData.path)
                        background: Rectangle {
                            radius: 13
                            color: photo.marked ? Theme.accentStrong : "#90000000"
                        }
                        contentItem: Item { Icon { anchors.centerIn: parent; iconName: "check"; size: 15; color: "#ffffff" } }
                    }
                }
            }
        }
    }

    // --- something is selected ------------------------------------------------------------------------------
    Rectangle {
        id: bar
        visible: page.ready && page.chosen.length > 0
        anchors { left: parent.left; right: parent.right; bottom: parent.bottom; margins: 1 }
        height: 58
        color: Theme.side
        bottomRightRadius: Theme.radius
        Rectangle { width: parent.width; height: 1; color: Theme.border }
        Text {
            anchors { left: parent.left; leftMargin: 26; verticalCenter: parent.verticalCenter }
            text: page.chosen.length + " selected"
            color: Theme.textDim
            font.pixelSize: 14
        }
        Row {
            anchors { right: parent.right; rightMargin: 16; verticalCenter: parent.verticalCenter }
            spacing: 6
            TextButton { flat: true; text: "Cancel"; onClicked: page.chosen = [] }
            TextButton { flat: true; text: "Delete"; onClicked: page.askToDelete(page.chosen) }
            TextButton {
                emphasized: true
                text: "Save on this PC"
                onClicked: {
                    page.files.fetch(page.chosen)
                    page.chosen = []
                    app.page = "overview"
                }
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
        PopupItem {
            text: menu.entry.folder ? "Open" : "Open on this PC"
            onTriggered: menu.entry.folder ? page.files.open(menu.entry.path) : page.files.openFile(menu.entry.path)
        }
        PopupItem {
            text: "Save on this PC"
            onTriggered: page.files.fetch([menu.entry.path])
        }
        PopupItem {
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
            text: "Delete"
            onTriggered: page.askToDelete([menu.entry.path])
        }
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
