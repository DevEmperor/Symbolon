import QtQuick
import QtQuick.Window

Window {
    id: window
    width: 1080
    height: 720
    minimumWidth: 560
    minimumHeight: 440
    title: "Symbolon"
    color: "transparent"
    flags: Qt.Window | Qt.FramelessWindowHint
    onClosing: {
        app.windowClosed()
        leavePhoto()
    }
    function leavePhoto() {
        if (app.current)
            app.current.photos.shown = ""
    }
    Connections { target: app; function onPageChanged() { window.leavePhoto() } }

    // the page needs the Escape key itself
    readonly property bool busy: page.item && (page.item.writes === true || (page.item.chosen !== undefined && page.item.chosen.length > 0))
    // some pages hold another one
    readonly property Item shownPage: page.item && page.item.inner ? page.item.inner : page.item
    readonly property bool pairing: app.pairingOpen || app.pairingCode.length > 0 || !app.current
    readonly property bool welcoming: !pairing && app.page === "welcome"

    Rectangle {
        id: frame
        anchors.fill: parent
        radius: window.visibility === Window.Maximized ? 0 : Theme.radius
        color: Theme.bg
        border.color: Theme.border

        // the empty area moves the window, a double click makes it as large as the screen
        DragHandler {
            target: null
            grabPermissions: PointerHandler.TakeOverForbidden
            onActiveChanged: if (active) window.startSystemMove()
        }
        TapHandler {
            onDoubleTapped: point => {
                if (point.position.y < 56)
                    window.visibility === Window.Maximized ? window.showNormal() : window.showMaximized()
            }
        }

        Rectangle {
            id: side
            visible: !window.pairing && !window.welcoming
            readonly property bool narrow: window.width < 820
            width: narrow ? 72 : 216
            anchors { left: parent.left; top: parent.top; bottom: parent.bottom; margins: 1 }
            color: Theme.side
            topLeftRadius: frame.radius
            bottomLeftRadius: frame.radius
            Loader {
                id: sidebar
                anchors.fill: parent
                active: side.visible
                source: "Sidebar.qml"
                Binding { target: sidebar.item; property: "narrow"; value: side.narrow; when: sidebar.item !== null }
                Connections {
                    target: sidebar.item
                    function onSearch() { finder.active = true }
                }
            }
        }

        // only the page that is being looked at exists
        Loader {
            id: page
            anchors { left: window.welcoming ? parent.left : side.right; right: parent.right; top: parent.top; bottom: parent.bottom }
            active: !window.pairing
            readonly property var pages: ({
                overview: "HomePage.qml", notifications: "NotificationsPage.qml", messages: "MessagesPage.qml", calls: "CallsPage.qml", photos: "PhotosPage.qml", files: "FilesPage.qml",
                clipboard: "ClipboardPage.qml", control: "ScreenPage.qml", apps: "AppsPage.qml", camera: "CameraPage.qml", commands: "CommandsPage.qml", notes: "NotesPage.qml", share: "SharePage.qml", settings: "SettingsPage.qml",
                welcome: "WelcomePage.qml"
            })
            // "settings/look" is a part of "settings"
            source: window.pairing ? "" : pages[app.page.split("/")[0]] ?? "HomePage.qml"
            onLoaded: if (!Theme.calm) arrive.restart()
            transform: Translate { id: shift }
            ParallelAnimation {
                id: arrive
                NumberAnimation { target: page; property: "opacity"; from: 0; to: 1; duration: 140; easing.type: Easing.OutCubic }
                NumberAnimation { target: shift; property: "y"; from: 8; to: 0; duration: 220; easing.type: Easing.OutCubic }
            }
        }
        Loader {
            anchors.fill: parent
            active: window.pairing
            source: "PairingView.qml"
        }

        Row {
            anchors { top: parent.top; right: parent.right; margins: 12 }
            spacing: 4
            IconButton {
                iconName: "minimize"
                tip: "Minimize"
                onClicked: window.showMinimized()
            }
            IconButton {
                iconName: window.visibility === Window.Maximized ? "restore" : "maximize"
                iconSize: 16
                tip: window.visibility === Window.Maximized ? "Restore" : "Maximize"
                onClicked: window.visibility === Window.Maximized ? window.showNormal() : window.showMaximized()
            }
            IconButton {
                iconName: "close"
                tip: "Close window"
                onClicked: window.close()
            }
        }
        Shortcut {
            sequences: ["Escape", StandardKey.Close]
            enabled: !finder.active && !viewer.active && !window.busy
            onActivated: window.close()
        }
        Shortcut {
            sequences: ["Ctrl+K", "Ctrl+F"]
            enabled: !window.pairing
            onActivated: finder.active = !finder.active
        }
        Shortcut { sequences: ["Ctrl+,"]; enabled: !window.pairing; onActivated: app.page = "settings" }
        // Ctrl and a number go to a page
        Repeater {
            model: ["overview", "notifications", "messages", "calls", "photos", "files", "clipboard", "control", "apps"]
            Item {
                required property string modelData
                required property int index
                Shortcut { sequence: "Ctrl+" + (index + 1); enabled: !window.pairing; onActivated: app.page = modelData }
            }
        }
        // one photo, over everything else
        Loader {
            id: viewer
            anchors.fill: parent
            z: 15
            active: !window.pairing && app.current.photos.shown.length > 0
            source: "PhotoViewer.qml"
        }
        Loader {
            id: finder
            anchors.fill: parent
            z: 20
            active: false
            source: "Finder.qml"
            onLoaded: item.closed.connect(() => finder.active = false)
        }

        // --- files are dropped anywhere ------------------------------------------------------------------
        DropArea {
            id: drop
            anchors.fill: parent
            enabled: !window.pairing && (app.current !== null || app.page === "share")
            readonly property bool there: app.current !== null && app.current.connected
            keys: ["text/uri-list"]
            // into the folder that is open, or simply to the phone
            readonly property bool intoFolder: app.page === "files" && app.current && app.current.files.path.length > 0
            readonly property bool intoMessage: app.page === "messages" && app.current !== null && app.current.messages.thread !== 0
            onDropped: event => {
                event.acceptProposedAction()
                if (app.page === "share")
                    return web.add(event.urls)
                if (there && app.page === "apps")
                    return app.current.apps.install(event.urls)
                if (intoMessage)
                    return app.current.messages.attach(event.urls)
                if (there && intoFolder)
                    return app.current.files.upload(event.urls)
                app.current.transfers.sendFiles(event.urls)
                app.page = "overview"
            }
        }
        Rectangle {
            anchors { fill: parent; margins: 10 }
            visible: opacity > 0
            opacity: drop.containsDrag ? 1 : 0
            radius: Theme.radius - 4
            color: Theme.dark ? "#e6150f13" : "#eefaf8f8"
            border { color: Theme.accent; width: 1.5 }
            Behavior on opacity { NumberAnimation { duration: Theme.animFast } }
            Text {
                anchors.centerIn: parent
                text: app.page === "share" ? "Share with any device" : !app.current ? "" : app.page === "apps" ? "Install on " + app.current.name : drop.intoMessage ? "Add to the message" : drop.intoFolder ? "Copy to " + app.current.files.path.split("/").pop() : "Send to " + app.current.name
                textFormat: Text.PlainText
                color: Theme.text
                font.pixelSize: 21
                font.weight: Font.DemiBold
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

        // a window without a frame is resized at its edges
        Repeater {
            model: [
                { edge: Qt.TopEdge | Qt.LeftEdge, shape: Qt.SizeFDiagCursor }, { edge: Qt.TopEdge | Qt.RightEdge, shape: Qt.SizeBDiagCursor },
                { edge: Qt.BottomEdge | Qt.LeftEdge, shape: Qt.SizeBDiagCursor }, { edge: Qt.BottomEdge | Qt.RightEdge, shape: Qt.SizeFDiagCursor },
                { edge: Qt.TopEdge, shape: Qt.SizeVerCursor }, { edge: Qt.BottomEdge, shape: Qt.SizeVerCursor },
                { edge: Qt.LeftEdge, shape: Qt.SizeHorCursor }, { edge: Qt.RightEdge, shape: Qt.SizeHorCursor }
            ]
            MouseArea {
                required property var modelData
                readonly property bool atLeft: modelData.edge & Qt.LeftEdge
                readonly property bool atRight: modelData.edge & Qt.RightEdge
                readonly property bool atTop: modelData.edge & Qt.TopEdge
                readonly property bool atBottom: modelData.edge & Qt.BottomEdge
                readonly property bool corner: (atLeft || atRight) && (atTop || atBottom)
                visible: window.visibility !== Window.Maximized
                width: corner ? 12 : (atLeft || atRight) ? 5 : frame.width - 24
                height: corner ? 12 : (atTop || atBottom) ? 5 : frame.height - 24
                x: atLeft ? 0 : atRight ? frame.width - width : 12
                y: atTop ? 0 : atBottom ? frame.height - height : 12
                cursorShape: modelData.shape
                onPressed: window.startSystemResize(modelData.edge)
            }
        }
    }
}
