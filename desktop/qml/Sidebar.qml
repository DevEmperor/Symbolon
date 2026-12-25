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
            searching: !closed && sidebar.phone.apart.length === 0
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
                            text: !sidebar.phone.connected ? sidebar.phone.absence : app.paused ? "Mouse paused" : sidebar.phone.battery >= 0 ? sidebar.phone.battery + "%" : "Connected"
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
            PopupLine {}
            PopupItem {
                readonly property bool apart: sidebar.phone.apart === "here"
                visible: apart || sidebar.phone.connected
                text: apart ? "Connect" : "Disconnect"
                iconName: apart ? "link" : "unlink"
                onTriggered: app.setApart(sidebar.phone.id, !apart)
            }
            PopupItem { text: "Pair a phone"; iconName: "plus"; onTriggered: app.openPairing() }
            PopupItem { text: "Paired phones"; iconName: "settings"; onTriggered: app.page = "settings/phones" }
        }
        TapHandler { acceptedButtons: Qt.RightButton; onTapped: phoneMenu.popup(header, 0, header.height + 4) }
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
        readonly property int most: Places.shown.reduce((sum, group) => sum + group.length, 0)
        readonly property real entry: Math.max(28, Math.min(38, (height - (Places.shown.length - 1) * (gap + 2) - most * 2) / most))
        readonly property real gap: height < 560 ? 4 : 10
        anchors { left: parent.left; right: parent.right; top: searchButton.bottom; topMargin: 10; bottom: last.top; bottomMargin: 6 }
        contentHeight: entries.height
        clip: true
        boundsBehavior: Flickable.StopAtBounds
        Column {
            id: entries
            x: 10
            width: parent.width - 20
            spacing: 2
            Repeater {
                model: Places.shown
                Column {
                    id: group
                    required property var modelData
                    required property int index
                    width: parent.width
                    topPadding: index > 0 ? middle.gap : 0
                    spacing: 2
                    Repeater {
                        model: group.modelData
                        NavItem {
                            id: place
                            required property var modelData
                            page: modelData.page
                            text: modelData.text
                            iconName: modelData.icon
                            count: page === "notifications" ? sidebar.phone.notifications.list.length : 0
                            narrow: sidebar.narrow
                            implicitHeight: middle.entry
                            TapHandler { acceptedButtons: Qt.RightButton; onTapped: { placeMenu.place = place.modelData; placeMenu.popup() } }
                        }
                    }
                }
            }
        }
    }
    PopupMenu {
        id: placeMenu
        property var place: ({})
        PopupItem { visible: placeMenu.place.fixed !== true; text: "Hide " + (placeMenu.place.text ?? "") + " in this list"; iconName: "eye-off"; onTriggered: { settings.setListed("hiddenPages", placeMenu.place.page, true); if (Places.active(placeMenu.place.page)) app.page = "overview" } }
        PopupItem { text: "Choose the pages"; iconName: "settings"; onTriggered: app.page = "settings/look" }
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
