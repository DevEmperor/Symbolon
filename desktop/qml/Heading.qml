import QtQuick

// Heads a group of a page
Text {
    color: Theme.accent
    font.pixelSize: 13
    font.weight: Font.DemiBold
    topPadding: 18
    bottomPadding: 4
    Accessible.role: Accessible.Heading
    Accessible.name: text
}
