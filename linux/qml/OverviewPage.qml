import QtQuick

// What is going on between PC and phone
Page {
    id: page
    readonly property var phone: app.current
    title: "Overview"

    Note {
        visible: !page.phone.connected
        width: parent.width
        bottomPadding: 8
        text: page.phone.name + " is not connected. It connects by itself as soon as it is in the same Wi-Fi and Symbolon is allowed to run in the background there."
    }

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
        text: "You can also drop files anywhere on this window."
    }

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
            text: modelData.title
            detail: modelData.detail
            iconName: modelData.incoming ? "receive" : "send"
            clickable: modelData.state === "done"
            onClicked: if (clickable) modelData.open()
            IconButton {
                visible: entry.modelData.state === "done"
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
