import QtQuick
import QtQuick.Controls.Basic
import Symbolon

// The notifications that are on the phone at the moment
Item {
    id: page
    readonly property var phone: app.current
    readonly property var list: phone.notifications.list
    // answers that are being written, by key: an entry that is scrolled away does not exist for a while
    readonly property var answers: ({})

    PageTitle {
        id: head
        width: parent.width
        title: "Notifications"
        TextButton {
            visible: page.list.length > 0
            implicitHeight: 32
            flat: true
            text: "Dismiss all"
            onClicked: page.phone.notifications.dismissAll()
        }
    }
    Missing {
        id: missing
        y: page.height * 0.36
        need: "notifications"
        permission: "to read notifications"
    }
    Empty {
        visible: !missing.blocked && page.list.length === 0
        y: page.height * 0.36
        title: "No notifications"
        text: "What appears on " + page.phone.name + " is shown here as well"
    }

    ListView {
        id: view
        visible: !missing.blocked
        anchors { fill: parent; topMargin: head.height; leftMargin: 26 }
        clip: true
        model: SyncedList { list: page.list }
        boundsBehavior: Flickable.StopAtBounds
        ScrollBar.vertical: Bar {}
        bottomMargin: 20
        delegate: Item {
            id: entry
            required property var modelData
            property bool replying: false
            readonly property bool last: ListView.view && index === ListView.view.count - 1
            required property int index
            width: Math.min(view.width - 26, 660)
            height: body.height + 25

            Image {
                id: picture
                y: 14
                width: 24
                height: 24
                source: entry.modelData.icon
                sourceSize: Qt.size(48, 48)
                fillMode: Image.PreserveAspectFit
            }
            Column {
                id: body
                anchors { left: picture.right; leftMargin: 16; right: tools.left; rightMargin: 8 }
                y: 12
                spacing: 3
                Text {
                    width: parent.width
                    text: entry.modelData.title.length ? entry.modelData.title : entry.modelData.app
                    textFormat: Text.PlainText
                    color: Theme.text
                    font.pixelSize: 14
                    font.weight: Font.DemiBold
                    elide: Text.ElideRight
                }
                Text {
                    visible: text.length > 0
                    width: parent.width
                    text: entry.modelData.text
                    textFormat: Text.PlainText
                    color: Theme.textDim
                    font.pixelSize: 13
                    lineHeight: 1.2
                    wrapMode: Text.Wrap
                    maximumLineCount: 8
                    elide: Text.ElideRight
                }
                Text {
                    width: parent.width
                    text: entry.modelData.app + ", " + entry.modelData.time
                    textFormat: Text.PlainText
                    color: Theme.textFaint
                    font.pixelSize: 12
                    elide: Text.ElideRight
                }
                Flow {
                    width: parent.width + 10
                    x: -10
                    spacing: 2
                    visible: !entry.replying && (entry.modelData.reply.length > 0 || entry.modelData.actions.length > 0 || entry.modelData.code.length > 0)
                    TextButton {
                        visible: entry.modelData.reply.length > 0
                        implicitHeight: 32
                        flat: true
                        text: entry.modelData.replyLabel.length > 0 ? entry.modelData.replyLabel : "Reply"
                        iconName: "reply"
                        onClicked: {
                            entry.replying = true
                            answer.forceActiveFocus()
                        }
                    }
                    TextButton {
                        visible: entry.modelData.code.length > 0
                        implicitHeight: 32
                        flat: true
                        text: "Copy " + entry.modelData.code
                        iconName: "copy"
                        onClicked: app.copyText(entry.modelData.code)
                    }
                    Repeater {
                        model: entry.modelData.actions
                        TextButton {
                            required property var modelData
                            implicitHeight: 32
                            flat: true
                            text: modelData.label
                            onClicked: page.phone.notifications.act(entry.modelData.key, modelData.index)
                        }
                    }
                }
                Row {
                    visible: entry.replying
                    width: parent.width
                    topPadding: 6
                    spacing: 6
                    Field {
                        id: answer
                        width: parent.width - send.width - 6
                        placeholderText: entry.modelData.reply
                        Component.onCompleted: {
                            text = page.answers[entry.modelData.key] ?? ""
                            entry.replying = text.length > 0
                        }
                        onTextChanged: if (entry.replying) page.answers[entry.modelData.key] = text
                        Keys.onShortcutOverride: event => event.accepted = event.key === Qt.Key_Escape
                        Keys.onEscapePressed: {
                            clear()
                            entry.replying = false
                        }
                        onAccepted: send.clicked()
                    }
                    IconButton {
                        id: send
                        implicitWidth: 38
                        implicitHeight: 38
                        iconName: "plane"
                        tip: "Send"
                        enabled: answer.text.trim().length > 0
                        onClicked: {
                            page.phone.notifications.reply(entry.modelData.key, answer.text)
                            answer.clear()
                            entry.replying = false
                        }
                    }
                }
            }
            Row {
                id: tools
                anchors { right: parent.right; rightMargin: -8 }
                y: 8
                IconButton {
                    id: more
                    iconName: "more"
                    tip: "More"
                    onClicked: {
                        menu.app = entry.modelData.app
                        menu.popup(more, more.width - menu.implicitWidth, more.height)
                    }
                }
                IconButton {
                    visible: entry.modelData.clearable
                    iconName: "close"
                    tip: "Dismiss"
                    onClicked: page.phone.notifications.dismiss(entry.modelData.key)
                }
            }
            Rectangle {
                visible: !entry.last
                anchors { left: body.left; right: parent.right; bottom: parent.bottom }
                height: 1
                color: Theme.border
            }
        }
    }

    PopupMenu {
        id: menu
        property string app
        readonly property bool quiet: settings.quietApps.indexOf(app) >= 0
        implicitWidth: 290
        PopupItem {
            text: menu.quiet ? "Show pop-ups from " + menu.app : "No pop-ups from " + menu.app
            onTriggered: settings.setListed("quietApps", menu.app, !menu.quiet)
        }
    }
}
