import QtQuick
import QtQuick.Controls.Basic

// What a right click in a text offers. Several texts can share one: it belongs to the one that was clicked.
PopupMenu {
    id: menu
    readonly property var editor: parent
    readonly property bool fixed: editor?.readOnly ?? true
    readonly property bool marked: (editor?.selectedText ?? "").length > 0
    readonly property bool filled: (editor?.length ?? 0) > 0

    PopupItem { visible: !menu.fixed; text: "Undo"; iconName: "undo"; enabled: menu.editor?.canUndo ?? false; onTriggered: menu.editor.undo() }
    PopupItem { visible: !menu.fixed; text: "Redo"; iconName: "redo"; enabled: menu.editor?.canRedo ?? false; onTriggered: menu.editor.redo() }
    PopupItem { visible: !menu.fixed; text: "Cut"; iconName: "cut"; enabled: menu.marked; onTriggered: menu.editor.cut() }
    PopupItem {
        // a text that can only be read is copied as a whole if nothing in it is marked
        text: "Copy"
        iconName: "copy"
        enabled: menu.marked || (menu.fixed && menu.filled)
        onTriggered: {
            const whole = !menu.marked
            if (whole)
                menu.editor.selectAll()
            menu.editor.copy()
            if (whole)
                menu.editor.deselect()
        }
    }
    PopupItem { visible: !menu.fixed; text: "Paste"; iconName: "clipboard"; enabled: menu.editor?.canPaste ?? false; onTriggered: menu.editor.paste() }
    PopupItem { text: "Select all"; iconName: "select"; enabled: menu.filled; onTriggered: menu.editor.selectAll() }
}
