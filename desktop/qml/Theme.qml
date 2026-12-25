pragma Singleton
import QtQuick

// Colours, sizes and motion. The colours come from design/themes.json, which the phone uses as well.
QtObject {
    readonly property var colors: look.colors
    readonly property bool dark: look.dark
    readonly property bool calm: look.calm

    // --- surfaces, from the bottom up ------------------------------------------------------------------------
    readonly property color bg: colors.ground
    readonly property color side: colors.rail
    readonly property color card: colors.card
    readonly property color tile: colors.tile
    readonly property color raised: colors.top
    readonly property color border: colors.line
    readonly property color edge: colors.edge
    // a wash over whatever lies below
    readonly property color surface: Qt.rgba(text.r, text.g, text.b, 0.05)
    readonly property color surfaceHover: Qt.rgba(text.r, text.g, text.b, 0.09)
    readonly property color surfacePressed: Qt.rgba(text.r, text.g, text.b, 0.14)

    // --- what lies on them -----------------------------------------------------------------------------------
    readonly property color text: colors.text
    readonly property color textDim: colors.dim
    readonly property color textFaint: colors.faint
    readonly property color accent: colors.accent
    readonly property color accentStrong: colors.fill
    readonly property color accentOver: colors.fillOver
    readonly property color accentSoft: colors.soft
    // the only colour that no theme changes, for what went wrong
    readonly property color warning: colors.warn

    // under a sign in the colour of the accent
    readonly property color plate: colors.plate

    // --- the two halves of the token, the same colour twice: this PC the stronger one, the phone the softer one -
    readonly property color pc: colors.pc
    readonly property color pcTile: colors.pcTile
    readonly property color pcMark: colors.pcMark
    readonly property color phone: colors.phone
    readonly property color phoneTile: colors.phoneTile
    readonly property color phoneMark: colors.phoneMark

    // Colours that the user gives to a note or a key of the deck. Without one it takes the colour of the theme.
    readonly property var pens: ["", "amber", "moss", "petrol", "blue", "violet", "rose"]
    function pen(name) {
        return colors[name] ?? accent
    }
    // The same words as on the phone
    function penName(name) {
        return {amber: "Yellow", moss: "Green", petrol: "Teal", blue: "Blue", violet: "Purple", rose: "Red"}[name] ?? "Colour of the theme"
    }
    function penPlate(name) {
        return colors[name + "Plate"] ?? plate
    }

    // --- sizes and motion ------------------------------------------------------------------------------------
    readonly property int radius: 18
    readonly property int radiusCard: 16
    readonly property int radiusSmall: 10
    readonly property int animFast: calm ? 0 : 120
    readonly property int anim: calm ? 0 : 220
    readonly property int animSlow: calm ? 0 : 420
}
