import QtQuick

// Getting to know a phone: waiting for it, then comparing the code
Item {
    id: view
    readonly property bool asking: app.pairingCode.length > 0

    Column {
        visible: view.asking
        anchors.centerIn: parent
        width: Math.min(parent.width - 56, 440)
        spacing: 18

        Text {
            width: parent.width
            text: "Does " + app.pairingName + " show the same code?"
            textFormat: Text.PlainText
            color: Theme.text
            font.pixelSize: 20
            font.weight: Font.DemiBold
            wrapMode: Text.WordWrap
            horizontalAlignment: Text.AlignHCenter
        }
        Text {
            width: parent.width
            text: app.pairingCode.slice(0, 3) + " " + app.pairingCode.slice(3)
            color: Theme.accent
            font.pixelSize: 54
            font.weight: Font.Light
            font.features: { "tnum": 1 }
            horizontalAlignment: Text.AlignHCenter
        }
        Note {
            width: parent.width
            text: app.pairingAccepted ? "Now confirm on the phone as well"
                                      : "If so, this phone may control this PC and exchange files with it from now on"
            font.pixelSize: 14
            horizontalAlignment: Text.AlignHCenter
        }
        Row {
            visible: !app.pairingAccepted
            anchors.horizontalCenter: parent.horizontalCenter
            spacing: 10
            topPadding: 6
            TextButton {
                text: "No, refuse"
                onClicked: app.answerPairing(false)
            }
            TextButton {
                text: "Yes, allow"
                emphasized: true
                onClicked: app.answerPairing(true)
            }
        }
    }

    Column {
        visible: !view.asking
        anchors.centerIn: parent
        width: Math.min(parent.width - 56, 440)
        spacing: 16

        Icon {
            anchors.horizontalCenter: parent.horizontalCenter
            iconName: "phone"
            size: 54
            color: Theme.accent
        }
        Text {
            width: parent.width
            text: app.pairingOpen ? "Open Symbolon on the phone and tap “" + app.pcName + "”" : "No new phone can connect at the moment"
            textFormat: Text.PlainText
            color: Theme.text
            font.pixelSize: 20
            font.weight: Font.DemiBold
            wrapMode: Text.WordWrap
            horizontalAlignment: Text.AlignHCenter
        }
        Note {
            width: parent.width
            text: app.pairingOpen ? "Phone and PC have to be in the same Wi-Fi. If the PC does not show up there, enter its address: " + app.address
                                  : "After ten minutes, or after several attempts in a row, this PC stops waiting for a phone"
            font.pixelSize: 14
            horizontalAlignment: Text.AlignHCenter
        }
        TextButton {
            visible: !app.pairingOpen
            anchors.horizontalCenter: parent.horizontalCenter
            text: "Connect a phone"
            emphasized: true
            onClicked: app.openPairing()
        }
        TextButton {
            visible: app.phones.length > 0
            anchors.horizontalCenter: parent.horizontalCenter
            text: "Cancel"
            onClicked: app.closePairing()
        }
    }
}
