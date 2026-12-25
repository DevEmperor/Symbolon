import QtQuick
import QtQuick.Controls.Basic

// One photo in the whole window. Left and right go to the others, the wheel comes closer
FocusScope {
    id: viewer
    readonly property var gallery: app.current ? app.current.photos : null
    readonly property var all: gallery ? gallery.photos : []
    readonly property int at: gallery ? all.findIndex(p => p.path === gallery.shown) : -1
    // opened from somewhere else, the list may not be here yet
    readonly property var photo: at >= 0 ? all[at] : gallery ? gallery.latest.find(p => p.path === gallery.shown) ?? null : null
    readonly property bool small: width < 720
    property bool quietTools: false

    function go(step) {
        if (at >= 0 && all[at + step])
            gallery.shown = all[at + step].path
        if (at >= all.length - 4 && gallery.more)
            gallery.loadMore()
    }
    function leave() { gallery.shown = "" }

    focus: true
    Component.onCompleted: forceActiveFocus()
    onPhotoChanged: { canvas.turned = 0; canvas.fit() }
    Keys.onLeftPressed: go(-1)
    Keys.onRightPressed: go(1)
    Keys.onSpacePressed: photo && photo.video ? app.current.files.play(photo.path) : go(1)
    Keys.onPressed: event => {
        if (event.key === Qt.Key_R) canvas.turn()
        else if (event.key === Qt.Key_Plus) canvas.zoom(1.25, width / 2, height / 2)
        else if (event.key === Qt.Key_Minus) canvas.zoom(0.8, width / 2, height / 2)
        else if (event.key === Qt.Key_0) canvas.fit()
        else return
        event.accepted = true
    }
    Shortcut { sequence: "Escape"; onActivated: canvas.scale_ > 1.01 ? canvas.fit() : viewer.leave() }
    Shortcut { sequences: [StandardKey.Copy]; onActivated: viewer.gallery.copy(viewer.photo.path) }
    Shortcut { sequences: [StandardKey.Save]; onActivated: app.current.files.fetch([viewer.photo.path]) }
    Shortcut { sequences: [StandardKey.Delete]; onActivated: remove.open() }

    Rectangle { anchors.fill: parent; radius: Theme.radius; color: "#0c0a0a" }
    // nothing below hears about the mouse
    MouseArea { anchors.fill: parent; hoverEnabled: true; onPositionChanged: { viewer.quietTools = false; rest.restart() } onWheel: event => canvas.zoom(event.angleDelta.y > 0 ? 1.2 : 1 / 1.2, event.x, event.y) }
    Timer { id: rest; interval: 2600; onTriggered: viewer.quietTools = canvas.scale_ > 1.01 }

    Item {
        id: canvas
        property real scale_: 1
        property real dx: 0
        property real dy: 0
        // at 1, the picture is as large as the window allows
        readonly property real ratio: viewer.photo && viewer.photo.width > 0 && viewer.photo.height > 0 ? viewer.photo.width / viewer.photo.height : 1
        // only for the eyes, the picture on the phone stays as it is
        property int turned: 0
        readonly property bool across: turned % 180 !== 0
        function turn() { turned = (turned + 90) % 360; fit() }
        function fit() { scale_ = 1; dx = 0; dy = 0 }
        function hold() {
            const wide = across ? sharp.paintedHeight : sharp.paintedWidth, high = across ? sharp.paintedWidth : sharp.paintedHeight
            const mx = Math.max(0, (wide * scale_ - width) / 2), my = Math.max(0, (high * scale_ - height) / 2)
            dx = Math.max(-mx, Math.min(mx, dx))
            dy = Math.max(-my, Math.min(my, dy))
        }
        function zoom(by, x, y) {
            const next = Math.max(1, Math.min(8, scale_ * by))
            const px = x - width / 2 - dx, py = y - height / 2 - dy
            dx -= px * (next / scale_ - 1)
            dy -= py * (next / scale_ - 1)
            scale_ = next
            hold()
        }
        anchors.fill: parent
        clip: true
        Item {
            width: canvas.across ? parent.height : parent.width
            height: canvas.across ? parent.width : parent.height
            x: (parent.width - width) / 2 + canvas.dx
            y: (parent.height - height) / 2 + canvas.dy
            rotation: canvas.turned
            scale: canvas.scale_
            Behavior on scale { enabled: !Theme.calm && !drag.active; NumberAnimation { duration: 90 } }
            // the small one is there at once
            Image {
                anchors.fill: parent
                visible: sharp.status !== Image.Ready
                source: viewer.photo ? viewer.photo.thumb : ""
                sourceSize: Qt.size(256, 256)
                fillMode: Image.PreserveAspectFit
                asynchronous: true
            }
            Image {
                id: sharp
                anchors.fill: parent
                source: viewer.photo ? viewer.photo.thumb : ""
                // closer up, more of it is fetched
                sourceSize: canvas.scale_ > 1.6 ? Qt.size(4096, 4096) : Qt.size(2048, 2048)
                fillMode: Image.PreserveAspectFit
                asynchronous: true
                retainWhileLoading: true
                mipmap: true
            }
        }
        DragHandler {
            id: drag
            target: null
            enabled: canvas.scale_ > 1.01
            property real fromX
            property real fromY
            onActiveChanged: if (active) { fromX = canvas.dx; fromY = canvas.dy }
            onActiveTranslationChanged: { canvas.dx = fromX + activeTranslation.x; canvas.dy = fromY + activeTranslation.y; canvas.hold() }
        }
        TapHandler { onDoubleTapped: point => canvas.scale_ > 1.01 ? canvas.fit() : canvas.zoom(3, point.position.x, point.position.y) }
        PinchHandler { target: null; onScaleChanged: delta => canvas.zoom(delta, centroid.position.x, centroid.position.y) }
    }
    // the next one is already on its way
    Image { visible: false; asynchronous: true; sourceSize: Qt.size(2048, 2048); source: sharp.status === Image.Ready && viewer.all[viewer.at + 1] ? viewer.all[viewer.at + 1].thumb : "" }
    BusyDots { visible: sharp.status === Image.Loading; anchors { horizontalCenter: parent.horizontalCenter; bottom: parent.bottom; bottomMargin: 30 } }

    component Round: AbstractButton {
        id: round
        property string iconName
        property string tip
        property int size: 42
        implicitWidth: size
        implicitHeight: size
        hoverEnabled: true
        focusPolicy: Qt.NoFocus
        Accessible.name: tip
        Tip { text: round.tip; wanted: round.hovered && round.tip.length > 0 }
        background: Rectangle { radius: round.size / 2; color: round.pressed ? "#80ffffff" : round.hovered ? "#50ffffff" : "#99201c1c" }
        contentItem: Item { Icon { anchors.centerIn: parent; iconName: round.iconName; size: round.size * 0.45; color: "#ffffff" } }
    }

    Item {
        anchors.fill: parent
        opacity: viewer.quietTools ? 0 : 1
        visible: opacity > 0
        Behavior on opacity { NumberAnimation { duration: 260 } }

        Rectangle {
            width: parent.width
            height: 96
            topLeftRadius: Theme.radius
            topRightRadius: Theme.radius
            gradient: Gradient { GradientStop { position: 0; color: "#b0000000" } GradientStop { position: 1; color: "transparent" } }
        }
        Column {
            anchors { left: parent.left; leftMargin: 24; right: tools.left; rightMargin: 14; top: parent.top; topMargin: 17 }
            spacing: 2
            Text { width: parent.width; text: viewer.photo ? viewer.photo.day + ", " + viewer.photo.clock : ""; color: "#ffffff"; font.pixelSize: 16; font.weight: Font.DemiBold; elide: Text.ElideRight }
            Text {
                width: parent.width
                text: !viewer.photo ? "" : [viewer.photo.name, viewer.photo.width > 0 ? viewer.photo.width + " × " + viewer.photo.height : "", viewer.photo.size].filter(t => t.length > 0).join(", ")
                textFormat: Text.PlainText
                color: "#d0ffffff"
                font.pixelSize: 13
                elide: Text.ElideMiddle
            }
        }
        Row {
            id: tools
            anchors { right: parent.right; rightMargin: 14; top: parent.top; topMargin: 14 }
            spacing: 6
            Round { iconName: "receive"; tip: "Save on this PC"; onClicked: app.current.files.fetch([viewer.photo.path]) }
            Round { visible: !viewer.small && viewer.photo !== null && !viewer.photo.video; iconName: "turn"; tip: "Turn it in this window (R)"; onClicked: canvas.turn() }
            Round { visible: !viewer.small; iconName: "copy"; tip: "Copy"; onClicked: viewer.gallery.copy(viewer.photo.path) }
            Round { visible: !viewer.small; iconName: "open"; tip: "Open with a program"; onClicked: app.current.files.openFile(viewer.photo.path) }
            Round { iconName: "trash"; tip: "Delete"; onClicked: remove.open() }
            Round { iconName: "close"; tip: "Back"; onClicked: viewer.leave() }
        }
        Round { visible: viewer.at > 0; anchors { left: parent.left; leftMargin: 16; verticalCenter: parent.verticalCenter } iconName: "left"; tip: "The one after it"; onClicked: viewer.go(-1) }
        Round { visible: viewer.at >= 0 && viewer.at < viewer.all.length - 1; anchors { right: parent.right; rightMargin: 16; verticalCenter: parent.verticalCenter } iconName: "forward"; tip: "The one before it"; onClicked: viewer.go(1) }
        Round { visible: viewer.photo !== null && viewer.photo.video; anchors.centerIn: parent; size: 76; iconName: "play"; tip: "Play"; onClicked: app.current.files.play(viewer.photo.path) }
        Rectangle {
            visible: viewer.photo !== null && viewer.photo.video
            anchors { horizontalCenter: parent.horizontalCenter; verticalCenter: parent.verticalCenter; verticalCenterOffset: 60 }
            width: length.width + 22
            height: 26
            radius: 13
            color: "#99201c1c"
            Text { id: length; anchors.centerIn: parent; text: viewer.photo ? viewer.photo.length : ""; color: "#ffffff"; font { pixelSize: 14; features: ({ tnum: 1 }) } }
        }
    }

    Question {
        id: remove
        title: viewer.photo && viewer.photo.video ? "Delete this video?" : "Delete this photo?"
        text: "The phone keeps it in its trash for 30 days"
        accept: "Delete"
        onAccepted: {
            const gone = viewer.photo.path
            const next = viewer.all[viewer.at + 1] ?? viewer.all[viewer.at - 1]
            viewer.gallery.shown = next ? next.path : ""
            viewer.gallery.remove([gone])
        }
    }
}
