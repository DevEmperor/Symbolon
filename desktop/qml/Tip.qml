import QtQuick
import QtQuick.Controls.Basic

// Says what a button does while the mouse rests on it. It is only made when somebody waits for it.
Loader {
    id: tip
    property string text
    property bool wanted: false
    property int delay: 350
    active: false
    onWantedChanged: if (wanted) active = true
    sourceComponent: ToolTip {
        id: sheet
        parent: tip.parent
        text: tip.text
        visible: tip.wanted
        delay: tip.delay
        // below, and above where the window ends. On top of the button, it would take the mouse away from it.
        property bool above: false
        onAboutToShow: above = parent.mapToItem(null, 0, parent.height).y + height + 14 > parent.Window.height
        y: !parent ? 0 : above ? -height - 6 : parent.height + 6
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
        // long ones get a second line
        implicitWidth: Math.min(330, Math.ceil(words.advanceWidth) + 2) + leftPadding + rightPadding
        TextMetrics { id: words; font.pixelSize: 13; font.family: sheet.contentItem.font.family; text: sheet.text }
        background: Rectangle { radius: 10; color: Theme.raised; border.color: Theme.border }
        enter: Transition { NumberAnimation { property: "opacity"; from: 0; to: 1; duration: Theme.animFast } }
        exit: Transition { NumberAnimation { property: "opacity"; from: 1; to: 0; duration: Theme.animFast } }
    }
}
