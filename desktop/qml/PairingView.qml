import QtQuick
import Symbolon

// Getting to know a phone. This PC is one half of the token; the other one is missing until a phone answers, then both
// compare the code, and the halves join.
Item {
    id: view
    readonly property bool asking: app.pairingCode.length > 0
    readonly property bool upright: width < 760
    // a moment to look at the code before the button works
    property bool looked: false
    onAskingChanged: {
        looked = false
        if (asking)
            wait.restart()
    }
    Timer { id: wait; interval: 1000; onTriggered: view.looked = true }
    Component.onCompleted: checkup.look()

    Column {
        anchors.centerIn: parent
        width: Math.min(parent.width - 64, 780)
        spacing: 26

        Column {
            width: parent.width
            spacing: 8
            Text {
                width: parent.width
                text: view.asking ? "Does " + app.pairingName + " show the same code?" : app.pairingOpen ? "Which phone belongs to this PC?" : "No new phone can connect at the moment"
                textFormat: Text.PlainText
                color: Theme.text
                font.pixelSize: view.upright ? 23 : 28
                font.weight: Font.DemiBold
                font.letterSpacing: -0.3
                wrapMode: Text.WordWrap
                horizontalAlignment: Text.AlignHCenter
                Accessible.role: Accessible.Heading
                Accessible.name: text
            }
            Note {
                anchors.horizontalCenter: parent.horizontalCenter
                width: Math.min(parent.width, 560)
                horizontalAlignment: Text.AlignHCenter
                font.pixelSize: 14
                text: view.asking ? (app.pairingAccepted ? "Now confirm on the phone as well" : "If so, this phone may control this PC and exchange files with it from now on")
                    : app.pairingOpen ? "Open Symbolon on the phone and scan the code. Both have to be in the same Wi-Fi."
                                      : "After ten minutes, or after several attempts in a row, this PC stops waiting for a phone"
            }
        }

        Joint {
            id: token
            width: parent.width
            height: view.upright ? 250 : 288
            split: view.asking ? 0.5 : view.upright ? 0.34 : 0.46
            Behavior on split { enabled: !Theme.calm; NumberAnimation { duration: 420; easing.type: Easing.OutCubic } }
            closed: view.asking && app.pairingAccepted
            missing: !view.asking
            searching: app.pairingOpen && !view.asking
            corner: 26
            gap: 18
            rightColor: view.asking ? Theme.phone : Theme.tile

            Column {
                anchors { left: parent.left; right: parent.right; margins: 20; verticalCenter: parent.verticalCenter }
                spacing: 12
                Icon { anchors.horizontalCenter: parent.horizontalCenter; iconName: "monitor"; size: view.upright ? 40 : 56; color: Theme.pcMark }
                Text {
                    width: parent.width
                    text: app.pcName
                    textFormat: Text.PlainText
                    color: Theme.text
                    font.pixelSize: view.upright ? 16 : 20
                    font.weight: Font.DemiBold
                    horizontalAlignment: Text.AlignHCenter
                    elide: Text.ElideRight
                }
                Text {
                    visible: app.pairingOpen && !view.asking && !view.upright
                    width: parent.width
                    text: "Without a camera, enter this address on the phone\n" + app.address
                    color: Theme.textDim
                    font.pixelSize: 13
                    lineHeight: 1.25
                    wrapMode: Text.WordWrap
                    horizontalAlignment: Text.AlignHCenter
                }
            }
            rightContent: [
                // the code to scan stands where the phone belongs
                Rectangle {
                    visible: !view.asking && app.pairingOpen
                    anchors { centerIn: parent }
                    width: code.width + 26
                    height: width
                    radius: 18
                    color: "#ffffff"
                    QrCode {
                        id: code
                        anchors.centerIn: parent
                        width: Math.min(token.height - 66, token.width - token.middle - 90)
                        height: width
                        text: app.pairingText
                        color: "#141216"
                    }
                },
                Column {
                    visible: !view.asking && !app.pairingOpen
                    anchors.centerIn: parent
                    width: parent.width - 30
                    spacing: 14
                    Icon { anchors.horizontalCenter: parent.horizontalCenter; iconName: "clock"; size: 34; color: Theme.textFaint }
                    TextButton { anchors.horizontalCenter: parent.horizontalCenter; text: "Pair a phone"; emphasized: true; onClicked: app.openPairing() }
                },
                Column {
                    visible: view.asking
                    anchors { left: parent.left; right: parent.right; margins: 20; verticalCenter: parent.verticalCenter }
                    spacing: 12
                    Icon { anchors.horizontalCenter: parent.horizontalCenter; iconName: "phone"; size: view.upright ? 40 : 56; color: Theme.phoneMark }
                    Text {
                        width: parent.width
                        text: app.pairingName
                        textFormat: Text.PlainText
                        color: Theme.text
                        font.pixelSize: view.upright ? 16 : 20
                        font.weight: Font.DemiBold
                        horizontalAlignment: Text.AlignHCenter
                        elide: Text.ElideRight
                    }
                }
            ]
            // the code lies across both halves
            Rectangle {
                parent: token
                visible: view.asking
                anchors { horizontalCenter: parent.horizontalCenter; bottom: parent.bottom; bottomMargin: 22 }
                width: digits.width + 48
                height: 76
                radius: 18
                color: Theme.raised
                Text {
                    id: digits
                    anchors.centerIn: parent
                    text: app.pairingCode.slice(0, 3) + " " + app.pairingCode.slice(3)
                    color: Theme.text
                    font.pixelSize: 46
                    font.weight: Font.DemiBold
                    font.features: { "tnum": 1 }
                }
            }
        }

        // what could keep the phone away is said here, where it is looked for
        Rectangle {
            id: hurdle
            readonly property var found: view.asking ? undefined : checkup.list.find(entry => entry.state !== "good" && ["network", "port", "firewall", "vpn", "mouse"].includes(entry.id))
            visible: found !== undefined
            anchors.horizontalCenter: parent.horizontalCenter
            width: Math.min(parent.width, 640)
            height: Math.max(56, said.height + 24)
            radius: 18
            color: Theme.card
            Icon { id: sign; anchors { left: parent.left; leftMargin: 18; verticalCenter: parent.verticalCenter } iconName: "warning"; size: 20; color: Theme.warning }
            Column {
                id: said
                anchors { left: sign.right; leftMargin: 14; right: fix.visible ? fix.left : parent.right; rightMargin: 14; verticalCenter: parent.verticalCenter }
                spacing: 2
                Text { width: parent.width; text: hurdle.found?.title ?? ""; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 14; font.weight: Font.Medium; wrapMode: Text.WordWrap }
                Note { width: parent.width; text: hurdle.found?.text ?? ""; textFormat: Text.PlainText; color: Theme.text; opacity: 0.8 }
            }
            TextButton {
                id: fix
                readonly property bool mouse: hurdle.found?.action === "mouse"
                visible: mouse || hurdle.found?.action === "firewall"
                anchors { right: parent.right; rightMargin: 12; verticalCenter: parent.verticalCenter }
                text: mouse ? "Allow" : "Let it through"
                onClicked: mouse ? checkup.allowMouse() : checkup.openFirewall()
            }
        }

        Row {
            anchors.horizontalCenter: parent.horizontalCenter
            spacing: 10
            TextButton { visible: view.asking && !app.pairingAccepted; implicitHeight: 42; text: "No, refuse"; onClicked: app.answerPairing(false) }
            TextButton { visible: view.asking && !app.pairingAccepted; implicitHeight: 42; text: "Yes, allow"; emphasized: true; enabled: view.looked; onClicked: app.answerPairing(true) }
            TextButton { visible: !view.asking && app.phones.length > 0; flat: true; text: "Cancel"; onClicked: app.closePairing() }
        }
    }
    Note {
        visible: view.upright && app.pairingOpen && !view.asking
        anchors { left: parent.left; right: parent.right; bottom: parent.bottom; margins: 22 }
        text: "Without a camera, enter this address on the phone: " + app.address
        horizontalAlignment: Text.AlignHCenter
    }
}
