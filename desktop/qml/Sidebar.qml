import QtQuick
import QtQuick.Controls.Basic

// The pair and the pages. In a narrow window only the signs are left.
Item {
    id: sidebar
    readonly property var phone: app.current
    property bool narrow: false
    signal search

    AbstractButton {
        id: header
        anchors { left: parent.left; right: parent.right; top: parent.top; margins: 10 }
        implicitHeight: sidebar.narrow ? 44 : 56
        hoverEnabled: true
        Accessible.name: "Choose a phone"
        onClicked: phoneMenu.popup(header, 0, header.height + 4)
        background: null
        contentItem: Item {}
        padding: 0

        Joint {
            id: small
            anchors.fill: parent
            points: sidebar.phone.seam
            closed: sidebar.phone.connected
            searching: !closed
            split: sidebar.narrow ? 0.5 : 0.27
            swing: 5
            corner: 12
            gap: 6
            leftColor: header.hovered ? Theme.pcTile : Theme.pc
            rightColor: !closed ? Theme.tile : header.hovered ? Theme.phoneTile : Theme.phone
            Icon {
                anchors.centerIn: parent
                iconName: "monitor"
                size: 18
                color: Theme.pcMark
            }
            rightContent: [
                Icon {
                    visible: sidebar.narrow
                    anchors.centerIn: parent
                    iconName: "phone"
                    size: 18
                    color: small.closed ? Theme.phoneMark : Theme.textFaint
                },
                Column {
                    visible: !sidebar.narrow
                    anchors { left: parent.left; leftMargin: 6; right: parent.right; rightMargin: 10; verticalCenter: parent.verticalCenter }
                    spacing: 2
                    Text {
                        width: parent.width
                        text: sidebar.phone.name
                        textFormat: Text.PlainText
                        color: Theme.text
                        font.pixelSize: 14
                        font.weight: Font.DemiBold
                        elide: Text.ElideRight
                    }
                    Row {
                        spacing: 6
                        Text {
                            text: !sidebar.phone.connected ? "Searching" : app.paused ? "Mouse paused" : sidebar.phone.battery >= 0 ? sidebar.phone.battery + "%" : "Connected"
                            color: app.paused && sidebar.phone.connected ? Theme.warning : Theme.textDim
                            font.pixelSize: 13
                        }
                        Battery {
                            visible: sidebar.phone.connected && sidebar.phone.battery >= 0 && !app.paused
                            anchors.verticalCenter: parent.verticalCenter
                            level: sidebar.phone.battery
                            charging: sidebar.phone.charging
                        }
                    }
                }
            ]
        }
        Rectangle {
            visible: header.visualFocus
            anchors { fill: parent; margins: -3 }
            radius: 15
            color: "transparent"
            border { width: 2; color: Theme.accent }
        }
        PopupMenu {
            id: phoneMenu
            implicitWidth: 240
            Repeater {
                model: app.phones
                PopupItem {
                    required property var modelData
                    text: modelData.name
                    iconName: "phone"
                    chosen: modelData === app.current
                    onTriggered: app.current = modelData
                }
            }
            PopupItem { text: "Pair a phone"; iconName: "plus"; onTriggered: app.openPairing() }
        }
    }

    AbstractButton {
        id: searchButton
        anchors { left: parent.left; right: parent.right; top: header.bottom; margins: 10; topMargin: 12 }
        implicitHeight: 38
        hoverEnabled: true
        Accessible.name: "Search"
        onClicked: sidebar.search()
        background: Rectangle {
            radius: Theme.radiusSmall
            color: searchButton.pressed ? Theme.surfacePressed : searchButton.hovered ? Theme.surfaceHover : Theme.surface
            border { width: searchButton.visualFocus ? 2 : 0; color: Theme.accent }
        }
        contentItem: Item {
            Icon {
                id: lens
                anchors { left: parent.left; leftMargin: sidebar.narrow ? (parent.width - width) / 2 : 14; verticalCenter: parent.verticalCenter }
                iconName: "search"
                size: 17
            }
            Text {
                visible: !sidebar.narrow
                anchors { left: lens.right; leftMargin: 11; verticalCenter: parent.verticalCenter }
                text: "Search"
                color: Theme.textFaint
                font.pixelSize: 14
            }
            Text {
                visible: !sidebar.narrow
                anchors { right: parent.right; rightMargin: 13; verticalCenter: parent.verticalCenter }
                text: "Ctrl K"
                color: Theme.textFaint
                font.pixelSize: 12
            }
        }
        Tip { text: "Search (Ctrl K)"; beside: true; wanted: searchButton.hovered && sidebar.narrow }
    }

    Flickable {
        id: middle
        // in a low window the entries move together a little, so that all of them can be seen
        readonly property real entry: Math.max(28, Math.min(38, (height - 3 * gap - 16 * 2) / 13))
        readonly property real gap: height < 520 ? 4 : 10
        anchors { left: parent.left; right: parent.right; top: searchButton.bottom; topMargin: 10; bottom: last.top; bottomMargin: 6 }
        contentHeight: entries.height
        clip: true
        boundsBehavior: Flickable.StopAtBounds
        Column {
            id: entries
            x: 10
            width: parent.width - 20
            spacing: 2
            NavItem { page: "overview"; text: "Home"; iconName: "home"; narrow: sidebar.narrow; implicitHeight: middle.entry }
            NavItem { page: "notifications"; text: "Notifications"; iconName: "bell"; count: sidebar.phone.notifications.list.length; narrow: sidebar.narrow; implicitHeight: middle.entry }
            NavItem { page: "messages"; text: "Messages"; iconName: "message"; narrow: sidebar.narrow; implicitHeight: middle.entry }
            NavItem { page: "calls"; text: "Calls"; iconName: "call"; narrow: sidebar.narrow; implicitHeight: middle.entry }
            Item { width: 1; height: middle.gap }
            NavItem { page: "photos"; text: "Photos"; iconName: "photos"; narrow: sidebar.narrow; implicitHeight: middle.entry }
            NavItem { page: "files"; text: "Files"; iconName: "folder"; narrow: sidebar.narrow; implicitHeight: middle.entry }
            NavItem { page: "clipboard"; text: "Clipboard"; iconName: "clipboard"; narrow: sidebar.narrow; implicitHeight: middle.entry }
            NavItem { page: "notes"; text: "Notes"; iconName: "note"; narrow: sidebar.narrow; implicitHeight: middle.entry }
            NavItem { page: "share"; text: "Share"; iconName: "qr"; narrow: sidebar.narrow; implicitHeight: middle.entry }
            Item { width: 1; height: middle.gap }
            NavItem { page: "control"; text: "Screen"; iconName: "phone"; narrow: sidebar.narrow; implicitHeight: middle.entry }
            NavItem { page: "apps"; text: "Apps"; iconName: "grid"; narrow: sidebar.narrow; implicitHeight: middle.entry }
            NavItem { page: "camera"; text: "Camera"; iconName: "webcam"; narrow: sidebar.narrow; implicitHeight: middle.entry }
            Item { width: 1; height: middle.gap }
            NavItem { page: "commands"; text: "Deck"; iconName: "deck"; narrow: sidebar.narrow; implicitHeight: middle.entry }
        }
    }
    NavItem {
        id: last
        anchors { left: parent.left; right: parent.right; bottom: parent.bottom; margins: 10 }
        width: undefined
        page: "settings"
        text: "Settings"
        iconName: "settings"
        narrow: sidebar.narrow
    }
}
