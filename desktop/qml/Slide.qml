import QtQuick
import QtQuick.Controls.Basic

// A slider with a sign in front. While it is being held, the value goes out at most ten times a second.
Item {
    id: slide
    property string iconName
    property string label
    property real value: 0      // 0 … 100
    property bool available: true
    signal moved(real value)
    signal iconClicked

    implicitHeight: 36
    opacity: available ? 1 : 0.4
    onValueChanged: if (!bar.pressed) bar.value = value

    IconButton {
        id: symbol
        anchors { left: parent.left; leftMargin: -8; verticalCenter: parent.verticalCenter }
        iconName: slide.iconName
        tip: slide.label
        enabled: slide.available
        onClicked: slide.iconClicked()
    }
    Slider {
        id: bar
        anchors { left: symbol.right; leftMargin: 4; right: number.left; rightMargin: 10; verticalCenter: parent.verticalCenter }
        from: 0
        to: 100
        stepSize: 1
        enabled: slide.available
        hoverEnabled: true
        Component.onCompleted: value = slide.value
        Accessible.name: slide.label
        property real told: -1
        onMoved: if (!pace.running) { tell(); pace.start() }
        onPressedChanged: if (!pressed) tell()
        function tell() {
            if (told === value)
                return
            told = value
            slide.moved(Math.round(value))
        }
        Timer {
            id: pace
            interval: 100
            onTriggered: bar.tell()
        }
        WheelHandler {
            onWheel: event => {
                bar.value = Math.max(0, Math.min(100, bar.value + (event.angleDelta.y > 0 ? 5 : -5)))
                bar.tell()
            }
        }
        background: Rectangle {
            y: (bar.height - height) / 2
            width: bar.width
            height: bar.hovered || bar.pressed ? 8 : 6
            radius: height / 2
            color: Theme.surfacePressed
            Behavior on height { NumberAnimation { duration: Theme.animFast } }
            Rectangle {
                width: Math.max(height, bar.visualPosition * parent.width)
                height: parent.height
                radius: parent.radius
                color: Theme.accent
            }
        }
        handle: Rectangle {
            x: bar.visualPosition * (bar.width - width)
            y: (bar.height - height) / 2
            width: 14
            height: 14
            radius: 7
            color: Theme.accent
            scale: bar.hovered || bar.pressed || bar.visualFocus ? 1.25 : 1
            Behavior on scale { NumberAnimation { duration: Theme.animFast } }
        }
    }
    Text {
        id: number
        anchors { right: parent.right; verticalCenter: parent.verticalCenter }
        width: 30
        text: Math.round(bar.value)
        color: Theme.textFaint
        font.pixelSize: 12
        font.features: { "tnum": 1 }
        horizontalAlignment: Text.AlignRight
    }
}
