import QtQuick
import QtQuick.Controls.Basic
import Symbolon

// Folders that are the same on both sides. Each is a pair: on the left the folder of this PC, on the right the one of the
// phone, and on the line between them the direction
Item {
    id: page
    readonly property var phone: app.current
    readonly property var sync: phone.sync
    // the pair that is being written, or nothing
    property var draft: null

    readonly property var ways: [
        { id: "pc", text: "To this PC", icon: "to-left" }, { id: "both", text: "Both ways", icon: "swap" }, { id: "phone", text: "To the phone", icon: "to-right" }
    ]
    readonly property var chips: [
        { path: "DCIM/Camera", text: "Camera", icon: "camera" }, { path: "Pictures/Screenshots", text: "Screenshots", icon: "image" }, { path: "Download", text: "Download", icon: "receive" },
        { path: "Documents", text: "Documents", icon: "text" }, { path: "Music", text: "Music", icon: "music" }, { path: "Movies", text: "Movies", icon: "video" }
    ]
    readonly property string storage: "/storage/emulated/0"
    readonly property var ideas: [
        { local: sync.places.documents + "/" + phone.name.replace(/\//g, " "), remote: storage + "/Documents", way: "both" },
        { local: sync.places.pictures + "/Screenshots", remote: storage + "/Pictures/Screenshots", way: "pc" },
        { local: sync.places.music, remote: storage + "/Music", way: "phone" }
    ].filter(idea => sync.list && sync.problem(idea) === "")   // the list is named here so that an idea goes once it is taken

    function nameOf(path) { return path.split("/").pop() }
    function short(path) {
        const home = sync.places.home
        const text = path.startsWith(home + "/") ? path.slice(home.length + 1) : path.startsWith(storage + "/") ? path.slice(storage.length + 1) : path
        const cut = text.lastIndexOf("/")
        return cut > 0 ? "in " + text.slice(0, cut) : path.startsWith(storage + "/") ? "Phone storage" : path.startsWith(home) ? "Home folder" : ""
    }
    function open(rule) {
        draft = Object.assign({ id: "", local: "", remote: "", way: "both", remove: false, hidden: false, leave: "", every: 60 }, rule ?? {})
        leaveField.text = draft.leave
        editor.contentY = 0
        sync.lookAt(draft.remote || storage)
    }
    function change(values) { draft = Object.assign({}, draft, values) }
    readonly property string problem: draft === null ? "" : sync.problem(draft)
    readonly property bool possible: draft !== null && draft.local.length > 0 && draft.remote.length > 0 && problem === ""

    component Side: Item {
        id: side
        property string path
        property string empty
        property string iconName
        property color mark
        anchors.verticalCenter: parent.verticalCenter
        height: 44
        Icon { id: sign; anchors.verticalCenter: parent.verticalCenter; iconName: side.iconName; size: 22; color: side.mark; opacity: side.path ? 1 : 0.6 }
        Text {
            id: title
            anchors { left: sign.right; leftMargin: 13; right: parent.right; top: parent.top; topMargin: under.visible ? 2 : 12 }
            text: side.path ? page.nameOf(side.path) : side.empty
            textFormat: Text.PlainText
            color: side.path ? Theme.text : Theme.textDim
            font { pixelSize: 15; weight: Font.DemiBold }
            elide: Text.ElideMiddle
        }
        Text {
            id: under
            visible: text.length > 0
            anchors { left: title.left; right: parent.right; bottom: parent.bottom; bottomMargin: 2 }
            text: side.path ? page.short(side.path) : ""
            textFormat: Text.PlainText
            color: Theme.textDim
            font.pixelSize: 12
            elide: Text.ElideMiddle
        }
    }
    // The two folders and what happens between them
    component Folders: Joint {
        id: pair
        property var rule
        property bool turns: false  // a click on the sign in the middle changes the direction
        signal turned
        points: page.phone.seam
        swing: 9
        corner: Theme.radiusCard
        Side { anchors { left: parent.left; leftMargin: 18; right: parent.right; rightMargin: 26 } path: pair.rule.local; empty: "Folder on this PC"; iconName: "monitor"; mark: Theme.pcMark }
        rightContent: Side { anchors { left: parent.left; leftMargin: 26; right: parent.right; rightMargin: 14 } path: pair.rule.remote; empty: "Folder on the phone"; iconName: "phone"; mark: Theme.phoneMark }
        AbstractButton {
            id: turner
            Tip { text: page.ways.find(w => w.id === pair.rule.way).text + ", a click changes the direction"; wanted: turner.hovered && pair.turns }
            parent: pair
            x: pair.middle - width / 2
            anchors.verticalCenter: parent.verticalCenter
            width: 40
            height: 40
            enabled: pair.turns
            hoverEnabled: true
            Accessible.name: "Direction: " + page.ways.find(w => w.id === pair.rule.way).text
            onClicked: pair.turned()
            background: Rectangle {
                radius: 20
                color: parent.hovered ? Theme.accentSoft : Theme.card
                border { width: parent.visualFocus ? 2 : 0; color: Theme.accent }
                Behavior on color { ColorAnimation { duration: Theme.animFast } }
            }
            contentItem: Item { Icon { anchors.centerIn: parent; iconName: page.ways.find(w => w.id === pair.rule.way).icon; size: 20; color: Theme.accent } }
        }
    }

    // --- all of them ------------------------------------------------------------------------------------------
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
            spacing: 12
            Repeater {
                model: SyncedList { key: "id"; list: page.sync.list }
                Column {
                    id: entry
                    required property var modelData
                    width: all.width
                    spacing: 2
                    TapHandler { acceptedButtons: Qt.RightButton; onTapped: menu.show(entry.modelData, null) }
                    AbstractButton {
                        id: body
                        width: parent.width
                        height: 82
                        hoverEnabled: true
                        padding: 0
                        opacity: entry.modelData.on ? 1 : 0.55
                        Behavior on opacity { NumberAnimation { duration: Theme.animFast } }
                        Accessible.name: page.nameOf(entry.modelData.local) + " on this PC and " + page.nameOf(entry.modelData.remote) + " on the phone"
                        onClicked: page.open(entry.modelData)
                        background: Rectangle { visible: body.visualFocus; anchors { fill: parent; margins: -3 } color: "transparent"; radius: Theme.radiusCard + 3; border { width: 2; color: Theme.accent } }
                        contentItem: Folders {
                            rule: entry.modelData
                            closed: entry.modelData.on && page.phone.connected
                            gap: 8
                            progress: entry.modelData.running && entry.modelData.count > 0 ? entry.modelData.done / entry.modelData.count : -1
                        }
                    }
                    Item {
                        width: parent.width
                        height: Math.max(40, says.height + 12)
                        BusyDots { id: busy; visible: entry.modelData.running; x: 10; anchors.verticalCenter: parent.verticalCenter }
                        Icon {
                            visible: !entry.modelData.running
                            x: 14
                            anchors.verticalCenter: parent.verticalCenter
                            iconName: entry.modelData.wrong ? "warning" : !entry.modelData.on ? "pause" : page.phone.connected ? "check" : "clock"
                            size: 16
                            color: entry.modelData.wrong ? Theme.warning : Theme.textDim
                        }
                        Column {
                            id: says
                            anchors { left: parent.left; leftMargin: 42; right: tools.left; rightMargin: 8; verticalCenter: parent.verticalCenter }
                            Text { width: parent.width; text: entry.modelData.text; textFormat: Text.PlainText; color: entry.modelData.wrong ? Theme.text : Theme.textDim; font.pixelSize: 13; wrapMode: Text.Wrap }
                            Text { visible: text.length > 0; width: parent.width; text: entry.modelData.trouble; textFormat: Text.PlainText; color: Theme.textDim; font.pixelSize: 12; wrapMode: Text.Wrap; maximumLineCount: 2; elide: Text.ElideRight }
                        }
                        Row {
                            id: tools
                            anchors { right: parent.right; verticalCenter: parent.verticalCenter }
                            IconButton { anchors.verticalCenter: parent.verticalCenter; visible: entry.modelData.on && page.phone.connected; enabled: !entry.modelData.running; iconName: "sync"; tip: "Sync now"; onClicked: page.sync.syncNow(entry.modelData.id) }
                            IconButton { anchors.verticalCenter: parent.verticalCenter; iconName: "open"; tip: "Open the folder on this PC"; onClicked: page.sync.show(entry.modelData.id) }
                            IconButton { id: more; anchors.verticalCenter: parent.verticalCenter; iconName: "more"; tip: "More"; onClicked: menu.show(entry.modelData, more) }
                            Toggle { anchors.verticalCenter: parent.verticalCenter; width: 40; Accessible.name: "Keep these folders in sync"; checked: entry.modelData.on; onClicked: page.sync.setOn(entry.modelData.id, checked) }
                        }
                    }
                    // everything is gone on one side
                    Flow {
                        visible: entry.modelData.gone !== ""
                        x: 42
                        width: parent.width - x
                        spacing: 8
                        bottomPadding: 8
                        TextButton { implicitHeight: 34; text: "Copy everything back"; onClicked: page.sync.bringBack(entry.modelData.id) }
                        TextButton { implicitHeight: 34; text: entry.modelData.gone === "pc" ? "Delete on the phone as well" : "Delete here as well"; onClicked: page.sync.deleteToo(entry.modelData.id) }
                    }
                }
            }
            Text {
                visible: page.ideas.length > 0
                topPadding: page.sync.list.length > 0 ? 12 : 4
                bottomPadding: 2
                width: parent.width
                text: page.sync.list.length > 0 ? "Ideas" : "Folders that are the same on this PC and on the phone, without anybody having to think of it"
                color: Theme.textDim
                font.pixelSize: 14
                wrapMode: Text.Wrap
            }
            Repeater {
                model: page.ideas
                AbstractButton {
                    id: idea
                    required property var modelData
                    width: all.width - 50
                    height: 70
                    hoverEnabled: true
                    padding: 0
                    opacity: hovered || visualFocus ? 1 : 0.72
                    Behavior on opacity { NumberAnimation { duration: Theme.animFast } }
                    Accessible.name: "Add: " + page.nameOf(modelData.local) + " and " + page.nameOf(modelData.remote)
                    onClicked: page.open(modelData)
                    background: null
                    contentItem: Folders { rule: idea.modelData; closed: idea.hovered; gap: 10 }
                    IconButton { anchors { left: parent.right; leftMargin: 8; verticalCenter: parent.verticalCenter } iconName: "plus"; tip: "Choose this"; onClicked: page.open(idea.modelData) }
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
        PopupItem { text: "Sync now"; iconName: "sync"; enabled: (menu.rule.on ?? false) && !menu.rule.running && page.phone.connected; onTriggered: page.sync.syncNow(menu.rule.id) }
        PopupItem { text: "Open the folder on this PC"; iconName: "open"; onTriggered: page.sync.show(menu.rule.id) }
        PopupItem { text: "Edit"; iconName: "edit"; onTriggered: page.open(menu.rule) }
        PopupItem { text: "Remove"; iconName: "trash"; onTriggered: { gone.rule = menu.rule; gone.open() } }
    }
    Question {
        id: gone
        property var rule: ({})
        title: "Stop syncing these folders?"
        text: "The files stay where they are, on this PC and on the phone"
        accept: "Stop syncing"
        onAccepted: page.sync.remove(rule.id)
    }
    Connections {
        target: page.sync
        function onLocalChosen(folder) { if (page.draft) page.change({ local: folder }) }
    }

    // --- one of them ------------------------------------------------------------------------------------------
    Flickable {
        id: editor
        visible: page.draft !== null
        anchors { left: parent.left; right: parent.right; top: parent.top; bottom: buttons.top }
        contentHeight: form.height + 20
        boundsBehavior: Flickable.StopAtBounds
        clip: true
        ScrollBar.vertical: Bar {}
        readonly property bool narrow: width < 620
        readonly property var shown: page.draft ?? { id: "", local: "", remote: "", way: "both", remove: false, hidden: false, leave: "", every: 60 }

        component Head: Text { color: Theme.textDim; font.pixelSize: 13; bottomPadding: 6 }
        component Plate: Rectangle {
            default property alias content: rows.data
            width: parent.width
            height: rows.height + 16
            radius: Theme.radiusCard
            color: Theme.card
            Column { id: rows; x: 18; y: 8; width: parent.width - 36 }
        }

        Column {
            id: form
            x: 26
            width: Math.min(parent.width - 46, 860)
            spacing: 18
            Folders {
                width: parent.width
                height: 104
                rule: editor.shown
                closed: page.possible
                gap: 12
                turns: true
                onTurned: page.change({ way: page.ways[(page.ways.findIndex(w => w.id === editor.shown.way) + 1) % 3].id })
            }
            Row {
                visible: page.problem !== ""
                width: parent.width
                spacing: 10
                Icon { iconName: "warning"; size: 16; color: Theme.warning }
                Text { width: parent.width - 30; text: page.problem; color: Theme.text; font.pixelSize: 13; wrapMode: Text.Wrap }
            }
            Choice {
                options: page.ways
                chosen: editor.shown.way
                onPicked: id => page.change({ way: id })
            }
            Grid {
                width: parent.width
                columns: editor.narrow ? 1 : 2
                columnSpacing: 24
                rowSpacing: 18
                readonly property real part: editor.narrow ? width : (width - columnSpacing) / 2
                Column {
                    width: parent.part
                    spacing: 6
                    Head { text: "On this PC" }
                    Field {
                        width: parent.width
                        text: editor.shown.local
                        placeholderText: "Folder"
                        Accessible.name: "Folder on this PC"
                        onTextEdited: page.change({ local: text })
                    }
                    TextButton { text: "Choose folder"; iconName: "folder"; onClicked: page.sync.chooseLocal(editor.shown.local) }
                }
                Column {
                    id: remote
                    width: parent.part
                    spacing: 6
                    readonly property var look: page.sync.look
                    function take(path) { page.sync.lookAt(path); page.change({ remote: path }) }
                    Head { text: "On the phone" }
                    Flow {
                        width: parent.width
                        spacing: 6
                        Repeater {
                            model: page.chips
                            TextButton { required property var modelData; implicitHeight: 34; text: modelData.text; iconName: modelData.icon; emphasized: editor.shown.remote === page.storage + "/" + modelData.path; onClicked: remote.take(page.storage + "/" + modelData.path) }
                        }
                    }
                    Rectangle {
                        width: parent.width
                        height: 210
                        radius: Theme.radiusCard
                        color: Theme.phone
                        Flickable {
                            id: way
                            anchors { left: parent.left; leftMargin: 6; right: plus.left; top: parent.top; topMargin: 6 }
                            height: 34
                            contentWidth: steps.width
                            contentX: Math.max(0, contentWidth - width)
                            clip: true
                            Row {
                                id: steps
                                Repeater {
                                    model: remote.look.trail ?? []
                                    Row {
                                        id: step
                                        required property var modelData
                                        required property int index
                                        Icon { visible: step.index > 0; anchors.verticalCenter: parent.verticalCenter; iconName: "forward"; size: 13; color: Theme.phoneMark }
                                        TextButton { implicitHeight: 34; flat: true; text: step.modelData.name; onClicked: remote.take(step.modelData.path) }
                                    }
                                }
                            }
                        }
                        IconButton { id: plus; anchors { right: parent.right; rightMargin: 4; top: parent.top; topMargin: 4 } iconName: "plus"; tip: "New folder"; onClicked: { newName.text = ""; make.open() } }
                        ListView {
                            anchors { fill: parent; topMargin: 44; bottomMargin: 6; leftMargin: 8; rightMargin: 4 }
                            clip: true
                            boundsBehavior: Flickable.StopAtBounds
                            model: remote.look.folders ?? []
                            opacity: remote.look.loading ? 0.5 : 1
                            Behavior on opacity { NumberAnimation { duration: Theme.animFast } }
                            ScrollBar.vertical: Bar {}
                            delegate: AbstractButton {
                                id: folder
                                required property var modelData
                                width: ListView.view.width - 8
                                height: 40
                                hoverEnabled: true
                                Accessible.name: modelData.name
                                onClicked: remote.take(modelData.path)
                                background: Rectangle { radius: 10; color: folder.hovered || folder.visualFocus ? Theme.phoneTile : "transparent" }
                                contentItem: Item {
                                    Icon { id: folderSign; x: 8; anchors.verticalCenter: parent.verticalCenter; iconName: "folder"; size: 18; color: Theme.phoneMark }
                                    Text { anchors { left: folderSign.right; leftMargin: 11; right: parent.right; rightMargin: 8; verticalCenter: parent.verticalCenter } text: folder.modelData.name; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 14; elide: Text.ElideMiddle }
                                }
                            }
                        }
                        Text {
                            anchors.centerIn: parent
                            width: parent.width - 40
                            horizontalAlignment: Text.AlignHCenter
                            visible: !remote.look.loading && (remote.look.folders ?? []).length === 0
                            text: remote.look.error ? remote.look.error : !page.phone.connected ? "The phone is not connected" : "No folders in here"
                            color: Theme.textDim
                            font.pixelSize: 13
                            wrapMode: Text.Wrap
                        }
                    }
                }
            }
            Plate {
                Toggle {
                    width: parent.width
                    text: editor.shown.way === "phone" ? "Also delete on the phone" : editor.shown.way === "pc" ? "Also delete on this PC" : "Also delete on the other side"
                    detail: "What is deleted goes into the trash. When this is off, it stays."
                    checked: editor.shown.remove
                    onClicked: page.change({ remove: checked })
                }
                Toggle {
                    width: parent.width
                    text: "Hidden files as well"
                    detail: "Names that begin with a dot"
                    checked: editor.shown.hidden
                    onClicked: page.change({ hidden: checked })
                }
                Text { topPadding: 10; bottomPadding: 6; text: "Look for changes"; color: Theme.text; font.pixelSize: 14 }
                Choice {
                    bottomPadding: 8
                    options: [{ id: 15, text: "15 s" }, { id: 60, text: "1 min" }, { id: 300, text: "5 min" }, { id: 900, text: "15 min" }, { id: 0, text: "Only when asked" }]
                    chosen: editor.shown.every
                    onPicked: id => page.change({ every: id })
                }
                Text { visible: editor.shown.every > 0; width: parent.width; bottomPadding: 6; text: "Changes on this PC are noticed at once"; color: Theme.textFaint; font.pixelSize: 12; wrapMode: Text.Wrap }
            }
            Plate {
                Text { topPadding: 6; text: "Leave out"; color: Theme.text; font.pixelSize: 14 }
                Text { width: parent.width; topPadding: 2; bottomPadding: 10; text: "One pattern in each line, as in a .gitignore. A line with ! in front is an exception."; color: Theme.textFaint; font.pixelSize: 12; wrapMode: Text.Wrap }
                Rectangle {
                    width: parent.width
                    height: Math.max(76, leaveField.implicitHeight)
                    radius: 11
                    color: Theme.surface
                    border { width: leaveField.activeFocus ? 1.5 : 1; color: leaveField.activeFocus ? Theme.accent : Theme.border }
                    TextArea {
                        id: leaveField
                        anchors.fill: parent
                        padding: 12
                        Accessible.name: "Leave out"
                        placeholderText: "*.tmp\nOld/"
                        placeholderTextColor: Theme.textFaint
                        color: Theme.text
                        font.pixelSize: 14
                        wrapMode: TextArea.Wrap
                        selectByMouse: true
                        ContextMenu.menu: EditMenu {}
                        selectionColor: Theme.accentStrong
                        selectedTextColor: "#ffffff"
                        background: null
                        onTextChanged: if (page.draft && page.draft.leave !== text) page.change({ leave: text })
                    }
                }
                Flow {
                    width: parent.width
                    topPadding: 10
                    bottomPadding: 6
                    spacing: 6
                    Repeater {
                        model: [
                            { text: "Programming", lines: "node_modules/\nbuild/\ndist/\ntarget/\n__pycache__/" },
                            { text: "Version control", lines: ".git/\n.svn/\n.hg/" },
                            { text: "Temporary files", lines: "*.tmp\n*.bak\n*.swp\n*.log\n*~\ncache/" }
                        ].filter(p => !leaveField.text.includes(p.lines))
                        TextButton {
                            required property var modelData
                            implicitHeight: 34
                            text: modelData.text
                            iconName: "plus"
                            onClicked: leaveField.text = (leaveField.text.trim() ? leaveField.text.trim() + "\n" : "") + modelData.lines
                        }
                    }
                }
            }
        }
    }
    Question {
        id: make
        title: "New folder"
        accept: "Create"
        possible: newName.text.trim().length > 0
        onOpened: newName.forceActiveFocus()
        onAccepted: { page.sync.newFolder(newName.text.trim()); page.change({ remote: page.sync.look.path + "/" + newName.text.trim().replace(/\//g, " ") }) }
        Field { id: newName; width: parent.width; placeholderText: "Name"; onAccepted: if (make.possible) { make.close(); make.accepted() } }
    }
    Row {
        id: buttons
        visible: page.draft !== null
        height: visible ? 62 : 0
        anchors { right: parent.right; rightMargin: 24; bottom: parent.bottom }
        spacing: 8
        TextButton { anchors.verticalCenter: parent.verticalCenter; text: "Cancel"; onClicked: page.draft = null }
        TextButton { anchors.verticalCenter: parent.verticalCenter; text: "Save"; emphasized: true; enabled: page.possible; onClicked: { const rule = page.draft; page.draft = null; page.sync.save(rule) } }
    }
}
