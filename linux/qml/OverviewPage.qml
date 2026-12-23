import QtQuick

// What is going on between PC and phone
Page {
    id: page
    readonly property var phone: app.current
    readonly property var call: phone.calls
    readonly property var media: phone.media
    title: "Overview"

    Note {
        visible: !page.phone.connected
        width: parent.width
        bottomPadding: 8
        text: page.phone.name + " is not connected. It connects by itself as soon as it is in the same Wi-Fi and Symbolon is allowed to run in the background there"
    }

    // --- a call ---------------------------------------------------------------------------------------------
    Rectangle {
        id: callCard
        // in a small window the buttons go below the name
        readonly property bool narrow: width < 500 && page.call.state === "ringing"
        visible: page.call.state.length > 0
        width: parent.width
        height: narrow ? 122 : 74
        radius: 14
        color: Theme.surface
        Image {
            id: face
            visible: status === Image.Ready
            anchors { left: parent.left; leftMargin: 14; verticalCenter: parent.top; verticalCenterOffset: 37 }
            width: 46
            height: 46
            source: page.call.photo
            sourceSize: Qt.size(92, 92)
            fillMode: Image.PreserveAspectCrop
        }
        Icon {
            visible: !face.visible
            anchors { left: parent.left; leftMargin: 20; verticalCenter: parent.top; verticalCenterOffset: 37 }
            iconName: "call"
            size: 24
            color: Theme.accent
        }
        Column {
            anchors {
                left: parent.left
                leftMargin: face.visible ? 74 : 62
                right: callCard.narrow || !callButtons.visible ? parent.right : callButtons.left
                rightMargin: 14
                verticalCenter: parent.top
                verticalCenterOffset: 37
            }
            spacing: 3
            Text {
                width: parent.width
                text: page.call.who
                textFormat: Text.PlainText
                color: Theme.text
                font.pixelSize: 15
                font.weight: Font.DemiBold
                elide: Text.ElideRight
            }
            Text {
                width: parent.width
                text: page.call.state === "ringing" ? "Incoming call" : "Call on the phone"
                color: Theme.textDim
                font.pixelSize: 13
                elide: Text.ElideRight
            }
        }
        Row {
            id: callButtons
            visible: page.call.state === "ringing"
            anchors { right: parent.right; rightMargin: 14; bottom: parent.bottom; bottomMargin: callCard.narrow ? 14 : 18 }
            spacing: 6
            TextButton { flat: true; text: "Silence"; onClicked: page.call.act("silence") }
            TextButton { text: "Decline"; onClicked: page.call.act("decline") }
            TextButton { text: "Accept"; emphasized: true; fill: "#1f7a4a"; onClicked: page.call.act("accept") }
        }
    }
    Item { visible: page.call.state.length > 0; width: 1; height: 12 }

    // --- what can be done -----------------------------------------------------------------------------------
    Flow {
        width: parent.width
        spacing: 8
        topPadding: 4
        enabled: page.phone.connected
        TextButton {
            text: "Send files"
            iconName: "send"
            emphasized: true
            onClicked: page.phone.transfers.chooseFiles()
        }
        TextButton {
            text: "Send clipboard"
            iconName: "clipboard"
            onClicked: share.sendClipboard(page.phone)
        }
        TextButton {
            text: page.phone.ringing ? "Stop ringing" : "Ring phone"
            iconName: "bell"
            onClicked: page.phone.ring(!page.phone.ringing)
        }
    }
    Note {
        width: parent.width
        topPadding: 8
        visible: page.phone.connected
        text: "You can also drop files anywhere on this window"
    }

    // --- what the phone plays -------------------------------------------------------------------------------
    Heading {
        visible: page.media.active
        text: "Playing on the phone"
    }
    Item {
        visible: page.media.active
        width: parent.width
        height: 68
        Rectangle {
            id: cover
            anchors.verticalCenter: parent.verticalCenter
            width: 52
            height: 52
            radius: 8
            color: Theme.surface
            Icon {
                anchors.centerIn: parent
                visible: art.status !== Image.Ready
                iconName: "volume"
                size: 22
            }
            Image {
                id: art
                anchors.fill: parent
                source: page.media.cover
                sourceSize: Qt.size(104, 104)
                fillMode: Image.PreserveAspectCrop
                cache: false
            }
        }
        Column {
            anchors { left: cover.right; leftMargin: 14; right: mediaButtons.left; rightMargin: 10; verticalCenter: parent.verticalCenter }
            spacing: 3
            Text {
                width: parent.width
                text: page.media.title.length ? page.media.title : page.media.app
                textFormat: Text.PlainText
                color: Theme.text
                font.pixelSize: 14
                elide: Text.ElideRight
            }
            Text {
                width: parent.width
                text: page.media.artist.length ? page.media.artist : page.media.app
                textFormat: Text.PlainText
                color: Theme.textFaint
                font.pixelSize: 12
                elide: Text.ElideRight
            }
        }
        Row {
            id: mediaButtons
            anchors { right: parent.right; verticalCenter: parent.verticalCenter }
            spacing: 2
            IconButton { iconName: "previous"; tip: "Previous"; enabled: page.media.canPrevious; opacity: enabled ? 1 : 0.35; onClicked: page.media.act("previous", 0) }
            IconButton { iconName: page.media.playing ? "pause" : "play"; iconSize: 22; tip: page.media.playing ? "Pause" : "Play"; onClicked: page.media.act("play-pause", 0) }
            IconButton { iconName: "next"; tip: "Next"; enabled: page.media.canNext; opacity: enabled ? 1 : 0.35; onClicked: page.media.act("next", 0) }
        }
    }

    // --- terminals ------------------------------------------------------------------------------------------
    Heading {
        visible: page.phone.terminal.shells.length > 0
        text: "Terminals on the phone"
    }
    Repeater {
        model: page.phone.terminal.shells
        Line {
            id: shell
            required property var modelData
            text: modelData.name
            detail: modelData.shown ? "Open on the phone" : "Still running"
            iconName: "command"
            iconColor: modelData.shown ? Theme.accent : Theme.textDim
            clickable: false
            IconButton {
                iconName: "close"
                tip: "Close it"
                onClicked: page.phone.terminal.end(shell.modelData.number)
            }
        }
    }

    // --- files ----------------------------------------------------------------------------------------------
    Item {
        width: parent.width
        height: transfersHeading.height
        visible: page.phone.transfers.list.length > 0
        Heading {
            id: transfersHeading
            text: "Transfers"
        }
        TextButton {
            anchors { right: parent.right; bottom: parent.bottom }
            implicitHeight: 30
            flat: true
            text: "Clear"
            onClicked: page.phone.transfers.clear()
        }
    }
    Repeater {
        model: page.phone.transfers.list
        Line {
            id: entry
            required property var modelData
            readonly property bool done: modelData.state === "done"
            text: modelData.title
            detail: modelData.detail
            iconName: modelData.incoming ? "receive" : "send"
            clickable: done
            onClicked: if (done) modelData.open()
            TextButton {
                visible: entry.done && entry.modelData.incoming
                implicitHeight: 32
                flat: true
                text: "Save to…"
                onClicked: page.phone.transfers.saveAs(entry.modelData)
            }
            IconButton {
                visible: entry.done
                iconName: "folder"
                tip: "Show in folder"
                onClicked: entry.modelData.showInFolder()
            }
            IconButton {
                visible: entry.modelData.state === "running"
                iconName: "close"
                tip: "Cancel"
                onClicked: entry.modelData.cancel()
            }
            Rectangle {
                parent: entry
                visible: entry.modelData.state === "running"
                anchors { left: parent.left; leftMargin: 34; right: parent.right; bottom: parent.bottom; bottomMargin: 1 }
                height: 3
                radius: 1.5
                color: Theme.surfaceHover
                Rectangle {
                    width: parent.width * entry.modelData.progress
                    height: parent.height
                    radius: parent.radius
                    color: Theme.accent
                }
            }
        }
    }
}
