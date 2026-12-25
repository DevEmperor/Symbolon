import QtQuick
import QtQuick.Controls.Basic
import Symbolon 1.0

// The phone as camera and microphone of this PC: a viewfinder with its buttons, and below it who else can see and hear it
Item {
    id: page
    readonly property var phone: app.current
    readonly property var cast: phone.camera
    readonly property var voice: phone.microphone
    readonly property var how: cast.setting
    readonly property bool there: phone.connected
    readonly property bool running: cast.state === "running"
    readonly property bool talking: voice.state === "running"
    readonly property bool pending: cast.state === "asking" || cast.waiting
    readonly property bool shown: there || running || talking || cast.waiting || voice.waiting
    Component.onCompleted: cast.look()

    PageTitle {
        id: head
        width: parent.width
        title: "Camera"
    }

    Empty {
        visible: !page.shown
        y: page.height * 0.36
        iconName: "webcam"
        title: page.phone.name + " is not connected"
        text: "It connects by itself as soon as it is in the same Wi-Fi"
    }

    Flickable {
        id: flick
        visible: page.shown
        anchors { left: parent.left; right: parent.right; top: head.bottom; bottom: parent.bottom }
        contentHeight: all.y + all.height + 24
        boundsBehavior: Flickable.StopAtBounds
        clip: true
        ScrollBar.vertical: Bar {}

        Column {
            id: all
            x: (flick.width - width) / 2
            y: 0
            width: Math.min(flick.width - 48, 1080)
            spacing: 14

            // --- what the camera sees --------------------------------------------------------------------------
            Rectangle {
                id: finder
                width: Math.min(parent.width, (flick.height - 130) * 16 / 9)
                height: Math.round(width * 9 / 16)
                anchors.horizontalCenter: parent.horizontalCenter
                radius: 22
                color: "#171514"

                VideoView {
                    id: video
                    anchors.fill: parent
                    source: page.cast
                    radius: 22
                    mirrored: settings.cameraMirror && (page.how.front ?? false)
                }

                // before it runs
                Column {
                    visible: !video.ready
                    anchors { centerIn: parent; verticalCenterOffset: -6 }
                    width: parent.width - 60
                    spacing: 14
                    Item {
                        // a lens that opens when it begins
                        id: lens
                        anchors.horizontalCenter: parent.horizontalCenter
                        width: 96
                        height: 96
                        Rectangle { anchors.fill: parent; radius: 48; color: "transparent"; border { width: 2; color: "#5a534f" } }
                        Rectangle {
                            anchors.centerIn: parent
                            width: page.pending ? 74 : 58
                            height: width
                            radius: width / 2
                            color: "#2c2726"
                            Behavior on width { enabled: !Theme.calm; NumberAnimation { duration: 420; easing.type: Easing.OutBack } }
                            Icon { anchors.centerIn: parent; iconName: "webcam"; size: 30; color: "#e6dfdb" }
                        }
                        SequentialAnimation on opacity {
                            running: page.pending && !Theme.calm && page.visible
                            loops: Animation.Infinite
                            onStopped: lens.opacity = 1
                            NumberAnimation { to: 0.5; duration: 800; easing.type: Easing.InOutSine }
                            NumberAnimation { to: 1; duration: 800; easing.type: Easing.InOutSine }
                        }
                    }
                    Text {
                        width: parent.width
                        text: page.cast.state === "asking" && !page.cast.waiting ? "Allow it on " + page.phone.name : page.cast.problem || page.phone.name + " as a camera"
                        textFormat: Text.PlainText
                        color: "#f2edea"
                        font.pixelSize: 17
                        font.weight: Font.DemiBold
                        horizontalAlignment: Text.AlignHCenter
                        wrapMode: Text.WordWrap
                    }
                    TextButton {
                        anchors.horizontalCenter: parent.horizontalCenter
                        text: page.pending ? "Cancel" : "Start the camera"
                        emphasized: true
                        fill: page.pending ? "#33ffffff" : Theme.accentStrong
                        fillOver: page.pending ? "#4dffffff" : Theme.accentOver
                        onClicked: page.pending ? page.cast.stop() : page.cast.start()
                    }
                }

                // on the air
                Rectangle {
                    visible: video.ready
                    anchors { left: parent.left; top: parent.top; margins: 14 }
                    width: air.width + 22
                    height: 28
                    radius: 14
                    color: "#a0000000"
                    Row {
                        id: air
                        anchors.centerIn: parent
                        spacing: 7
                        Rectangle { anchors.verticalCenter: parent.verticalCenter; width: 8; height: 8; radius: 4; color: page.cast.used || page.cast.recording ? "#ff5a52" : "#8fd19a" }
                        Text {
                            text: page.cast.recording ? Math.floor(page.cast.seconds / 60) + ":" + String(page.cast.seconds % 60).padStart(2, "0") : page.cast.used ? "A program is watching" : "Ready"
                            color: "#ffffff"
                            font.pixelSize: 12
                            font.weight: Font.Medium
                            font.features: { "tnum": 1 }
                        }
                    }
                }

                // the buttons of a camera
                Rectangle {
                    id: tools
                    visible: video.ready
                    anchors { horizontalCenter: parent.horizontalCenter; bottom: parent.bottom; bottomMargin: 14 }
                    width: strip.width + 16
                    height: 54
                    radius: 27
                    color: "#b8000000"
                    // white on dark, whatever the theme is
                    component Tool: AbstractButton {
                        id: tool
                        property string iconName
                        property string tip
                        property bool on: false
                        property color ground: on ? "#50ffffff" : "transparent"
                        implicitWidth: 42
                        implicitHeight: 42
                        hoverEnabled: true
                        Accessible.name: tip
                        background: Rectangle {
                            radius: 21
                            color: tool.ground.a > 0 ? tool.ground : tool.pressed ? "#4dffffff" : tool.hovered ? "#30ffffff" : "transparent"
                            border { width: tool.visualFocus ? 2 : 0; color: "#ffffff" }
                        }
                        contentItem: Item { Icon { anchors.centerIn: parent; iconName: tool.iconName; size: 20; color: "#ffffff" } }
                        Tip { text: tool.tip; wanted: tool.hovered && tool.tip.length > 0 }
                    }
                    Row {
                        id: strip
                        anchors.centerIn: parent
                        spacing: 2
                        Tool { visible: page.how.both ?? false; iconName: "flip"; tip: page.how.front ? "Use the back camera" : "Use the front camera"; onClicked: page.cast.adjust("front", !page.how.front) }
                        Tool { visible: page.how.hasTorch ?? false; iconName: "torch"; tip: page.how.torch ? "Light off" : "Light on"; on: page.how.torch ?? false; onClicked: page.cast.adjust("torch", !page.how.torch) }
                        Tool { iconName: "rotate"; tip: "Turn the picture"; onClicked: page.cast.adjust("turn", ((page.how.turn ?? 0) + 90) % 360) }
                        Item {
                            visible: zoom.most > zoom.least + 0.05 && finder.width > 620
                            width: 170
                            height: 42
                            Icon { id: glass; x: 8; anchors.verticalCenter: parent.verticalCenter; iconName: "zoom"; size: 17; color: "#d8d0cc" }
                            Slider {
                                id: zoom
                                readonly property real least: page.how.least ?? 1
                                readonly property real most: page.how.most ?? 1
                                anchors { left: glass.right; leftMargin: 8; right: times.left; rightMargin: 6; verticalCenter: parent.verticalCenter }
                                // every step feels the same this way
                                from: Math.log(least)
                                to: Math.log(Math.max(most, least + 0.01))
                                Accessible.name: "Zoom"
                                Binding on value { when: !zoom.pressed; value: Math.log(page.how.zoom ?? 1) }
                                onMoved: if (!pace.running) { page.cast.adjust("zoom", Math.exp(value)); pace.start() }
                                onPressedChanged: if (!pressed) page.cast.adjust("zoom", Math.exp(value))
                                Timer { id: pace; interval: 60; onTriggered: if (zoom.pressed) page.cast.adjust("zoom", Math.exp(zoom.value)) }
                                background: Rectangle {
                                    y: (zoom.height - height) / 2
                                    width: zoom.width
                                    height: 4
                                    radius: 2
                                    color: "#59ffffff"
                                    Rectangle { width: zoom.visualPosition * parent.width; height: 4; radius: 2; color: "#ffffff" }
                                }
                                handle: Rectangle { x: zoom.visualPosition * (zoom.width - width); y: (zoom.height - height) / 2; width: 14; height: 14; radius: 7; color: "#ffffff" }
                            }
                            Text { id: times; anchors { right: parent.right; rightMargin: 6; verticalCenter: parent.verticalCenter } width: 34; text: (page.how.zoom ?? 1).toFixed(1) + "×"; color: "#ffffff"; font.pixelSize: 12; horizontalAlignment: Text.AlignRight }
                        }
                        Tool { iconName: "camera"; tip: "Save a picture"; onClicked: page.cast.capture() }
                        Tool { iconName: page.cast.recording ? "stop" : "record"; tip: page.cast.recording ? "Stop recording" : "Record a video"; onClicked: page.cast.record(!page.cast.recording) }
                        Tool { iconName: "close"; tip: "Stop the camera"; ground: "#d63a3c"; onClicked: page.cast.stop() }
                    }
                }
            }

            // --- the microphone --------------------------------------------------------------------------------
            Rectangle {
                width: parent.width
                height: 84
                radius: 20
                color: page.talking ? Theme.plate : Theme.card
                Behavior on color { ColorAnimation { duration: Theme.anim } }
                Rectangle {
                    id: plate
                    x: 18
                    anchors.verticalCenter: parent.verticalCenter
                    width: 44
                    height: 44
                    radius: 14
                    color: page.talking ? Theme.accent : Theme.plate
                    Icon { anchors.centerIn: parent; iconName: page.talking && page.voice.muted ? "mic-off" : "mic"; size: 21; color: page.talking ? Theme.card : Theme.accent }
                }
                Column {
                    id: words
                    anchors { left: plate.right; leftMargin: 14; verticalCenter: parent.verticalCenter }
                    // the sound is drawn next to it
                    width: page.talking ? Math.min(260, parent.width - 330) : buttons.x - x - 14
                    spacing: 2
                    Text { width: parent.width; text: "Microphone"; color: Theme.text; font.pixelSize: 15; font.weight: Font.DemiBold; elide: Text.ElideRight }
                    Text {
                        width: parent.width
                        text: page.voice.state === "asking" && !page.voice.waiting ? "Allow it on the phone" : page.voice.problem || (page.talking && page.voice.setting.muted ? "It is muted on the phone" : page.talking ? "Choose “Microphone of " + page.phone.name + "” in the other program" : "Speak into the phone instead of this PC")
                        textFormat: Text.PlainText
                        color: Theme.textDim
                        font.pixelSize: 13
                        wrapMode: Text.WordWrap
                        maximumLineCount: 2
                        elide: Text.ElideRight
                    }
                }
                // the voice, as a line that moves on
                Canvas {
                    id: wave
                    anchors { left: words.right; leftMargin: 18; right: buttons.left; rightMargin: 14; verticalCenter: parent.verticalCenter }
                    height: 48
                    visible: page.talking && width > 60
                    property var heights: []
                    readonly property color ink: Theme.accent
                    onInkChanged: requestPaint()
                    Connections {
                        target: page.voice
                        function onHeard() {
                            const most = Math.floor(wave.width / 5)
                            wave.heights = wave.heights.concat([Math.min(1, Math.pow(page.voice.level, 0.6) * 1.3)]).slice(-most)
                            wave.requestPaint()
                        }
                    }
                    onPaint: {
                        const c = getContext("2d")
                        c.reset()
                        c.fillStyle = ink
                        for (let i = 0; i < heights.length; ++i) {
                            const h = Math.max(3, heights[i] * height)
                            c.beginPath()
                            c.roundedRect(width - (heights.length - i) * 5, (height - h) / 2, 3, h, 1.5, 1.5)
                            c.fill()
                        }
                    }
                }
                Binding { target: page.voice; property: "metered"; value: page.talking && page.visible; restoreMode: Binding.RestoreValue }
                Row {
                    id: buttons
                    anchors { right: parent.right; rightMargin: 16; verticalCenter: parent.verticalCenter }
                    spacing: 6
                    IconButton { visible: page.talking; iconName: page.voice.muted ? "mic-off" : "mic"; tip: page.voice.muted ? "Unmute" : "Mute"; onClicked: page.voice.muted = !page.voice.muted }
                    TextButton {
                        text: page.voice.state === "asking" || page.voice.waiting ? "Cancel" : page.talking ? "Stop" : "Start"
                        onClicked: page.voice.state === "off" && !page.voice.waiting ? page.voice.start() : page.voice.stop()
                    }
                }
            }

            // --- how it is to be, and who can see it -----------------------------------------------------------
            Grid {
                id: pair
                width: parent.width
                columns: width > 720 ? 2 : 1
                spacing: 14
                readonly property real part: columns === 2 ? (width - 14) / 2 : width

                Card {
                    width: pair.part
                    title: "Picture"
                    iconName: "sliders"
                    Choice {
                        chosen: settings.cameraQuality
                        options: [{ id: "hd", text: "720p" }, { id: "fhd", text: "1080p" }, { id: "uhd", text: "4K" }]
                        onPicked: id => page.cast.adjust("quality", id)
                    }
                    Toggle { width: parent.width; text: "60 pictures a second"; detail: "Smoother, if the camera of the phone can do it"; checked: settings.cameraSmooth; onClicked: page.cast.adjust("smooth", !checked) }
                    Toggle { width: parent.width; text: "Fill the picture"; detail: "No black at the sides while the phone stands upright"; checked: settings.cameraFill; onClicked: page.cast.adjust("fill", !checked) }
                    Toggle { width: parent.width; text: "Mirror the front camera here"; detail: "Others see you the right way round"; checked: settings.cameraMirror; onClicked: settings.cameraMirror = !checked }
                    Toggle { width: parent.width; text: "Clear voice"; detail: "Takes echo and noise out of the microphone. Better without it for music."; checked: settings.microphoneClear; onClicked: { settings.microphoneClear = !checked; page.voice.change({ clear: !checked }) } }
                }
                Card {
                    width: pair.part
                    title: "In other programs"
                    iconName: "grid"
                    Note {
                        width: parent.width
                        text: page.cast.everywhere === "ready" ? "Choose “Phone (Symbolon)” as the camera in any program"
                            : "Choose “" + page.phone.name + "” as the camera. Firefox, OBS and the programs of GNOME find it."
                    }
                    Toggle { width: parent.width; text: "Always offer it"; detail: "The camera starts when a program wants it, and " + page.phone.name + " asks you first"; checked: settings.cameraOffer; onClicked: settings.cameraOffer = !checked }
                    Column {
                        visible: page.cast.everywhere.length > 0
                        width: parent.width
                        spacing: 8
                        Rectangle { width: parent.width; height: 1; color: Theme.border }
                        Text { text: "All programs"; color: Theme.text; font.pixelSize: 14; font.weight: Font.Medium }
                        Note {
                            width: parent.width
                            text: page.cast.setupProblem || (page.cast.everywhere === "ready" ? "Set up. It stays that way after a restart."
                                : page.cast.everywhere === "module" ? "Zoom, Discord and Chrome only know cameras that look like a device. For that, install the package v4l2loopback of your distribution."
                                : "Zoom, Discord and Chrome only know cameras that look like a device. Symbolon can add one, and asks for your password once.")
                            color: page.cast.setupProblem ? Theme.warning : Theme.textDim
                        }
                        TextButton {
                            visible: page.cast.everywhere !== "module"
                            enabled: !page.cast.settingUp
                            text: page.cast.everywhere === "ready" ? "Remove it" : "Set it up"
                            onClicked: page.cast.setUp(page.cast.everywhere !== "ready")
                        }
                        TextButton { visible: page.cast.everywhere === "module"; text: "Look again"; onClicked: page.cast.look() }
                    }
                }
            }
        }
    }
    TopFade { page: flick; visible: flick.visible && opacity > 0 }
}
