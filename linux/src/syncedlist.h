// A model that follows a plain list. What is still in it keeps its row, so that a page does not jump to its beginning and a
// half-written answer does not disappear whenever something changes elsewhere in the list.
#pragma once

#include <QAbstractListModel>

namespace symbolon {

class SyncedList : public QAbstractListModel {
    Q_OBJECT
    // Maps. The rows show them as `modelData`.
    Q_PROPERTY(QVariantList list READ list WRITE setList NOTIFY listChanged)
    // What tells one entry from another
    Q_PROPERTY(QString key MEMBER m_key FINAL)

public:
    using QAbstractListModel::QAbstractListModel;

    QVariantList list() const { return m_rows; }
    void setList(const QVariantList &list);

    int rowCount(const QModelIndex &parent = {}) const override { return parent.isValid() ? 0 : static_cast<int>(m_rows.size()); }
    QVariant data(const QModelIndex &index, int role) const override { return role == Qt::UserRole ? m_rows.value(index.row()) : QVariant(); }
    QHash<int, QByteArray> roleNames() const override { return {{Qt::UserRole, "modelData"}}; }

signals:
    void listChanged();

private:
    QString keyOf(const QVariant &entry) const { return entry.toMap().value(m_key).toString(); }

    QString m_key = QStringLiteral("key");
    QVariantList m_rows;
};

}  // namespace symbolon
