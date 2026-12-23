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
        model: SyncedList { key: "path"; list: list.visible ? page.files.entries : [] }
        bottomMargin: 16
        Controls.ScrollBar.vertical: Bar {}
        delegate: Item {
            id: entry
            required property var modelData
            readonly property bool marked: page.chosen.indexOf(modelData.path) >= 0
            width: list.width
            height: line.height + 1
            Line {
                id: line
                x: 26
                width: Math.min(list.width - 52, 760)
                active: entry.marked
                text: entry.modelData.name
                detail: entry.modelData.folder ? entry.modelData.time : entry.modelData.size + ", " + entry.modelData.time
                iconName: entry.modelData.folder ? "folder" : "file"
                picture: entry.modelData.thumb
                iconColor: entry.modelData.folder ? Theme.accent : Theme.textDim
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
    Dialog {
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
    Dialog {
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
