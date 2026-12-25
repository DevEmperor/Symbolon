// Notes that lie on this PC and on every paired phone. Each side keeps all of them, so they are there without the other one,
// and whatever was changed last wins when the two meet again.
#pragma once

#include "keptlist.h"
#include "phones.h"

#include <QHash>
#include <QJsonObject>
#include <QTimer>

namespace symbolon {

class Notes : public QObject {
    Q_OBJECT
    // Maps with id, text, hue, pinned, when and lines: pinned ones first, then the latest ones. They stay where they
    // are when something in them changes. A line is a map with text, check and done
    Q_PROPERTY(QVariantList list READ list NOTIFY changed)

public:
    Notes(Settings *settings, Phones *phones, QObject *parent = nullptr);
    ~Notes() override;

    QVariantList list() const;
    Q_INVOKABLE QString add(const QString &text, const QString &hue);  // returns its id
    Q_INVOKABLE void write(const QString &id, const QString &text);    // without a text it disappears
    Q_INVOKABLE void paint(const QString &id, const QString &hue);
    Q_INVOKABLE void pin(const QString &id, bool on);
    Q_INVOKABLE void tick(const QString &id, int line);                // a line that begins with "- [ ]"
    Q_INVOKABLE void remove(const QString &id);
    Q_INVOKABLE void restore();                                        // the one that was deleted last

signals:
    void changed();

private:
    struct Note {
        QString text;
        QString hue;
        bool pinned = false;
        bool gone = false;  // the others have to hear about it; forgotten after a while
        qint64 made = 0;
        qint64 time = 0;    // of the last change
    };

    void renew() { m_list.forget(); emit changed(); }
    static QJsonObject write(const QString &id, const Note &note);
    void change(const QString &id, const std::function<void(Note &)> &how);
    // Takes over what is newer. Returns what has changed.
    QStringList merge(const QJsonArray &notes);
    void tell(Phone *to, const QStringList &ids, const Phone *except = nullptr) const;
    void load();
    void save();
    QString file() const { return m_settings->folder() + QStringLiteral("/notes.json"); }
    QVariantList describe() const;

    Settings *const m_settings;
    Phones *const m_phones;
    QHash<QString, Note> m_notes;
    mutable KeptList m_list;
    QString m_removed;
    QTimer m_soon;
};

}  // namespace symbolon
