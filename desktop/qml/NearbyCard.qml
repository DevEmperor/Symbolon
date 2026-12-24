import QtQuick
import QtQuick.Controls.Basic
import Symbolon

// The devices close by, no matter whether they speak Quick Share or LocalSend, and what goes to them and comes from them
Card {
    id: card
    readonly property var ways: ({ quick: quickShare, local: localSend })
    readonly property int files: web.items.length
    readonly property bool something: files > 0 || web.text.length > 0
    readonly property var devices: tag(quickShare.devices, "quick").concat(tag(localSend.devices, "local"))
    readonly property var visits: tag(quickShare.visits, "quick").concat(tag(localSend.visits, "local")).sort((a, b) => b.time - a.time).slice(0, 12)

    title: "Devices nearby"
    iconName: "wifi"
    tools: IconButton { iconName: "sync"; tip: "Look again"; onClicked: card.look() }

    function tag(list, way) { return list.map(entry => Object.assign({}, entry, { id: way + entry.key, way: way })) }
    function look() {
        quickShare.refresh()
        localSend.refresh()
    }
    function send(device) {
        const way = ways[device.way]
        if (files > 0)
            way.send(device.key, web.urls())
        else if (web.text.length > 0)
            way.sendText(device.key, web.text)
        else
            way.chooseFiles(device.key)
    }

    // phones only show themselves if somebody has something for them
    onSomethingChanged: quickShare.call(something)
    Component.onCompleted: {
        quickShare.watch(true)
        localSend.watch(true)
        if (something)
            quickShare.call(true)
    }
    Component.onDestruction: {
        quickShare.watch(false)
        quickShare.hideCode()
        localSend.watch(false)
    }
    Connections {
        target: web
        function onChanged() { quickShare.hideCode() }  // it stands for what was chosen before
    }

    Repeater {
        model: [quickShare, localSend]
        Rectangle {
            id: question
            required property var modelData
            readonly property var asking: modelData.asking
            visible: asking.title !== undefined
            width: parent.width
            height: visible ? asked.height + 28 : 0
            radius: 14
            color: Theme.phone
            Column {
                id: asked
                anchors { left: parent.left; right: parent.right; margins: 16; verticalCenter: parent.verticalCenter }
                spacing: 6
                Text { width: parent.width; text: question.asking.title ?? ""; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 15; font.weight: Font.DemiBold; wrapMode: Text.Wrap }
                Text { visible: text.length > 0; width: parent.width; text: question.asking.detail ?? ""; textFormat: Text.PlainText; color: Theme.textDim; font.pixelSize: 13; wrapMode: Text.Wrap; maximumLineCount: 8; elide: Text.ElideRight }
                Text { visible: text.length > 0; width: parent.width; text: question.asking.pin ?? ""; color: Theme.textDim; font.pixelSize: 13; font.features: { "tnum": 1 } wrapMode: Text.Wrap }
                Flow {
                    width: parent.width
                    topPadding: 6
                    spacing: 8
                    TextButton { text: question.asking.text ? "Copy" : "Accept"; iconName: question.asking.text ? "copy" : "check"; emphasized: true; onClicked: question.modelData.answer(true) }
                    TextButton { text: question.asking.text ? "Close" : "Decline"; onClicked: question.modelData.answer(false) }
                }
            }
        }
    }

    Repeater {
        model: SyncedList { key: "id"; list: card.devices }
        Line {
            required property var modelData
            text: modelData.name
            detail: modelData.usable ? (modelData.detail.length > 0 ? modelData.detail + ", " : "") + (modelData.way === "quick" ? "Quick Share" : "LocalSend") : modelData.detail
            iconName: modelData.icon
            plate: modelData.small ? Theme.phone : Theme.pc
            iconColor: modelData.small ? Theme.phoneMark : Theme.pcMark
            clickable: false
            IconButton { visible: modelData.usable; anchors.verticalCenter: parent.verticalCenter; iconName: "clipboard"; tip: "Send the text on the clipboard"; onClicked: card.ways[modelData.way].sendClipboard(modelData.key) }
            TextButton {
                visible: modelData.usable
                anchors.verticalCenter: parent.verticalCenter
                text: card.files === 1 ? "Send the file" : card.files > 1 ? "Send " + card.files + " files" : card.something ? "Send the text" : "Choose files"
                iconName: "send"
                onClicked: card.send(modelData)
            }
        }
    }
    Row {
        visible: card.devices.length === 0
        width: parent.width
        spacing: 12
        height: Math.max(40, hint.height)
        BusyDots { id: dots; anchors.verticalCenter: parent.verticalCenter }
        Text {
            id: hint
            anchors.verticalCenter: parent.verticalCenter
            width: parent.width - dots.width - 12
            text: localSend.on ? "Open Quick Share or LocalSend on the other device, in the same network" : "Open Quick Share on the phone, in the same network, and let everyone nearby see it"
            color: Theme.textDim
            font.pixelSize: 13
            wrapMode: Text.WordWrap
        }
    }

    // --- the way without searching ---------------------------------------------------------------------------
    Line {
        visible: card.something && quickShare.code.length === 0 && !web.on  // one code at a time
        text: "A phone does not appear?"
        detail: "It gets everything by scanning a code with its camera"
        iconName: "qr"
        plate: Theme.plate
        clickable: false
        TextButton { anchors.verticalCenter: parent.verticalCenter; text: "Show the code"; onClicked: quickShare.showCode(web.urls(), web.text) }
    }
    Row {
        visible: quickShare.code.length > 0
        width: parent.width
        spacing: 18
        topPadding: 6
        bottomPadding: 6
        Rectangle {
            id: plate
            width: 176
            height: 176
            radius: 16
            color: "#ffffff"
            QrCode { anchors.centerIn: parent; width: 154; height: 154; text: quickShare.code; color: "#141216" }
        }
        Column {
            anchors.verticalCenter: parent.verticalCenter
            width: parent.width - plate.width - 18
            spacing: 12
            Text {
                width: parent.width
                text: "Scan this with the camera of an Android phone. Quick Share opens there, and the phone gets everything without another question."
                color: Theme.text
                font.pixelSize: 14
                lineHeight: 1.2
                wrapMode: Text.WordWrap
            }
            TextButton { text: "Hide the code"; onClicked: quickShare.hideCode() }
        }
    }

    // it may well let the phone through, and still not this
    Line {
        visible: card.devices.length === 0 && checkup.firewall.length > 0
        text: "Nobody appears?"
        detail: checkup.firewall + " may keep them away. Let devices of your own network through."
        iconName: "warning"
        plate: Theme.plate
        iconColor: Theme.accent
        clickable: false
        TextButton { anchors.verticalCenter: parent.verticalCenter; text: "Let them through"; onClicked: checkup.openFirewall(true) }
    }

    Repeater {
        model: SyncedList { key: "id"; list: card.visits }
        VisitLine {
            required property var modelData
            entry: modelData
            stoppable: true
            onOpened: card.ways[modelData.way].open(modelData.key)
            onFolderWanted: card.ways[modelData.way].showInFolder(modelData.key)
            onStopped: card.ways[modelData.way].cancel(modelData.key)
        }
    }
}
