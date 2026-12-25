import QtQuick
import QtQuick.Controls.Basic

// What has changed in this version and the ones before it, and above them what a newer one brings
Popup {
    id: news
    parent: Overlay.overlay
    anchors.centerIn: parent
    width: Math.min(560, parent ? parent.width - 40 : 560)
    height: Math.min(implicitHeight, parent ? parent.height - 40 : implicitHeight)
    padding: 0
    modal: true
    focus: true
    Component.onCompleted: open()
    Overlay.modal: Rectangle { color: "#99000000"; radius: Theme.radius }
    background: Rectangle {
        radius: Theme.radius
        color: Theme.raised
        border.color: Theme.border
    }

    contentItem: Item {
        implicitHeight: head.height + versions.height + 24
        Item {
            id: head
            width: parent.width
            height: 64
            Text { anchors { left: parent.left; leftMargin: 24; verticalCenter: parent.verticalCenter } text: "What is new"; color: Theme.text; font { pixelSize: 19; weight: Font.DemiBold } }
            IconButton { anchors { right: parent.right; rightMargin: 14; verticalCenter: parent.verticalCenter } iconName: "close"; tip: "Close"; onClicked: news.close() }
        }
        Flickable {
            id: sheet
            anchors { left: parent.left; right: parent.right; top: head.bottom; bottom: parent.bottom; bottomMargin: 18 }
            contentHeight: versions.height
            clip: true
            focus: true
            boundsBehavior: Flickable.StopAtBounds
            ScrollBar.vertical: Bar {}
            Keys.onUpPressed: contentY = Math.max(0, contentY - 60)
            Keys.onDownPressed: contentY = Math.max(0, Math.min(contentHeight - height, contentY + 60))
            Column {
                id: versions
                x: 24
                width: sheet.width - 48
                spacing: 20
                Repeater {
                    model: updater.history()
                    Column {
                        id: one
                        required property var modelData
                        required property int index
                        width: versions.width
                        spacing: 7
                        Item {
                            width: parent.width
                            height: update.visible ? update.height + 6 : number.height + 3
                            Text {
                                id: number
                                anchors.verticalCenter: update.visible ? update.verticalCenter : undefined
                                text: "Version " + one.modelData.version
                                color: one.index === 0 ? Theme.accent : Theme.text
                                font { pixelSize: 15; weight: Font.DemiBold }
                            }
                            Text { anchors { left: number.right; leftMargin: 10; baseline: number.baseline } text: one.modelData.offered ? "available" : one.modelData.date; color: Theme.textFaint; font.pixelSize: 13 }
                            TextButton {
                                id: update
                                visible: one.modelData.offered && updater.state === ""
                                anchors.right: parent.right
                                emphasized: true
                                text: updater.able ? "Update" : "Open the download page"
                                onClicked: {
                                    news.close()
                                    updater.able ? updater.update() : updater.openPage()
                                }
                            }
                        }
                        Repeater {
                            model: one.modelData.notes
                            Item {
                                id: note
                                required property string modelData
                                width: one.width
                                height: words.height
                                Rectangle { x: 2; y: 8; width: 5; height: 5; radius: 2.5; color: Theme.textFaint }
                                Text { id: words; x: 18; width: parent.width - 18; text: note.modelData; textFormat: Text.PlainText; color: Theme.textDim; font.pixelSize: 14; lineHeight: 1.2; wrapMode: Text.WordWrap }
                            }
                        }
                    }
                }
            }
        }
    }
}
