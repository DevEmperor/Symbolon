import QtQuick

// Where a page without a title goes under the buttons of the window, it fades out instead of being cut off
Rectangle {
    property Flickable page
    anchors { left: page.left; right: page.right; top: page.top }
    height: 18
    opacity: Math.min(1, Math.max(0, page.contentY / 24))
    visible: opacity > 0
    gradient: Gradient {
        GradientStop { position: 0; color: Theme.bg }
        GradientStop { position: 1; color: Qt.alpha(Theme.bg, 0) }
    }
}
