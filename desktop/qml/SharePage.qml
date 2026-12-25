import QtQuick
import QtQuick.Controls.Basic
import Symbolon

// Files and a text for devices without Symbolon: straight to those nearby, or by a QR code that opens a page in any browser
Item {
    id: page
    readonly property bool empty: web.items.length === 0 && web.text.length === 0 && !web.receive && !writing
    readonly property bool wide: width >= 640
    property bool writing: false
    readonly property string time: Math.floor(web.left / 60) + ":" + String(web.left % 60).padStart(2, "0")

    Component.onCompleted: checkup.look()

    function drop(urls) { web.add(urls) }

    PageTitle {
        id: head
        width: parent.width
        title: "Share with any device"
        IconButton {
            visible: !page.empty
            iconName: "trash"
            tip: "Begin again"
            onClicked: { page.writing = false; web.clear() }
        }
    }

    Flickable {
        id: flick
        anchors { fill: parent; topMargin: head.height }
        contentWidth: width
        contentHeight: all.height + 36
        boundsBehavior: Flickable.StopAtBounds
        clip: true
        ScrollBar.vertical: Bar {}

        Column {
            id: all
            x: 26
            width: Math.min(flick.width - 52, 960)
            spacing: 14

            Joint {
                id: token
                width: parent.width
                height: page.empty ? 236 : page.wide ? 300 : 268
                split: page.empty ? 0.62 : 0.5
                Behavior on split { enabled: !Theme.calm; NumberAnimation { duration: 380; easing.type: Easing.OutCubic } }
                Behavior on height { enabled: !Theme.calm; NumberAnimation { duration: 380; easing.type: Easing.OutCubic } }
                closed: web.on
                missing: !web.on
                rightColor: web.on ? Theme.phone : Theme.tile
                corner: 24
                gap: 16

                // --- what is shared ---------------------------------------------------------------------------
                Column {
                    visible: page.empty
                    anchors { left: parent.left; right: parent.right; margins: 24; verticalCenter: parent.verticalCenter }
                    spacing: 16
                    Text {
                        width: parent.width
                        text: "Drop files here"
                        color: Theme.text
                        font.pixelSize: page.wide ? 24 : 19
                        font.weight: Font.DemiBold
                        wrapMode: Text.WordWrap
                    }
                    Flow {
                        width: parent.width
                        spacing: 8
                        TextButton { text: "Choose files"; iconName: "file"; emphasized: true; onClicked: web.chooseFiles() }
                        TextButton { text: "Folder"; iconName: "folder"; onClicked: web.chooseFolder() }
                        TextButton { text: "Text"; iconName: "text"; onClicked: { page.writing = true; words.forceActiveFocus() } }
                        TextButton { text: "Let others send"; iconName: "receive"; onClicked: { web.receive = true; web.start() } }
                    }
                }
                Column {
                    visible: !page.empty
                    anchors { left: parent.left; right: parent.right; margins: 20; rightMargin: 14; verticalCenter: parent.verticalCenter }
                    spacing: 12
                    Icon { iconName: web.items.length > 0 ? "file" : web.text.length > 0 || page.writing ? "text" : "receive"; size: page.wide ? 40 : 30; color: Theme.pcMark }
                    Text {
                        width: parent.width
                        text: {
                            const parts = []
                            const n = web.items.length
                            if (n === 1)
                                parts.push(web.items[0].name)
                            else if (n > 1)
                                parts.push(n + " things")
                            if (web.text.length > 0 || page.writing)
                                parts.push(n > 0 ? "a text" : "A text")
                            return parts.length > 0 ? parts.join(" and ") : "Files for this PC"
                        }
                        textFormat: Text.PlainText
                        color: Theme.text
                        font.pixelSize: page.wide ? 21 : 17
                        font.weight: Font.DemiBold
                        wrapMode: Text.Wrap
                        maximumLineCount: 3
                        elide: Text.ElideRight
                    }
                    Column {
                        width: parent.width
                        spacing: 8
                        visible: web.on
                        Text {
                            width: parent.width
                            text: "Open for another " + page.time
                            color: Theme.textDim
                            font.pixelSize: 14
                            font.features: { "tnum": 1 }
                            wrapMode: Text.WordWrap
                        }
                        Flow {
                            width: parent.width
                            spacing: 8
                            TextButton { text: "Stop sharing"; iconName: "stop"; emphasized: true; onClicked: web.stop() }
                            TextButton { text: page.wide ? "10 more minutes" : "10 min"; iconName: "plus"; onClicked: web.more() }
                        }
                    }
                    TextButton { visible: !web.on; text: "Open for any browser"; iconName: "qr"; emphasized: true; onClicked: web.start() }
                }

                // --- for whom -----------------------------------------------------------------------------------
                rightContent: [
                    Column {
                        visible: !web.on
                        anchors.centerIn: parent
                        width: parent.width - 36
                        spacing: 12
                        Icon { anchors.horizontalCenter: parent.horizontalCenter; iconName: "globe"; size: 38; color: Theme.textFaint }
                        Text {
                            width: parent.width
                            text: !page.wide ? "Any browser" : page.empty ? "To devices nearby at once, and to all others through their browser" : "A QR code opens it in the browser of any device in the same network"
                            color: Theme.textDim
                            font.pixelSize: 13
                            lineHeight: 1.2
                            wrapMode: Text.WordWrap
                            horizontalAlignment: Text.AlignHCenter
                        }
                    },
                    Column {
                        visible: web.on && web.link.length > 0
                        anchors.centerIn: parent
                        spacing: 10
                        Rectangle {
                            anchors.horizontalCenter: parent.horizontalCenter
                            width: code.width + 22
                            height: width
                            radius: 16
                            color: "#ffffff"
                            QrCode {
                                id: code
                                anchors.centerIn: parent
                                width: Math.min(token.height - 92, token.width / 2 - 70)
                                height: width
                                text: web.link
                                color: "#141216"
                            }
                        }
                        Row {
                            anchors.horizontalCenter: parent.horizontalCenter
                            spacing: 2
                            TextButton {
                                property bool done: false
                                anchors.verticalCenter: parent.verticalCenter
                                flat: true
                                text: done ? "Copied" : page.wide ? "Copy the link" : "Link"
                                iconName: done ? "check" : "copy"
                                onClicked: { web.copyLink(); done = true; again.restart() }
                                Timer { id: again; interval: 2000; onTriggered: parent.done = false }
                            }
                            IconButton {
                                anchors.verticalCenter: parent.verticalCenter
                                visible: web.addressCount > 1
                                iconName: "sync"
                                tip: "If the page does not open, try the next address of this PC. Now it is " + web.shortLink + "."
                                onClicked: web.nextAddress()
                            }
                        }
                    },
                    Text {
                        visible: web.on && web.link.length === 0
                        anchors.centerIn: parent
                        width: parent.width - 40
                        text: "This PC is not in any network at the moment"
                        color: Theme.text
                        font.pixelSize: 14
                        wrapMode: Text.WordWrap
                        horizontalAlignment: Text.AlignHCenter
                    }
                ]
            }

            NearbyCard { width: parent.width }

            // --- the parts ---------------------------------------------------------------------------------------
            Card {
                visible: web.items.length > 0
                width: parent.width
                title: "Files"
                iconName: "folder"
                tools: [
                    IconButton { iconName: "folder"; tip: "Add a folder"; onClicked: web.chooseFolder() },
                    IconButton { iconName: "plus"; tip: "Add files"; onClicked: web.chooseFiles() }
                ]
                Repeater {
                    model: SyncedList { key: "key"; list: web.items }
                    Line {
                        required property var modelData
                        text: modelData.name
                        detail: modelData.detail
                        iconName: modelData.icon
                        picture: modelData.picture
                        plate: Theme.pc
                        iconColor: Theme.pcMark
                        clickable: false
                        IconButton { iconName: "close"; tip: "Do not share this any more"; onClicked: web.remove(modelData.key) }
                    }
                }
            }
            Card {
                visible: web.text.length > 0 || page.writing
                width: parent.width
                title: "Text"
                iconName: "text"
                tools: IconButton { iconName: "close"; tip: "Do not share a text"; onClicked: { page.writing = false; words.text = ""; web.text = "" } }
                ScrollView {
                    width: parent.width
                    height: Math.min(190, Math.max(76, words.implicitHeight))
                    TextArea {
                        id: words
                        text: web.text
                        onTextChanged: if (text !== web.text) settle.restart()
                        Timer { id: settle; interval: 500; onTriggered: web.text = words.text }
                        placeholderText: "A link, a password for the Wi-Fi, an address…"
                        placeholderTextColor: Theme.textFaint
                        textFormat: TextEdit.PlainText
                        wrapMode: TextArea.Wrap
                        color: Theme.text
                        selectionColor: Theme.accentStrong
                        selectedTextColor: "#ffffff"
                        font.pixelSize: 14
                        selectByMouse: true
                        ContextMenu.menu: EditMenu {}
                        padding: 12
                        background: Rectangle { radius: 12; color: Theme.tile; border { width: words.activeFocus ? 1.5 : 0; color: Theme.accent } }
                    }
                }
            }
            Card {
                visible: !page.empty
                width: parent.width
                Toggle {
                    width: parent.width
                    text: "The others may send files to this PC"
                    detail: "They arrive in your folder for received files"
                    checked: web.receive
                    onToggled: web.receive = checked
                }
                Flow {
                    width: parent.width
                    spacing: 8
                    TextButton { visible: web.items.length === 0; text: "Add files"; iconName: "file"; onClicked: web.chooseFiles() }
                    TextButton { visible: web.text.length === 0 && !page.writing; text: "Add a text"; iconName: "text"; onClicked: { page.writing = true; words.forceActiveFocus() } }
                }
            }

            Card {
                visible: web.visits.length > 0
                width: parent.width
                title: "What has happened"
                iconName: "history"
                Repeater {
                    model: SyncedList { key: "key"; list: web.visits }
                    VisitLine {
                        required property var modelData
                        entry: modelData
                        onOpened: web.open(modelData.key)
                        onFolderWanted: web.showInFolder(modelData.key)
                    }
                }
            }

            // --- being found ---------------------------------------------------------------------------------------
            Card {
                width: parent.width
                title: "Let others find this PC"
                iconName: "receive"
                Toggle {
                    width: parent.width
                    text: "Quick Share"
                    detail: "For Android phones, which have it already. Sending to them works without this switch."
                    checked: quickShare.on
                    onToggled: quickShare.on = checked
                }
                Note { visible: quickShare.problem.length > 0; width: parent.width; text: quickShare.problem }
                Toggle {
                    width: parent.width
                    text: "LocalSend"
                    detail: "For iPhones, Windows and Macs with the free app LocalSend. Sending to them needs this switch, too."
                    checked: localSend.on
                    onToggled: {
                        localSend.on = checked
                        localSend.watch(checked)
                    }
                }
                Note { visible: localSend.problem.length > 0; width: parent.width; text: localSend.problem }
                Note { width: parent.width; text: "Whoever sends something to this PC has to be let in every time" }
            }
            Note {
                visible: page.empty || web.on
                width: parent.width
                text: "The page for browsers ends after ten minutes. It is not encrypted, so better use a paired phone or a device nearby for anything secret in a foreign Wi-Fi."
            }
        }
    }
}
