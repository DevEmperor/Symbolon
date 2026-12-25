// Newer versions of this program. Once a day it reads one small file from the releases at GitHub, and tells the user when there is something
// new. Nothing is installed without their word. See "Updates" in docs/PROTOCOL.md for what is in the file, and who has signed it.
#pragma once

#include "phones.h"

#include <QCryptographicHash>
#include <QFile>
#include <QNetworkAccessManager>
#include <QPointer>
#include <QTimer>

#include <optional>

class QNetworkReply;

namespace symbolon {

class Updater : public QObject {
    Q_OBJECT
    // "": nothing is going on, "looking", "loading", "ready": the next start is the new version, "failed"
    Q_PROPERTY(QString state READ state NOTIFY changed)
    Q_PROPERTY(QString version READ version NOTIFY changed)  // the newer one, or empty
    Q_PROPERTY(QStringList notes READ notes NOTIFY changed)  // what is new in it
    Q_PROPERTY(double size READ size NOTIFY changed)         // in bytes
    Q_PROPERTY(double progress READ progress NOTIFY changed)
    Q_PROPERTY(QString problem READ problem NOTIFY changed)
    Q_PROPERTY(qint64 looked READ looked NOTIFY changed)     // seconds since 1970, 0 for never
    Q_PROPERTY(bool able READ able CONSTANT)                 // it can replace itself. Otherwise there is only the page with the download

public:
    struct Release {
        QString version;
        QStringList notes;
        QString file;
        qint64 size = 0;
        QByteArray sha256;
    };
    struct Around {
        std::function<bool()> busy;  // something would be interrupted
        std::function<void()> restart;
        std::function<void()> showNews;  // what has changed in this version
    };

    Updater(const Services &services, Around around, QObject *parent = nullptr);
    ~Updater() override;

    QString state() const { return m_state; }
    QString version() const { return m_release ? m_release->version : QString(); }
    QStringList notes() const { return m_release ? m_release->notes : QStringList(); }
    double size() const { return m_release ? static_cast<double>(m_release->size) : 0; }
    double progress() const { return m_progress; }
    QString problem() const { return m_problem; }
    qint64 looked() const;
    static bool able();

    Q_INVOKABLE void look() { look(true); }
    Q_INVOKABLE void update();
    Q_INVOKABLE void cancel();
    Q_INVOKABLE void restart();  // now, whatever is going on
    Q_INVOKABLE void openPage();
    // What was new in this version and the ones before, maps with version, date and notes, the latest first. One that can be installed stands
    // above them, without a date and with `offered`.
    Q_INVOKABLE QVariantList history() const;

    // The file with the news: {"signed": text, "signature": base64}. Nothing comes out if the signature is not that of the key (PEM),
    // or if there is nothing for `system` in it.
    static std::optional<Release> read(const QByteArray &file, const QByteArray &key, const QString &system);
    static bool newer(const QString &version, const QString &than);

signals:
    void changed();

private:
    void look(bool asked);
    void set(const QString &state, const QString &problem = {});
    void tell();
    void arrived();
    void loaded();
    void restartWhenIdle();
    QNetworkReply *get(const QString &path);

    const Services &m_services;
    const Around m_around;
    QString m_source;  // the address of the releases
    QByteArray m_key;
    QNetworkAccessManager m_network;
    QTimer m_timer;
    QTimer m_idle;
    QString m_state;
    QString m_problem;
    std::optional<Release> m_release;
    double m_progress = 0;
    QPointer<QNetworkReply> m_reply;
    QFile m_file;
    QCryptographicHash m_hash{QCryptographicHash::Sha256};
};

}  // namespace symbolon
