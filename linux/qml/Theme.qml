pragma Singleton
import QtQuick

// Colours, sizes and motion as in QuickBible; light or dark and the accent follow the KDE colour scheme
QtObject {
    readonly property bool dark: app.dark
    function pick(d, l) {
        return dark ? d : l
    }

    readonly property color bg: pick("#0e0c0f", "#faf8f8")
    readonly property color side: pick("#141116", "#f1eeef")
    readonly property color raised: pick("#1f1b22", "#ffffff")
    readonly property color good: pick("#5fc88f", "#23804f")
    readonly property color warning: pick("#e8b04a", "#8a5b00")
    readonly property color surface: pick(Qt.rgba(1, 1, 1, 0.055), Qt.rgba(0, 0, 0, 0.04))
    readonly property color surfaceHover: pick(Qt.rgba(1, 1, 1, 0.095), Qt.rgba(0, 0, 0, 0.065))
    readonly property color surfacePressed: pick(Qt.rgba(1, 1, 1, 0.13), Qt.rgba(0, 0, 0, 0.10))
    readonly property color border: pick(Qt.rgba(1, 1, 1, 0.09), Qt.rgba(0, 0, 0, 0.09))

    readonly property color text: pick("#f1eff1", "#17131a")
    readonly property color textDim: pick("#b3adb4", "#4f4851")
    readonly property color textFaint: pick("#8d868f", "#635a64")

    readonly property real accentHue: app.accent.hslHue < 0 ? 0 : app.accent.hslHue
    readonly property real accentSat: Math.min(app.accent.hslSaturation, 0.85)
    readonly property color accent: dark ? Qt.hsla(accentHue, accentSat, 0.62, 1) : Qt.hsla(accentHue, accentSat, 0.38, 1)
    readonly property color accentStrong: dark ? Qt.hsla(accentHue, accentSat, 0.42, 1) : Qt.hsla(accentHue, accentSat, 0.36, 1)
    readonly property color accentSoft: Qt.rgba(accentStrong.r, accentStrong.g, accentStrong.b, pick(0.28, 0.12))

    readonly property int radius: 16
    readonly property int radiusSmall: 9
    readonly property int animFast: 130
    readonly property int anim: 220
}
