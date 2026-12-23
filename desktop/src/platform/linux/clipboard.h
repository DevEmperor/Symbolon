// The clipboard of the desktop, also while no window of Symbolon is in front.
//
// Wayland only shows the clipboard to the active window. Programs like this one use the data-control protocol (KDE,
// Sway, Hyprland, COSMIC …). Everywhere else Qt's clipboard does: under X11, and under GNOME through its X11 side.
#pragma once

#include <QByteArray>
#include <QMap>
#include <QObject>
#include <QStringList>

#include <functional>
#include <memory>

namespace symbolon {

class Clipboard : public QObject {
    Q_OBJECT
public:
    using Content = QMap<QString, QByteArray>;  // by MIME type

    explicit Clipboard(QObject *parent = nullptr);
    ~Clipboard() override;

    static bool waylandOffersIt();

    QStringList formats() const;
    void set(const Content &content);
    void setText(const QString &text, bool secret = false);
    // Everything arrives at once, in the main thread. Larger contents than `limit` bytes are left out.
    void read(const QStringList &formats, std::function<void(Content)> done, qsizetype limit = 20'000'000);

    // True for what a password manager has put there.
    bool holdsSecret() const;
    static QString textFormat(const QStringList &formats);

signals:
    void changed();  // by another program

private:
    class Wayland;
    void connectAgain(int attempt = 0);

    std::unique_ptr<Wayland> m_wayland;
    bool m_own = false;
};

}  // namespace symbolon
