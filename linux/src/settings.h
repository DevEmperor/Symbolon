// What can be switched on and off, kept in ~/.config/symbolon/settings.json. QML reads and writes the same values.
#pragma once

#include <QQmlPropertyMap>
#include <QString>

namespace symbolon {

class Settings : public QQmlPropertyMap {
    Q_OBJECT
public:
    explicit Settings(const QString &path, QObject *parent = nullptr);

    bool on(const char *key) const { return value(QLatin1StringView(key)).toBool(); }
    QString text(const char *key) const { return value(QLatin1StringView(key)).toString(); }
    QStringList list(const char *key) const { return value(QLatin1StringView(key)).toStringList(); }
    Q_INVOKABLE void set(const QString &key, const QVariant &value);
    // Adds or removes one entry of a list, for example a muted app.
    Q_INVOKABLE void setListed(const QString &key, const QString &entry, bool listed);

    QString downloadFolder() const;
    QString folder() const;  // where settings.json lies

signals:
    void changed(const QString &key);

private:
    void save() const;
    const QString m_path;
};

}  // namespace symbolon
