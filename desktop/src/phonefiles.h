// Folders of the phone in the window.
#pragma once

#include "phonedisk.h"
#include "phones.h"

#include <QQuickAsyncImageProvider>
#include <QThreadPool>
#include <QUrl>

namespace symbolon {

class DavServer;
class Transfer;

class PhoneFiles : public Feature {
    Q_OBJECT
    // Maps with name, path, free and total: the storage of the phone and its memory cards
    Q_PROPERTY(QVariantList places READ places NOTIFY placesChanged)
    Q_PROPERTY(QString path READ path NOTIFY changed)
    // Maps with name, path, folder, size, time and thumb
    Q_PROPERTY(QVariantList entries READ entries NOTIFY changed)
    // The folders above and this one, maps with name and path
    Q_PROPERTY(QVariantList trail READ trail NOTIFY changed)
    Q_PROPERTY(bool loading READ loading NOTIFY loadingChanged)
    Q_PROPERTY(QString error READ error NOTIFY changed)

public:
    explicit PhoneFiles(Phone *phone);
    ~PhoneFiles() override;

    QVariantList places() const { return m_places; }
    QString path() const { return m_path; }
    QVariantList entries() const { return m_entries; }
    QVariantList trail() const;
    bool loading() const { return m_loading > 0; }
    QString error() const { return m_error; }

    // The page is there: shows where it was the last time, or the storage of the phone.
    Q_INVOKABLE void begin();
    Q_INVOKABLE void open(const QString &path);
    Q_INVOKABLE void refresh();
    Q_INVOKABLE void newFolder(const QString &name);
    Q_INVOKABLE void rename(const QString &path, const QString &name);
    Q_INVOKABLE void remove(const QStringList &paths);
    // Saves files and folders on this PC, like something the phone has sent.
    Q_INVOKABLE void fetch(const QStringList &paths);
    // The same, after a question for the folder.
    Q_INVOKABLE void fetchTo(const QStringList &paths);
    Transfer *fetchInto(const QStringList &paths, const QString &folder);
    // Opens a copy with the program for it.
    Q_INVOKABLE void openFile(const QString &path);
    // A video or music begins at once, while the player still fetches the rest. Anything else is opened as above.
    Q_INVOKABLE void play(const QString &path);
    // Fetches a copy that is thrown away after a day, and hands over where it lies.
    void borrow(const QString &path, std::function<void(const QString &)> done);
    Q_INVOKABLE void chooseUpload();
    Q_INVOKABLE void upload(const QList<QUrl> &urls);
    // The folder that is shown, in the file manager of the desktop.
    Q_INVOKABLE void showInFileManager();

    // Where a WebDAV server on this PC offers it. `path` begins with the name of a storage, empty means all of them.
    QUrl serve(const QString &path);

    void disconnected() override;

    // For the pictures in the window, from any thread. Large ones have a connection of their own, so that the small ones do not
    // wait for them.
    static std::shared_ptr<PhoneDisk> thumbDisk(const QString &phone, bool large);
    // The address of such a picture
    static QString thumb(const QString &phone, const QString &path);

signals:
    void changed();
    void placesChanged();
    void loadingChanged();

private:
    void show(const QString &path);
    void change(const QJsonObject &question);
    Transfer *get(const QStringList &paths, const QString &folder, bool borrowed);
    void uploadInto(const QList<QUrl> &urls, const QString &folder);
    void work(std::function<void()> task);

    QVariantList m_places;
    QString m_path;
    QVariantList m_entries;
    QString m_error;
    int m_loading = 0;
    int m_shown = 0;  // counts the folders that were opened; an answer that comes too late is thrown away
    std::shared_ptr<PhoneDisk> m_disk;
    std::shared_ptr<PhoneDisk> m_thumbs;
    std::shared_ptr<PhoneDisk> m_pictures;
    QThreadPool m_pool;          // one after the other
    QThreadPool m_transferPool;
    std::unique_ptr<DavServer> m_dav;
};

// "image://phone/<id of the phone>/<path>" shows the small picture of a file.
class ThumbProvider : public QQuickAsyncImageProvider {
public:
    ThumbProvider();
    ~ThumbProvider() override;
    QQuickImageResponse *requestImageResponse(const QString &id, const QSize &size) override;

private:
    QThreadPool m_pool;
    QThreadPool m_largePool;
};

}  // namespace symbolon
