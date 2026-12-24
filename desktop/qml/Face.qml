import QtQuick

// A person: the picture from the contacts, or the first letters of the name on a colour that stays the same
Item {
    id: face
    property string name
    property string source
    property color ground: Theme.bg
    implicitWidth: 40
    implicitHeight: 40

    readonly property bool named: /[^\d\s+()\/#*-]/.test(name)
    readonly property string letters: {
        if (!named)
            return ""
        const words = name.trim().split(/\s+/).filter(w => /^[^\d(+]/.test(w))
        return words.length === 0 ? "" : (words[0][0] + (words.length > 1 ? words[words.length - 1][0] : "")).toUpperCase()
    }
    readonly property string hue: {
        let sum = 0
        for (let i = 0; i < name.length; ++i)
            sum = (sum * 31 + name.charCodeAt(i)) % 9973
        return ["amber", "moss", "petrol", "blue", "violet", "rose"][sum % 6]
    }

    Picture {
        id: picture
        visible: face.source.length > 0
        anchors.fill: parent
        radius: width / 2
        ground: face.ground
        source: face.source
    }
    Rectangle {
        visible: !picture.visible
        anchors.fill: parent
        radius: width / 2
        color: face.named ? Theme.plate(face.hue) : Theme.tile
        Text {
            visible: face.letters.length > 0
            anchors.centerIn: parent
            text: face.letters
            textFormat: Text.PlainText
            color: Theme.hue(face.hue)
            font.pixelSize: Math.round(face.width * 0.36)
            font.weight: Font.DemiBold
        }
        Icon { visible: face.letters.length === 0; anchors.centerIn: parent; iconName: "person"; size: Math.round(face.width * 0.45); color: Theme.textDim }
    }
}
