import QtQuick
import QtQuick.Window

Window {
    id: window
    width: 400
    height: 540
    minimumWidth: 340
    minimumHeight: 460
    title: "Symbolon"
    color: "transparent"
    flags: Qt.Window | Qt.FramelessWindowHint
    onClosing: app.windowClosed()

    readonly property bool asking: app.pairingCode.length > 0
    readonly property bool pairing: app.pairingOpen || asking

    Rectangle {
        anchors.fill: parent
        radius: Theme.radius
        color: Theme.bg
        border.color: Theme.border

        // the whole empty area moves the window
        DragHandler {
            target: null
            onActiveChanged: if (active) window.startSystemMove()
        }

        Row {
            anchors { left: parent.left; leftMargin: 22; verticalCenter: closeButton.verticalCenter }
            spacing: 9
            Icon {
                anchors.verticalCenter: parent.verticalCenter
                iconName: "pointer"
                size: 19
                color: Theme.accent
            }
            Text {
                text: "Symbolon"
                color: Theme.text
                font.pixelSize: 15
                font.weight: Font.DemiBold
            }
        }
        IconButton {
            id: closeButton
            anchors { top: parent.top; right: parent.right; margins: 12 }
            iconName: "close"
            tip: qsTr("Close window")
            onClicked: window.close()
        }
        Shortcut {
            sequences: ["Escape", StandardKey.Close]
            onActivated: window.close()
        }

        // --- a phone wants to pair: compare the code -----------------------------------------------------
        Column {
            visible: window.asking
            anchors { left: parent.left; right: parent.right; margins: 28; verticalCenter: parent.verticalCenter }
            spacing: 18

            Text {
                width: parent.width
                text: qsTr("Does %1 show the same code?").arg(app.pairingName)
                color: Theme.text
                font.pixelSize: 19
                font.weight: Font.DemiBold
                wrapMode: Text.WordWrap
                horizontalAlignment: Text.AlignHCenter
            }
            Text {
                width: parent.width
                text: app.pairingCode.slice(0, 3) + " " + app.pairingCode.slice(3)
                color: Theme.accent
                font.pixelSize: 52
                font.weight: Font.Light
                font.features: { "tnum": 1 }
                horizontalAlignment: Text.AlignHCenter
            }
            Text {
                width: parent.width
                text: app.pairingAccepted ? qsTr("Now confirm on the phone as well.")
                                          : qsTr("If so, this phone may use the mouse and keyboard of this PC from now on.")
                color: Theme.textDim
                font.pixelSize: 14
                lineHeight: 1.25
                wrapMode: Text.WordWrap
                horizontalAlignment: Text.AlignHCenter
            }
            Row {
                visible: !app.pairingAccepted
                anchors.horizontalCenter: parent.horizontalCenter
                spacing: 10
                topPadding: 6
                TextButton {
                    text: qsTr("No, refuse")
                    onClicked: app.answerPairing(false)
                }
                TextButton {
                    text: qsTr("Yes, allow")
                    emphasized: true
                    onClicked: app.answerPairing(true)
                }
            }
        }

        // --- waiting for a new phone ---------------------------------------------------------------------
        Column {
            visible: app.pairingOpen && !window.asking
            anchors { left: parent.left; right: parent.right; margins: 28; verticalCenter: parent.verticalCenter }
            spacing: 16

            Icon {
                anchors.horizontalCenter: parent.horizontalCenter
                iconName: "phone"
                size: 54
                color: Theme.accent
            }
            Text {
                width: parent.width
                text: qsTr("Open Symbolon on the phone and tap “%1”").arg(app.pcName)
                color: Theme.text
                font.pixelSize: 19
                font.weight: Font.DemiBold
                wrapMode: Text.WordWrap
                horizontalAlignment: Text.AlignHCenter
            }
            Text {
                width: parent.width
                text: qsTr("Phone and PC have to be in the same Wi-Fi. If the PC does not show up there, enter its address: %1").arg(app.address)
                color: Theme.textDim
                font.pixelSize: 14
                lineHeight: 1.25
                wrapMode: Text.WordWrap
                horizontalAlignment: Text.AlignHCenter
            }
            TextButton {
                visible: app.devices.length > 0
                anchors.horizontalCenter: parent.horizontalCenter
                text: qsTr("Cancel")
                onClicked: app.closePairing()
            }
        }

        // --- everyday view -------------------------------------------------------------------------------
        Item {
            visible: !window.pairing
            anchors { fill: parent; topMargin: 66; leftMargin: 22; rightMargin: 22; bottomMargin: 16 }

            Text {
                id: status
                width: parent.width
                text: app.paused ? qsTr("Input is paused")
                                 : app.connected ? qsTr("%1 is connected").arg(app.phoneName) : qsTr("Ready for the phone")
                color: Theme.text
                font.pixelSize: 21
                font.weight: Font.DemiBold
                wrapMode: Text.WordWrap
            }
            Text {
                id: hint
                anchors { top: status.bottom; topMargin: 6 }
                width: parent.width
                text: app.paused ? qsTr("The phone cannot move or type anything at the moment.")
                                 : app.connected ? qsTr("Its touchpad, motion and keyboard control this PC.")
                                                 : qsTr("Open the app and it connects by itself. The address of this PC is %1.").arg(app.address)
                color: Theme.textDim
                font.pixelSize: 14
                lineHeight: 1.25
                wrapMode: Text.WordWrap
            }

            ListView {
                id: list
                anchors { top: hint.bottom; topMargin: 22; left: parent.left; right: parent.right; bottom: bottom.top; bottomMargin: 8 }
                clip: true
                spacing: 8
                model: app.devices
                delegate: Rectangle {
                    id: entry
                    required property var modelData
                    property bool sure: false
                    width: ListView.view.width
                    height: 58
                    radius: 13
                    color: Theme.surface

                    Icon {
                        id: phoneIcon
                        anchors { left: parent.left; leftMargin: 14; verticalCenter: parent.verticalCenter }
                        iconName: "phone"
                        size: 24
                        color: entry.modelData.connected ? Theme.accent : Theme.textDim
                    }
                    Column {
                        anchors { left: phoneIcon.right; leftMargin: 12; right: actions.left; rightMargin: 8; verticalCenter: parent.verticalCenter }
                        spacing: 2
                        Text {
                            width: parent.width
                            text: entry.modelData.name
                            color: Theme.text
                            font.pixelSize: 14
                            elide: Text.ElideRight
                        }
                        Text {
                            width: parent.width
                            text: entry.sure ? qsTr("Remove this phone?")
                                             : entry.modelData.connected ? qsTr("Connected")
                                             : entry.modelData.seen ? qsTr("Last used on %1").arg(entry.modelData.seen) : qsTr("Never used yet")
                            color: Theme.textFaint
                            font.pixelSize: 12
                            elide: Text.ElideRight
                        }
                    }
                    Row {
                        id: actions
                        anchors { right: parent.right; rightMargin: 10; verticalCenter: parent.verticalCenter }
                        spacing: 6
                        TextButton {
                            visible: entry.sure
                            implicitHeight: 32
                            text: qsTr("Keep")
                            onClicked: entry.sure = false
                        }
                        TextButton {
                            visible: entry.sure
                            implicitHeight: 32
                            emphasized: true
                            text: qsTr("Remove")
                            onClicked: app.forget(entry.modelData.id)
                        }
                        IconButton {
                            visible: !entry.sure
                            iconName: "trash"
                            tip: qsTr("Remove phone")
                            onClicked: entry.sure = true
                        }
                    }
                }
                footer: Item {
                    width: ListView.view.width
                    height: 54
                    TextButton {
                        anchors { left: parent.left; bottom: parent.bottom }
                        text: app.devices.length ? qsTr("Pair another phone") : qsTr("Pair a phone")
                        onClicked: app.openPairing()
                    }
                }
            }

            Column {
                id: bottom
                anchors { left: parent.left; right: parent.right; bottom: parent.bottom }
                Rectangle { width: parent.width; height: 1; color: Theme.border }
                Toggle {
                    width: parent.width
                    text: qsTr("Start when I log in")
                    checked: app.autostart
                    onClicked: app.autostart = checked
                }
                Toggle {
                    width: parent.width
                    text: qsTr("Pause input from the phone")
                    checked: app.paused
                    onClicked: app.paused = checked
                }
            }
        }

        Rectangle {
            visible: app.error.length > 0
            anchors { left: parent.left; right: parent.right; bottom: parent.bottom; margins: 14 }
            height: errorText.implicitHeight + 24
            radius: 12
            color: Theme.accentStrong
            Text {
                id: errorText
                anchors { left: parent.left; right: parent.right; verticalCenter: parent.verticalCenter; margins: 14 }
                text: app.error
                color: "#ffffff"
                font.pixelSize: 13
                wrapMode: Text.WordWrap
            }
        }
    }
}
