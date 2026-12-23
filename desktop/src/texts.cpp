#include "texts.h"

#include <QCoreApplication>
#include <QDateTime>
#include <QLocale>
#include <QRegularExpression>

namespace symbolon {

QString timeText(qint64 milliseconds)
{
    const QDateTime time = QDateTime::fromMSecsSinceEpoch(milliseconds);
    const QDate today = QDate::currentDate();
    if (time.date() == today)
        return QLocale().toString(time.time(), QLocale::ShortFormat);
    if (time.date() == today.addDays(-1))
        return QCoreApplication::translate("Time", "Yesterday");
    return QLocale(QLocale::English).toString(time.date(), time.date().year() == today.year() ? QStringLiteral("d MMMM") : QStringLiteral("d MMMM yyyy"));
}

QString dataUrl(const QByteArray &picture)
{
    if (picture.isEmpty())
        return {};
    const QLatin1String kind(picture.startsWith("\x89PNG") ? "png" : "jpeg");
    return QStringLiteral("data:image/%1;base64,%2").arg(kind, QString::fromLatin1(picture.toBase64()));
}

QString findCode(const QString &text)
{
    // only where the message says that it is about a code; other numbers are amounts, dates and streets
    static const QRegularExpression about(QStringLiteral("\\b(\\w*code|pin|(m|sms|push|photo|chip)?-?tan|otp|one-time|kennwort|einmal\\w*|verif\\w*|bestätigungs\\w*|sicherheits\\w*|freigabe\\w*)\\b"),
                                          QRegularExpression::CaseInsensitiveOption | QRegularExpression::UseUnicodePropertiesOption);
    if (!about.match(text).hasMatch())
        return {};
    // and not the end of a phone number
    static const QRegularExpression number(QStringLiteral("(?<![\\w.,:/+-])(?<!\\d )(?:[A-Z]{1,3}-)?(\\d{3}[ -]\\d{3}|\\d{4,8})(?![\\w:/-]|[.,]\\d)"));
    for (auto found = number.globalMatch(text); found.hasNext();) {
        QString code = found.next().captured(1);
        code.remove(u' ').remove(u'-');
        // a year is not a code
        if (code.size() == 4 && (code.startsWith(QLatin1String("19")) || code.startsWith(QLatin1String("20"))) && found.hasNext())
            continue;
        return code;
    }
    return {};
}

}  // namespace symbolon
