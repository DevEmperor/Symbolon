import QtQuick

// A picture with round corners. They are painted over in the colour of what lies below, which works everywhere and costs
// nothing; `ground` has to be that colour.
Item {
    id: picture
    property alias source: image.source
    property alias fillMode: image.fillMode
    property alias status: image.status
    property alias cache: image.cache
    property real radius: Theme.radiusSmall
    property color ground: Theme.card
    property color placeholder: Theme.tile
    readonly property bool ready: image.status === Image.Ready

    Rectangle {
        anchors.fill: parent
        radius: picture.radius
        color: picture.placeholder
    }
    Image {
        id: image
        anchors.fill: parent
        // twice the size, for sharp screens, and in steps, so that it is not fetched again for every pixel
        sourceSize: Qt.size(Math.ceil(picture.width / 64) * 128, Math.ceil(picture.height / 64) * 128)
        fillMode: Image.PreserveAspectCrop
        asynchronous: true
        clip: true
        opacity: status === Image.Ready ? 1 : 0
        Behavior on opacity { NumberAnimation { duration: Theme.animFast } }
    }
    Rectangle {
        visible: image.status === Image.Ready && picture.radius > 0
        readonly property real thick: Math.ceil(picture.radius * 0.45) + 1
        anchors { fill: parent; margins: -thick }
        radius: picture.radius + thick
        color: "transparent"
        border { width: thick; color: picture.ground }
    }
}
