// Everything that needs the desktop's help: mouse settings, keyboard layouts, clipboard, desktop functions.
#pragma once

#include "clipboard.h"

#include <QObject>
#include <QString>
#include <QTimer>

#include <memory>
#include <string>

namespace symbolon {

class Engine;

class Desktop : public QObject {
    Q_OBJECT
public:
    // With dryRun, tests see in the log what would have happened; the real desktop stays as it is.
    Desktop(Engine *engine, bool dryRun, QObject *parent = nullptr);
    ~Desktop() override;

    // Reads layouts and screen size and keeps the engine up to date from then on.
    void begin();

    Clipboard *clipboard() const { return m_clipboard.get(); }
    void copyText(const QString &text);
    // While text is being pasted, the clipboard holds something that is nobody's business.
    bool clipboardBorrowed() const { return m_borrowed; }
    void performAction(int action);

private slots:
    void layoutChanged(uint index);
    void layoutListChanged();

private:
    void configureMouse(const QString &node, int attempt = 0);
    void performTask(int token, int task, int number, const QString &text);
    void sendScreen();
    void loadKeymap();
    void restoreClipboard();

    Engine *m_engine;
    const bool m_dryRun;
    std::unique_ptr<Clipboard> m_clipboard;
    Clipboard::Content m_saved;
    bool m_borrowed = false;
    int m_pasting = 0;  // the task that is waiting for the old content
    QTimer m_restoreTimer;
};

// The keymap the Wayland compositor uses, or an empty string.
std::string compositorKeymap();

}  // namespace symbolon
