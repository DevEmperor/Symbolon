import QtQuick
import QtQuick.Controls.Basic
import Symbolon

// The photos and videos of the phone: albums on top, below them one day after the other
Item {
    id: page
    readonly property var phone: app.current
    readonly property var gallery: phone.photos
    readonly property bool ready: !missing.blocked
    readonly property var backup: gallery.backup
    property var chosen: []      // paths
    property string last         // for a whole row of them with the shift key

    onReadyChanged: gallery.watch(ready)
    onGalleryChanged: { chosen = []; gallery.watch(ready) }
    Component.onCompleted: {
        gallery.watch(ready)
        openPart()
    }
    function openPart() {
        if (app.page === "photos/copy")
            keep.open()
    }
    Connections { target: app; function onPageChanged() { page.openPart() } }
    Component.onDestruction: gallery.watch(false)
    Connections {
        target: page.gallery
        function onChanged() {
            if (page.chosen.length === 0)
                return
            const there = new Set(page.gallery.photos.map(p => p.path))
            page.chosen = page.chosen.filter(p => there.has(p))
        }
    }

    function choose(path, upTo) {
        const all = gallery.photos.map(p => p.path)
        if (upTo && last && all.indexOf(last) >= 0) {
            const from = Math.min(all.indexOf(last), all.indexOf(path)), to = Math.max(all.indexOf(last), all.indexOf(path))
            chosen = Array.from(new Set(chosen.concat(all.slice(from, to + 1))))
        } else {
            chosen = chosen.indexOf(path) >= 0 ? chosen.filter(p => p !== path) : chosen.concat([path])
        }
        last = path
    }
    function askToDelete(paths) {
        remove.paths = paths
        remove.title = paths.length === 1 ? "Delete this " + (gallery.photos.find(p => p.path === paths[0])?.video ? "video?" : "photo?") : "Delete " + paths.length + " photos and videos?"
        remove.open()
    }

    // --- rows of the list: the pictures of one day, as many as fit next to each other -------------------------
    readonly property int columns: Math.max(3, Math.floor((width - 44) / 150))
    readonly property var rows: {
        const rows = []
        let day = null
        for (const photo of gallery.photos) {
            const row = rows[rows.length - 1]
            if (photo.day !== day || row.photos.length >= columns) {
                rows.push({ key: photo.path, day: photo.day !== day ? photo.day : "", photos: [photo] })
                day = photo.day
            } else {
                row.photos.push(photo)
            }
        }
        return rows
    }

    PageTitle {
        id: head
        width: parent.width
        title: "Photos"
        IconButton {
            visible: page.phone?.connected ?? false
            iconName: "camera"
            label: head.roomy ? "Take a photo" : ""
            tip: "Opens the camera of the phone, and the photo comes here"
            onClicked: page.phone.transfers.ask("photo")
        }
        IconButton {
            visible: page.phone?.connected ?? false
            iconName: "scan"
            label: head.roomy ? "Scan" : ""
            tip: "Scans a document with the phone, and it comes here as a PDF"
            onClicked: page.phone.transfers.ask("scan")
        }
        IconButton {
            visible: page.ready
            iconName: page.backup.on ? "sync" : "archive"
            tint: page.backup.running ? Theme.accent : "transparent"
            label: head.roomy ? "Backup" : ""
            tip: page.backup.on ? page.backup.text : "Keep a copy of all photos on this PC"
            onClicked: keep.open()
        }
        IconButton {
            visible: page.ready && page.gallery.photos.length > 0
            iconName: "check"
            label: !head.roomy ? "" : page.chosen.length === page.gallery.photos.length ? "Select none" : "Select all"
            tip: page.chosen.length === page.gallery.photos.length ? "Select none" : "Select all that are shown"
            onClicked: page.chosen = page.chosen.length === page.gallery.photos.length ? [] : page.gallery.photos.map(p => p.path)
        }
    }
    Missing {
        id: missing
        y: page.height * 0.36
        need: "files"
        permission: "to manage all files"
    }
    BusyDots {
        visible: page.ready && !page.gallery.loaded
        anchors.centerIn: parent
    }
    Empty {
        visible: page.ready && page.gallery.loaded && page.gallery.photos.length === 0
        y: page.height * 0.3
        iconName: "photos"
        title: page.gallery.error ? "The photos cannot be shown" : "No photos"
        text: page.gallery.error ? page.gallery.error : "Photos and videos on the phone appear here"
        action: page.gallery.error ? "Try again" : ""
        onClicked: page.gallery.watch(true)
    }

    Shortcut { sequences: [StandardKey.SelectAll]; enabled: page.ready && page.gallery.shown.length === 0; onActivated: page.chosen = page.gallery.photos.map(p => p.path) }
    Shortcut { sequence: "Escape"; enabled: page.chosen.length > 0 && page.gallery.shown.length === 0; onActivated: page.chosen = [] }
    Shortcut { sequences: [StandardKey.Delete]; enabled: page.chosen.length > 0 && page.gallery.shown.length === 0; onActivated: page.askToDelete(page.chosen) }

    ListView {
        id: list
        visible: page.ready && page.gallery.photos.length > 0
        anchors { fill: parent; topMargin: head.height; bottomMargin: bar.visible ? bar.height : 0 }
        clip: true
        boundsBehavior: Flickable.StopAtBounds
        cacheBuffer: 500
        bottomMargin: 20
        model: SyncedList { list: page.rows }
        ScrollBar.vertical: Bar { onPressedChanged: list.atTop = !pressed && list.atYBeginning }
        // the albums may arrive after the pictures, and do not push themselves out of sight
        property bool atTop: true
        onMovementStarted: atTop = false
        onMovementEnded: atTop = atYBeginning
        onContentHeightChanged: if (atTop) Qt.callLater(positionViewAtBeginning)
        readonly property real cell: Math.floor((width - 26 - 16) / page.columns)
        onContentYChanged: if (page.gallery.more && contentHeight - contentY - height < 900) page.gallery.loadMore()

        // --- albums -----------------------------------------------------------------------------------------
        header: Item {
            width: list.width
            height: page.gallery.albums.length > 0 ? 146 : 4
            onHeightChanged: if (list.atTop) Qt.callLater(list.positionViewAtBeginning)
            ListView {
                id: albums
                anchors { fill: parent; leftMargin: 26; bottomMargin: 10 }
                orientation: ListView.Horizontal
                spacing: 10
                rightMargin: 26
                boundsBehavior: Flickable.StopAtBounds
                model: SyncedList { key: "id"; list: page.gallery.albums }
                delegate: AbstractButton {
                    id: album
                    required property var modelData
                    readonly property bool open: page.gallery.album === modelData.id
                    width: 104
                    height: 132
                    hoverEnabled: true
                    padding: 0
                    Accessible.role: Accessible.PageTab
                    Accessible.name: modelData.name + ", " + modelData.count
                    onClicked: { page.chosen = []; page.gallery.choose(modelData.id); list.positionViewAtBeginning() }
                    background: null
                    contentItem: Item {
                        Picture { x: 4; y: 4; width: 96; height: 80; radius: 13; ground: Theme.bg; source: album.modelData.thumb; scale: album.hovered && !album.open && !Theme.calm ? 0.97 : 1; Behavior on scale { NumberAnimation { duration: Theme.animFast } } }
                        Rectangle { visible: album.open || album.visualFocus; width: 104; height: 88; radius: 17; color: "transparent"; border { width: 2; color: Theme.accent } }
                        Text { y: 93; x: 5; width: 94; text: album.modelData.name; textFormat: Text.PlainText; color: album.open ? Theme.accent : Theme.text; font.pixelSize: 13; font.weight: Font.DemiBold; elide: Text.ElideRight }
                        Text { y: 111; x: 5; width: 94; text: Number(album.modelData.count).toLocaleString(Qt.locale(), "f", 0); color: Theme.textDim; font.pixelSize: 12 }
                    }
                }
            }
        }

        // --- the pictures -----------------------------------------------------------------------------------
        delegate: Column {
            id: row
            required property var modelData
            required property int index
            readonly property var ofDay: {
                if (!modelData.day)
                    return []
                return page.gallery.photos.filter(p => p.day === modelData.day).map(p => p.path)
            }
            readonly property bool whole: ofDay.length > 0 && ofDay.every(p => page.chosen.indexOf(p) >= 0)
            leftPadding: 26
            width: list.width

            Item {
                visible: row.modelData.day.length > 0
                width: list.width - 42
                height: visible ? (row.index === 0 ? 34 : 50) : 0
                HoverHandler { id: over }
                Text {
                    id: day
                    anchors { left: parent.left; leftMargin: 2; bottom: parent.bottom; bottomMargin: 9 }
                    text: row.modelData.day
                    color: Theme.text
                    font.pixelSize: 15
                    font.weight: Font.DemiBold
                }
                TextButton {
                    visible: over.hovered || page.chosen.length > 0
                    anchors { left: day.right; leftMargin: 6; verticalCenter: day.verticalCenter }
                    implicitHeight: 30
                    flat: true
                    text: row.whole ? "Select none" : "Select"
                    onClicked: page.chosen = row.whole ? page.chosen.filter(p => row.ofDay.indexOf(p) < 0) : Array.from(new Set(page.chosen.concat(row.ofDay)))
                }
            }
            Row {
                Repeater {
                    model: row.modelData.photos
                    AbstractButton {
                        id: photo
                        required property var modelData
                        readonly property bool marked: page.chosen.indexOf(modelData.path) >= 0
                        width: list.cell
                        height: list.cell
                        hoverEnabled: true
                        padding: 0
                        Accessible.name: (modelData.video ? "Video " : "Photo ") + modelData.name
                        onClicked: page.chosen.length > 0 ? page.choose(modelData.path, false) : page.gallery.shown = modelData.path
                        onPressAndHold: page.choose(modelData.path, false)
                        TapHandler { acceptedButtons: Qt.LeftButton; acceptedModifiers: Qt.ShiftModifier; onTapped: page.choose(photo.modelData.path, true) }
                        TapHandler { acceptedButtons: Qt.LeftButton; acceptedModifiers: Qt.ControlModifier; onTapped: page.choose(photo.modelData.path, false) }
                        TapHandler { acceptedButtons: Qt.RightButton; onTapped: menu.show(photo.modelData.path) }
                        background: null
                        contentItem: Item {
                            Picture {
                                id: picture
                                anchors { fill: parent; margins: 3 }
                                radius: 10
                                ground: Theme.bg
                                source: photo.modelData.thumb
                                scale: photo.marked ? 0.88 : 1
                                Behavior on scale { NumberAnimation { duration: Theme.animFast } }
                                Icon { visible: picture.status === Image.Error; anchors.centerIn: parent; iconName: photo.modelData.video ? "video" : "image"; size: 24; color: Theme.textFaint }
                            }
                            Rectangle {
                                visible: photo.modelData.video
                                anchors { right: picture.right; bottom: picture.bottom; margins: 7 }
                                width: length.width + 26
                                height: 20
                                radius: 10
                                color: "#99000000"
                                Icon { anchors { left: parent.left; leftMargin: 6; verticalCenter: parent.verticalCenter } iconName: "play"; size: 11; color: "#ffffff" }
                                Text { id: length; anchors { right: parent.right; rightMargin: 7; verticalCenter: parent.verticalCenter } text: photo.modelData.length; color: "#ffffff"; font { pixelSize: 12; features: ({ tnum: 1 }) } }
                            }
                            Rectangle { visible: photo.visualFocus; anchors { fill: parent; margins: 1 } radius: 12; color: "transparent"; border { width: 2; color: Theme.accent } }
                            AbstractButton {
                                id: marker
                                Tip { text: photo.marked ? "Do not select" : "Select"; wanted: marker.hovered }
                                visible: photo.hovered || hovered || photo.marked || page.chosen.length > 0
                                anchors { left: parent.left; top: parent.top; margins: 5 }
                                width: 34
                                height: 34
                                hoverEnabled: true
                                focusPolicy: Qt.NoFocus
                                Accessible.name: "Select"
                                onClicked: page.choose(photo.modelData.path, false)
                                background: null
                                contentItem: Item {
                                    Rectangle {
                                        anchors.centerIn: parent
                                        width: 24
                                        height: 24
                                        radius: 12
                                        color: photo.marked ? Theme.accentStrong : "#66000000"
                                        border { width: photo.marked ? 0 : 1.5; color: "#ffffff" }
                                        Icon { visible: photo.marked; anchors.centerIn: parent; iconName: "check"; size: 14; color: "#ffffff" }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    Rectangle {
        visible: page.phone.transfers.news.length > 0
        anchors { horizontalCenter: parent.horizontalCenter; bottom: bar.visible ? bar.top : parent.bottom; bottomMargin: 14 }
        width: Math.min(page.width - 40, said.implicitWidth + 36)
        height: 40
        radius: 13
        color: Theme.raised
        border.color: Theme.border
        Text {
            id: said
            anchors { left: parent.left; right: parent.right; verticalCenter: parent.verticalCenter; margins: 18 }
            text: page.phone.transfers.news
            textFormat: Text.PlainText
            color: Theme.text
            font.pixelSize: 13
            horizontalAlignment: Text.AlignHCenter
            elide: Text.ElideRight
        }
    }

    SelectionBar {
        id: bar
        count: page.ready ? page.chosen.length : 0
        onCancelled: page.chosen = []
        TextButton { flat: true; text: "Delete"; onClicked: page.askToDelete(page.chosen) }
        TextButton { flat: true; visible: page.width > 560; text: "Move here"; onClicked: { page.gallery.move(page.chosen); page.chosen = [] } }
        TextButton { emphasized: true; text: "Save on this PC"; onClicked: { page.phone.files.fetch(page.chosen); page.chosen = [] } }
    }

    PopupMenu {
        id: menu
        property string path
        function show(which) { path = which; popup() }
        PopupItem { iconName: "receive"; text: "Save on this PC"; onTriggered: page.phone.files.fetch([menu.path]) }
        PopupItem { iconName: "folder"; text: "Save to a folder…"; onTriggered: page.phone.files.fetchTo([menu.path]) }
        PopupItem { iconName: "copy"; text: "Copy"; onTriggered: page.gallery.copy(menu.path) }
        PopupItem { iconName: "open"; text: "Open with a program"; onTriggered: page.phone.files.openFile(menu.path) }
        PopupItem { iconName: "trash"; text: "Delete"; onTriggered: page.askToDelete([menu.path]) }
    }
    Question {
        id: remove
        property var paths: []
        text: paths.length === 1 ? "The phone keeps it in its trash for 30 days" : "The phone keeps them in its trash for 30 days"
        accept: "Delete"
        onAccepted: {
            page.gallery.remove(paths)
            page.chosen = []
        }
    }

    // --- the copy on this PC ---------------------------------------------------------------------------------
    Popup {
        id: keep
        onClosed: if (app.page === "photos/copy") app.page = "photos"
        anchors.centerIn: parent
        width: Math.min(page.width - 40, 440)
        modal: true
        padding: 22
        background: Rectangle { radius: Theme.radiusCard; color: Theme.raised; border.color: Theme.border }
        Overlay.modal: Rectangle { color: Theme.dark ? "#99000000" : "#55201818"; radius: Theme.radius }
        contentItem: Column {
            spacing: 14
            Joint {
                width: parent.width
                height: 92
                points: page.phone.seam
                split: 0.5
                progress: page.backup.running && page.backup.count > 0 ? page.backup.done / page.backup.count : -1
                Column {
                    anchors { left: parent.left; leftMargin: 18; verticalCenter: parent.verticalCenter }
                    spacing: 5
                    Icon { iconName: "folder"; size: 22; color: Theme.pcMark }
                    Text { text: "This PC"; color: Theme.text; font.pixelSize: 14; font.weight: Font.DemiBold }
                }
                rightContent: Column {
                    anchors { left: parent.left; leftMargin: 14; verticalCenter: parent.verticalCenter }
                    spacing: 5
                    Icon { iconName: "photos"; size: 22; color: Theme.phoneMark }
                    Text { width: 130; text: page.phone.name; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 14; font.weight: Font.DemiBold; elide: Text.ElideRight }
                }
            }
            Text { width: parent.width; text: page.backup.text; color: Theme.textDim; font.pixelSize: 13; wrapMode: Text.WordWrap }
            Toggle {
                width: parent.width
                text: "Keep a copy of all photos"
                detail: "Sorted by year and month, and nothing is ever deleted there"
                checked: page.backup.on
                onClicked: page.gallery.setBackup("on", checked)
            }
            Toggle { width: parent.width; text: "Videos, too"; checked: page.backup.videos; onClicked: page.gallery.setBackup("videos", checked) }
            Line {
                text: "Folder"
                detail: page.backup.folder
                clickable: false
                TextButton { implicitHeight: 32; flat: true; text: "Open"; onClicked: page.gallery.showBackupFolder() }
                TextButton { implicitHeight: 32; flat: true; text: "Change"; onClicked: page.gallery.chooseBackupFolder() }
            }
            Row {
                anchors.right: parent.right
                spacing: 6
                TextButton { flat: true; visible: page.backup.on && !page.backup.running; text: "Look at all again"; onClicked: page.gallery.forgetBackup() }
                TextButton {
                    visible: page.phone.connected
                    emphasized: !page.backup.running
                    flat: page.backup.running
                    text: page.backup.running ? "Pause" : "Save new ones now"
                    onClicked: page.backup.running ? page.gallery.pauseBackup() : page.gallery.backUpNow()
                }
            }
        }
    }
}
