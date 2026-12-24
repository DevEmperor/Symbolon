import QtQuick

// Something that runs on the phone: a delivery, a route, a timer, a download
Item {
    id: row
    property var entry
    property real now: Date.now()
    readonly property int seconds: entry.until > 0 ? Math.max(0, Math.round((entry.until - now) / 1000)) : -1
    readonly property bool measured: entry.progress >= 0 || entry.running

    width: parent ? parent.width : 0
    height: Math.max(48, words.height + 12)

    Timer { interval: 1000; repeat: true; running: row.visible && row.entry.until > 0; triggeredOnStart: true; onTriggered: row.now = Date.now() }

    function clock(all) {
        const two = n => String(n).padStart(2, "0")
        const h = Math.floor(all / 3600), m = Math.floor(all % 3600 / 60), s = all % 60
        return h > 0 ? h + ":" + two(m) + ":" + two(s) : m + ":" + two(s)
    }

    Image {
        id: face
        anchors.verticalCenter: parent.verticalCenter
        width: 36
        height: 36
        sourceSize: Qt.size(72, 72)
        source: row.entry.icon
        fillMode: Image.PreserveAspectFit
    }
    Column {
        id: words
        anchors { left: face.right; leftMargin: 13; right: parent.right; verticalCenter: parent.verticalCenter }
        spacing: 3
        Item {
            width: parent.width
            height: name.height
            Text { id: name; width: parent.width - amount.width - 10; text: row.entry.title.length > 0 ? row.entry.title : row.entry.app; textFormat: Text.PlainText; color: Theme.text; font.pixelSize: 14; font.weight: Font.DemiBold; elide: Text.ElideRight }
            Text {
                id: amount
                anchors { right: parent.right; baseline: name.baseline }
                text: row.seconds >= 0 ? row.clock(row.seconds) : row.entry.progress >= 0 ? Math.round(row.entry.progress * 100) + "%" : ""
                color: Theme.hue("moss")
                font { pixelSize: 14; weight: Font.DemiBold; features: ({ tnum: 1 }) }
            }
        }
        Text { visible: text.length > 0; width: parent.width; text: row.entry.text.replace(/\s+/g, " "); textFormat: Text.PlainText; color: Theme.textDim; font.pixelSize: 13; elide: Text.ElideRight; maximumLineCount: 1 }
        Rectangle {
            visible: row.measured
            width: parent.width
            height: 5
            radius: 2.5
            color: Theme.surfaceHover
            clip: true
            Rectangle {
                id: bar
                // without a measure it wanders
                readonly property bool open: row.entry.progress < 0
                property real at: 0
                x: open ? at * parent.width * 0.7 : 0
                width: parent.width * (open ? 0.3 : Math.min(1, row.entry.progress))
                height: parent.height
                radius: 2.5
                color: Theme.hue("moss")
                Behavior on width { NumberAnimation { duration: Theme.anim; easing.type: Easing.OutCubic } }
                SequentialAnimation on at {
                    running: bar.open && bar.visible && !settings.lessMotion
                    loops: Animation.Infinite
                    NumberAnimation { to: 1; duration: 1100; easing.type: Easing.InOutSine }
                    NumberAnimation { to: 0; duration: 1100; easing.type: Easing.InOutSine }
                }
            }
        }
    }
}
