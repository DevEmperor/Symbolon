import QtQuick
import QtQuick.Controls.Basic

// The phone and the pages
Item {
    id: sidebar
    readonly property var phone: app.current

    AbstractButton {
        id: header
        anchors { left: parent.left; right: parent.right; top: parent.top; margins: 10 }
        implicitHeight: 58
        hoverEnabled: true
        enabled: app.phones.length > 1
        Accessible.name: "Choose a phone"
        onClicked: phoneMenu.popup(header, 0, header.height + 4)
        background: Rectangle {
            radius: Theme.radiusSmall
            color: header.pressed ? Theme.surfacePressed : (header.hovered || header.visualFocus) ? Theme.surface : "transparent"
        }
        contentItem: Item {
            Column {
                anchors { left: parent.left; leftMargin: 10; right: arrow.left; rightMargin: 4; verticalCenter: parent.verticalCenter }
                spacing: 5
                Text {
                    width: parent.width
                    text: sidebar.phone.name
                    textFormat: Text.PlainText
                    color: Theme.text
                    font.pixelSize: 16
                    font.weight: Font.DemiBold
                    elide: Text.ElideRight
                }
                Row {
                    spacing: 7
                    Rectangle {
                        anchors.verticalCenter: parent.verticalCenter
                        width: 7
                        height: 7
                        radius: 3.5
                        color: !sidebar.phone.connected ? Theme.textFaint : app.paused ? Theme.warning : Theme.good
                    }
                    Text {
                        text: !sidebar.phone.connected ? "Not connected" : app.paused ? "Mouse paused" : sidebar.phone.battery >= 0 ? sidebar.phone.battery + " %" : "Connected"
                        color: Theme.textDim
                        font.pixelSize: 12
                    }
                    Battery {
                        visible: sidebar.phone.connected && sidebar.phone.battery >= 0 && !app.paused
                        anchors.verticalCenter: parent.verticalCenter
                        level: sidebar.phone.battery
                        charging: sidebar.phone.charging
                    }
                    Text {
                        visible: sidebar.phone.connected && sidebar.phone.network.length > 0 && !app.paused
                        text: sidebar.phone.network
                        color: Theme.textFaint
                        font.pixelSize: 12
                        elide: Text.ElideRight
                        width: Math.min(implicitWidth, 66)
                    }
                }
            }
            Icon {
                id: arrow
                visible: app.phones.length > 1
                anchors { right: parent.right; rightMargin: 6; verticalCenter: parent.verticalCenter }
                iconName: "down"
                size: 15
            }
        }
        PopupMenu {
            id: phoneMenu
            Repeater {
                model: app.phones
                PopupItem {
                    required property var modelData
                    text: modelData.name
                    chosen: modelData === app.current
                    onTriggered: app.current = modelData
                }
            }
        }
    }

    Column {
        anchors { left: parent.left; right: parent.right; top: header.bottom; margins: 10; topMargin: 12 }
        spacing: 2
        NavItem { page: "overview"; text: "Overview"; iconName: "phone" }
        NavItem { page: "notifications"; text: "Notifications"; iconName: "bell"; count: sidebar.phone.notifications.list.length }
        NavItem { page: "messages"; text: "Messages"; iconName: "message" }
        NavItem { page: "files"; text: "Files"; iconName: "folder" }
        NavItem { page: "control"; text: "Control phone"; iconName: "pointer" }
        NavItem { page: "commands"; text: "Commands"; iconName: "command" }
    }
    NavItem {
        anchors { left: parent.left; right: parent.right; bottom: parent.bottom; margins: 10 }
        width: undefined
        page: "settings"
        text: "Settings"
        iconName: "settings"
    }
}
