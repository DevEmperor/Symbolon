import QtQuick
import QtQuick.Window

// A window without a frame is resized at its edges
Item {
    id: edges
    property Window target
    anchors.fill: parent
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
            width: corner ? 12 : (atLeft || atRight) ? 5 : edges.width - 24
            height: corner ? 12 : (atTop || atBottom) ? 5 : edges.height - 24
            x: atLeft ? 0 : atRight ? edges.width - width : 12
            y: atTop ? 0 : atBottom ? edges.height - height : 12
            cursorShape: modelData.shape
            onPressed: edges.target.startSystemResize(modelData.edge)
        }
    }
}
