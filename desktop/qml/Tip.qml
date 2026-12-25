import QtQuick
import QtQuick.Controls.Basic

// Says what a button does while the mouse rests on it. It is only made when somebody waits for it.
Loader {
    id: tip
    property string text
    property bool wanted: false
    property int delay: 350
    property bool beside: false  // for buttons one below the other, where it would lie on the next one
    property bool done: false    // after a click it is known what the button does, and a menu may have opened there
    active: false
    onWantedChanged: if (wanted) active = true
    Connections {
        target: tip.parent
        ignoreUnknownSignals: true
        function onPressed() { tip.done = true }
        function onHoveredChanged() { if (!tip.parent.hovered) tip.done = false }
    }
    sourceComponent: ToolTip {
        id: sheet
        parent: tip.parent
        text: tip.text
        visible: tip.wanted && !tip.done
        delay: tip.delay
        enabled: false  // a click on it belongs to what is under it
        // below, and above where the window ends. On top of the button, it would take the mouse away from it.
        property bool above: false
        property bool left: false
        onAboutToShow: {
            above = parent.mapToItem(null, 0, parent.height).y + height + 14 > parent.Window.height
            left = parent.mapToItem(null, parent.width, 0).x + width + 14 > parent.Window.width
        }
        x: !parent ? 0 : !tip.beside ? (parent.width - width) / 2 : left ? -width - 6 : parent.width + 6
        y: !parent ? 0 : tip.beside ? (parent.height - height) / 2 : above ? -height - 6 : parent.height + 6
        margins: 8
        padding: 7
        leftPadding: 11
        rightPadding: 11
        contentItem: Text {
            text: sheet.text
            textFormat: Text.PlainText
            color: Theme.text
            font.pixelSize: 13
            wrapMode: Text.WordWrap
        }
        // long ones get a second line, about as long as the first one
        readonly property int lines: Math.ceil(words.advanceWidth / 330)
        implicitWidth: Math.min(330, Math.ceil(words.advanceWidth / lines * (lines > 1 ? 1.15 : 1)) + 2) + leftPadding + rightPadding
        TextMetrics { id: words; font.pixelSize: 13; font.family: sheet.contentItem.font.family; text: sheet.text }
        background: Rectangle { radius: 10; color: Theme.raised; border.color: Theme.border }
        enter: Transition { NumberAnimation { property: "opacity"; from: 0; to: 1; duration: Theme.animFast } }
        exit: Transition { NumberAnimation { property: "opacity"; from: 1; to: 0; duration: Theme.animFast } }
    }
}
