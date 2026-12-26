import QtQuick
import QtQuick.Controls.Basic
import Symbolon

// After the first phone has been paired: the halves come together, and what most people want to decide once
Item {
    id: page
    property bool joined: false
    Timer { running: true; interval: 500; onTriggered: page.joined = true }

    Flickable {
        anchors { fill: parent; topMargin: 48; bottomMargin: 74 }
        contentHeight: all.height + 4
        boundsBehavior: Flickable.StopAtBounds
        clip: true
        ScrollBar.vertical: Bar {}

        Column {
            id: all
            width: Math.min(parent.width - 48, 720)
            x: (parent.width - width) / 2
            y: Math.max(0, (parent.parent.height - height) / 2 - 12)
            spacing: 16

            Joint {
                width: parent.width
                height: 120
                closed: page.joined
                corner: 24
                gap: 20
                rightColor: Theme.phone
                points: app.current ? app.current.seam : undefined
                leftContent: Half { side: "monitor"; mark: Theme.pcMark; name: app.pcName; more: "This PC" }
                rightContent: Half { side: "phone"; mark: Theme.phoneMark; name: app.current ? app.current.name : ""; more: "Connected" }
            }
            Text {
                width: parent.width
                topPadding: 4
                text: "They belong together now. How should it look?"
                color: Theme.text
                font { pixelSize: page.width < 640 ? 20 : 24; weight: Font.DemiBold; letterSpacing: -0.2 }
                wrapMode: Text.WordWrap
                Accessible.role: Accessible.Heading
            }
            ThemeGrid { width: parent.width }
            Choice {
                options: [{ id: "system", text: "As the desktop", icon: "monitor" }, { id: "light", text: "Light", icon: "sun" }, { id: "dark", text: "Dark", icon: "moon" }]
                chosen: settings.appearance
                onPicked: id => settings.appearance = id
            }
            Rectangle {
                width: parent.width
                height: rows.height + 16
                radius: Theme.radiusCard
                color: Theme.card
                Column {
                    id: rows
                    x: 18
                    y: 8
                    width: parent.width - 36
                    Toggle { width: parent.width; text: "Start when I log in"; checked: app.autostart; onClicked: app.autostart = checked }
                    Toggle { width: parent.width; text: "Share the clipboard"; detail: "What is copied here can be pasted on the phone"; checked: settings.clipboardToPhone; onClicked: settings.clipboardToPhone = checked }
                    Toggle { width: parent.width; text: "Show notifications of the phone"; checked: settings.showNotifications; onClicked: settings.showNotifications = checked }
                    Toggle { width: parent.width; visible: far.possible; text: "Connect over the internet"; detail: "Also when the phone is not in the same Wi-Fi, for example with mobile data"; checked: settings.far; onClicked: far.set(checked) }
                }
            }
        }
    }
    // always in sight, however small the window is
    Item {
        anchors { bottom: parent.bottom; bottomMargin: 18; horizontalCenter: parent.horizontalCenter }
        width: all.width
        height: 42
        TextButton { anchors.right: parent.right; height: parent.height; implicitWidth: 130; emphasized: true; text: "Start"; onClicked: app.page = "overview" }
        Note { anchors { left: parent.left; right: parent.right; rightMargin: 150; verticalCenter: parent.verticalCenter }
            text: "Allow on the phone what you want to use. Everything can be changed later in the settings." }
    }

    component Half: Item {
        property string side
        property color mark
        property string name
        property string more
        anchors.fill: parent
        Column {
            anchors { left: parent.left; right: parent.right; margins: 18; verticalCenter: parent.verticalCenter }
            spacing: 5
            Icon { anchors.horizontalCenter: parent.horizontalCenter; iconName: side; size: 36; color: mark }
            Text { width: parent.width; topPadding: 4; text: name; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 16; font.weight: Font.DemiBold; horizontalAlignment: Text.AlignHCenter; elide: Text.ElideRight }
            Text { width: parent.width; text: more; color: Theme.textDim; font.pixelSize: 13; horizontalAlignment: Text.AlignHCenter }
        }
    }
}
