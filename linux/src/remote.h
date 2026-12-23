// The running program on D-Bus: a second start brings up its window, and the command line hands its commands over.
#pragma once

#include <QObject>
#include <QStringList>

namespace symbolon {

class App;

class Remote : public QObject {
    Q_OBJECT
    Q_CLASSINFO("D-Bus Interface", "net.devemperor.Symbolon")
public:
    explicit Remote(App *app);

    // Asks the running program. Returns the exit code, or -1 if none is running.
    static int ask(const QStringList &arguments, const QString &phone, QString &answer);
    static QString help();

    static const QString kService;

public slots:
    void show();
    int command(const QStringList &arguments, const QString &phone, const QString &folder, QString &answer);

private:
    bool poke(const QStringList &words, bool call, QString &answer);

    App *const m_app;
};

}  // namespace symbolon
