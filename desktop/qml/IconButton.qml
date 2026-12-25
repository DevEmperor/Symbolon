import QtQuick
import QtQuick.Controls.Basic

// Flat, rounded button with an icon. The tooltip says what it does, and where there is room, a word next to the icon does.
AbstractButton {
    id: btn
    property string iconName
    property string label                // the word next to the icon
    property string tip
    property bool tipBeside: false
    property int iconSize: 18
    property bool filled: false          // the one button that matters here
    property color tint: "transparent"   // a colour of its own for the icon
    readonly property color ink: btn.filled ? "#ffffff" : btn.tint.a > 0 ? btn.tint : btn.hovered ? Theme.text : Theme.textDim

    implicitWidth: label.length > 0 ? inside.implicitWidth + 24 : 34
    implicitHeight: 34
    hoverEnabled: true
    Accessible.name: tip || label

    background: Rectangle {
        radius: btn.filled ? 13 : Theme.radiusSmall
        color: btn.filled ? (btn.pressed || btn.hovered ? Theme.accentOver : Theme.accentStrong) : btn.pressed ? Theme.surfacePressed : (btn.hovered ? Theme.surfaceHover : "transparent")
        border { width: btn.visualFocus ? 2 : 0; color: btn.filled ? Theme.text : Theme.accent }
        Behavior on color { ColorAnimation { duration: Theme.animFast } }
    }
    contentItem: Item {
        Row {
            id: inside
            anchors.centerIn: parent
            spacing: 8
            Icon {
                anchors.verticalCenter: parent.verticalCenter
                iconName: btn.iconName
                size: btn.iconSize
                color: btn.ink
            }
            Text {
                visible: btn.label.length > 0
                anchors.verticalCenter: parent.verticalCenter
                text: btn.label
                color: btn.ink
                font.pixelSize: 13
                font.weight: Font.Medium
            }
        }
    }

    Tip { text: btn.tip; beside: btn.tipBeside; wanted: btn.hovered && !btn.pressed && btn.tip.length > 0 && btn.tip !== btn.label }
}
