import QtQuick
import org.kde.layershell as LayerShell

// The same where only the desktop may place windows (Wayland): it lies in the corner next to the tray
PanelWindow {
    flags: Qt.FramelessWindowHint
    LayerShell.Window.scope: "symbolon-panel"
    LayerShell.Window.layer: LayerShell.Window.LayerTop
    LayerShell.Window.anchors: LayerShell.Window.AnchorRight | (app.trayAtTop ? LayerShell.Window.AnchorTop : LayerShell.Window.AnchorBottom)
    LayerShell.Window.margins.right: 10
    LayerShell.Window.margins.top: 10
    LayerShell.Window.margins.bottom: 10
    LayerShell.Window.keyboardInteractivity: LayerShell.Window.KeyboardInteractivityOnDemand
    LayerShell.Window.wantsToBeOnActiveScreen: true
}
