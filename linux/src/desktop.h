// Everything that needs the desktop's help: mouse settings, keyboard layouts, clipboard, desktop functions.
#pragma once

#include <QObject>
#include <QString>
#include <QTimer>

#include <memory>
#include <string>

class QMimeData;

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

private slots:
    void layoutChanged(uint index);
    void layoutListChanged();

private:
    void configureMouse(const QString &node, int attempt = 0);
    void performAction(int action);
    void performTask(int token, int task, int number, const QString &text);
    void sendScreen();
    void loadKeymap();
    void restoreClipboard();

    Engine *m_engine;
    const bool m_dryRun;
    std::unique_ptr<QMimeData> m_savedClipboard;
    bool m_clipboardBorrowed = false;
    QTimer m_restoreTimer;
};

// The keymap the Wayland compositor uses, or an empty string.
std::string compositorKeymap();

}  // namespace symbolon
