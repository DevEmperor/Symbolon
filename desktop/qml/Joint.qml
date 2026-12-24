import QtQuick
import QtQuick.Shapes
import "seam.js" as Seam

// The two halves of the token: this PC on the left, the phone on the right. Closed while they are connected, open while
// they are not. This is the one ornament of the program, and it always says something.
Item {
    id: joint
    property var points: []
    property bool closed: true
    property bool searching: false
    property bool missing: false     // there is no phone at all, only the place where it belongs
    property real split: 0.5         // where the line runs
    property real swing: 14
    property real corner: 22
    property real gap: 16            // when it is open
    property real progress: -1       // 0 … 1 while something crosses the line
    property color leftColor: Theme.pc
    property color rightColor: closed ? Theme.phone : Theme.tile
    default property alias leftContent: leftBox.data
    property alias rightContent: rightBox.data
    readonly property real middle: Math.round(width * split)

    property real open: closed ? 0 : gap
    Behavior on open { enabled: !Theme.calm; NumberAnimation { duration: joint.closed ? 300 : 420; easing.type: joint.closed ? Easing.OutBack : Easing.OutCubic } }
    property real breath: 0
    SequentialAnimation on breath {
        running: joint.searching && !joint.closed && !Theme.calm && joint.visible
        loops: 12
        NumberAnimation { to: 5; duration: 1200; easing.type: Easing.InOutSine }
        NumberAnimation { to: 0; duration: 1200; easing.type: Easing.InOutSine }
    }

    Item {
        width: joint.width
        height: joint.height
        x: 0
        Shape {
            anchors.fill: parent
            preferredRendererType: Shape.CurveRenderer
            ShapePath {
                strokeWidth: -1
                fillColor: joint.leftColor
                Behavior on fillColor { ColorAnimation { duration: Theme.anim } }
                PathSvg { path: Seam.left(joint.points, joint.middle - (joint.open + joint.breath) / 2, joint.height, joint.swing, joint.corner) }
            }
        }
        Item {
            id: leftBox
            width: joint.middle - joint.swing
            height: parent.height
        }
    }
    Shape {
        anchors.fill: parent
        preferredRendererType: Shape.CurveRenderer
        ShapePath {
            strokeWidth: joint.missing ? 1.6 : -1
            strokeColor: Theme.edge
            strokeStyle: ShapePath.DashLine
            dashPattern: [4, 4]
            fillColor: joint.missing ? "transparent" : joint.rightColor
            Behavior on fillColor { ColorAnimation { duration: Theme.anim } }
            PathSvg { path: Seam.right(joint.points, joint.middle + (joint.open + joint.breath) / 2, joint.width - (joint.missing ? 1 : 0), joint.height, joint.swing, joint.corner) }
        }
    }
    // a hairline stays where it was broken; what crosses it colours it
    Shape {
        anchors.fill: parent
        preferredRendererType: Shape.CurveRenderer
        visible: joint.open < 2
        ShapePath {
            strokeWidth: 1.4
            strokeColor: Theme.bg
            fillColor: "transparent"
            joinStyle: ShapePath.RoundJoin
            PathSvg { path: Seam.seam(joint.points, joint.middle, joint.height, joint.swing) }
        }
    }
    Item {
        visible: joint.progress >= 0 && joint.open < 2
        width: parent.width
        height: parent.height * Math.max(0.04, joint.progress)
        clip: true
        Behavior on height { NumberAnimation { duration: Theme.anim } }
        Shape {
            width: joint.width
            height: joint.height
            preferredRendererType: Shape.CurveRenderer
            ShapePath {
                strokeWidth: 3
                strokeColor: Theme.accent
                fillColor: "transparent"
                joinStyle: ShapePath.RoundJoin
                capStyle: ShapePath.RoundCap
                PathSvg { path: Seam.seam(joint.points, joint.middle, joint.height, joint.swing) }
            }
        }
    }
    Item {
        id: rightBox
        x: joint.middle + joint.swing + joint.open
        width: joint.width - x
        height: parent.height
    }
}
