import QtQuick

// What a button of the deck looks like: a picture that the user has chosen, or one of the icons
Item {
    id: sign
    property var entry: ({})
    property int size: 24
    property color color: Theme.text
    readonly property string picture: (entry && entry.picture) ?? ""
    width: size
    height: size
    Icon { visible: !image.visible; iconName: (sign.entry && sign.entry.icon) || "command"; size: sign.size; color: sign.color }
    Image {
        id: image
        visible: sign.picture.length > 0 && status !== Image.Error
        anchors.fill: parent
        source: sign.picture.length > 0 ? commands.pictureUrl(sign.picture) : ""
        sourceSize: Qt.size(sign.size * 2, sign.size * 2)
        fillMode: Image.PreserveAspectFit
        mipmap: true
        asynchronous: true
    }
}
