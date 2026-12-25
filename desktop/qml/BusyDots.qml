import QtQuick

// Something is on its way. Only shows up if it takes a moment
Row {
    id: dots
    property color color: Theme.textFaint
    spacing: 7
    opacity: 0
    SequentialAnimation on opacity {
        running: dots.visible
        PropertyAction { value: 0 }
        PauseAnimation { duration: 350 }
        NumberAnimation { to: 1; duration: Theme.anim }
    }
    Repeater {
        model: 3
        Rectangle {
            id: dot
            required property int index
            width: 8
            height: 8
            radius: 4
            color: dots.color
            SequentialAnimation on opacity {
                running: dots.visible && !Theme.calm
                loops: 20  // every picture costs power, and a page may stay open for hours
                PauseAnimation { duration: dot.index * 140 }
                NumberAnimation { from: 1; to: 0.3; duration: 380; easing.type: Easing.InOutSine }
                NumberAnimation { from: 0.3; to: 1; duration: 380; easing.type: Easing.InOutSine }
                PauseAnimation { duration: (2 - dot.index) * 140 }
            }
        }
    }
}
