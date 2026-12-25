import QtQuick
import QtQuick.Controls.Basic

// A time of the day to type in or to turn with the wheel of the mouse
Row {
    id: time
    property int minutes: 0
    signal picked(int minutes)
    spacing: 6

    function step(by) { picked((minutes + by + 1440) % 1440) }

    component Part: Field {
        id: part
        property int value
        property int most
        property int size  // how many minutes one of them is
        width: 54
        horizontalAlignment: Text.AlignHCenter
        leftPadding: 6
        rightPadding: 6
        font.features: { "tnum": 1 }
        maximumLength: 2
        inputMethodHints: Qt.ImhDigitsOnly
        validator: IntValidator { bottom: 0; top: part.most }
        text: String(value).padStart(2, "0")
        // what was typed in counts when one is done, and the binding comes back
        function take() {
            const typed = parseInt(text)
            if (!isNaN(typed) && typed !== value && typed <= most)
                time.picked(time.minutes + (typed - value) * size)
            text = Qt.binding(() => String(value).padStart(2, "0"))
        }
        onActiveFocusChanged: activeFocus ? selectAll() : take()
        onAccepted: { take(); selectAll() }
        Keys.onUpPressed: { take(); time.step(size) }
        Keys.onDownPressed: { take(); time.step(-size) }
        WheelHandler { onWheel: event => time.step(event.angleDelta.y > 0 ? part.size : -part.size) }
    }

    Part { value: Math.floor(time.minutes / 60); most: 23; size: 60; Accessible.name: "Hour" }
    Text { anchors.verticalCenter: parent.verticalCenter; text: ":"; color: Theme.textDim; font { pixelSize: 16; weight: Font.DemiBold } }
    Part { value: time.minutes % 60; most: 59; size: 1; Accessible.name: "Minute" }
}
