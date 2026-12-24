// The running program on D-Bus: a second start brings up its window, and the command line hands its commands over.
#pragma once

#include <QObject>
#include <QStringList>
#include <QVariantMap>

namespace symbolon {

class App;
class Phone;

class Remote : public QObject {
    Q_OBJECT
    Q_CLASSINFO("D-Bus Interface", "net.devemperor.Symbolon")
public:
    explicit Remote(App *app);

    // Asks the running program. Returns the exit code, or -1 if none is running.
    static int ask(const QStringList &arguments, const QString &phone, QString &answer);
    static QString help();
    // Runs a command in this terminal and tells the phone how it has ended. Returns its exit code.
    static int run(const QStringList &command);

    static const QString kService;

public slots:
    void show();
    int command(const QStringList &arguments, const QString &phone, const QString &folder, QString &answer);
    // For the plugins in desktop/kde. The phones are called what they are called in symbolon://NAME/.
    QVariantMap connectedPhones();
    void storage(const QString &phone, QString &address, QString &name, QString &problem);

private:
    Phone *find(const QString &nameOrHost) const;
    bool poke(const QStringList &words, bool call, QString &answer);

    App *const m_app;
};

}  // namespace symbolon
