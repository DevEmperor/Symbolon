#pragma once

#include <QFileDialog>
#include <QGuiApplication>
#include <QWindow>

namespace symbolon {

// Opens a dialog that stays in front of the window it was asked for in. Without that, one click beside it would hide it.
inline void openDialog(QFileDialog *dialog)
{
    QWindow *window = QGuiApplication::focusWindow();
    if (window && window->type() == Qt::Window) {
        dialog->winId();  // it has no window of its own before
        dialog->windowHandle()->setTransientParent(window);
    }
    dialog->open();
}

}  // namespace symbolon
