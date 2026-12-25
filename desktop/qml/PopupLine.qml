import QtQuick
import QtQuick.Controls.Basic

// A fine line between the parts of a menu
MenuSeparator {
    topPadding: 5
    bottomPadding: 5
    leftPadding: 10
    rightPadding: 10
    height: visible ? implicitHeight : 0
    contentItem: Rectangle { implicitHeight: 1; color: Theme.border }
}
