// Tests without a desktop: typing, encryption and the even playback of movement. Run: ./build.sh test
#include "crypto.h"
#include "keymap.h"
#include "menuicon.h"
#include "playback.h"
#include "seam.h"
#include "syncedlist.h"
#include "texts.h"

#include <QAbstractItemModelTester>
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QString>
#include <QStringList>
#include <QTemporaryDir>

#include <cstdio>
#include <random>

using namespace symbolon;

namespace {
int failures = 0;

void expect(bool ok, const QString &what)
{
    if (!ok)
        ++failures;
    std::printf("%s %s\n", ok ? "  ok  " : "FAILED", qPrintable(what));
}

QString hexOf(View v) { return QString::fromLatin1(QByteArray(reinterpret_cast<const char *>(v.data()), static_cast<qsizetype>(v.size())).toHex()); }
Bytes bytesOf(const char *hex)
{
    const QByteArray b = QByteArray::fromHex(hex);
    return {b.begin(), b.end()};
}

void testMenuIcon()
{
    const QTemporaryDir home;
    const QString path = home.path() + QStringLiteral("/icons/hicolor/scalable/apps/net.devemperor.Symbolon.svg");
    const auto content = [&path] {
        QFile file(path);
        return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
    };
    expect(!setMenuIcon({}, home.path()) && !QFile::exists(home.path() + QStringLiteral("/icons")), QStringLiteral("menu icon: the installed one needs no file"));
    expect(setMenuIcon("<svg/>", home.path()) && content() == "<svg/>", QStringLiteral("menu icon: a coloured one is written"));
    expect(!setMenuIcon("<svg/>", home.path()), QStringLiteral("menu icon: the same one is not written again"));
    expect(setMenuIcon("<svg>2</svg>", home.path()) && content() == "<svg>2</svg>", QStringLiteral("menu icon: another colour takes its place"));
    expect(setMenuIcon({}, home.path()) && !QFile::exists(path), QStringLiteral("menu icon: it makes way for the installed one"));
}

// The phone is tested with the same file: both have to draw the same line.
void testSeam()
{
    QFile file(QStringLiteral(SEAM_CASES));
    expect(file.open(QIODevice::ReadOnly), "the seam cases are there");
    const QJsonArray cases = QJsonDocument::fromJson(file.readAll()).array();
    expect(cases.size() >= 6, "six seam cases");
    for (const QJsonValue value : cases) {
        const QByteArray key = value[QStringLiteral("key")].toString().toLatin1();
        const QJsonArray points = value[QStringLiteral("points")].toArray();
        const auto seam = seamOf(bytesOf(key.constData()));
        bool same = points.size() == qsizetype(seam.size());
        for (qsizetype i = 0; same && i < points.size(); ++i)
            same = std::abs(points[i][0].toDouble() - seam[i].along) < 1e-4 && std::abs(points[i][1].toDouble() - seam[i].across) < 1e-4;
        expect(same, QStringLiteral("seam of the key %1…").arg(QString::fromLatin1(key.left(12))));
    }
}

void testTyping()
{
    KeyMapper mapper;
    expect(mapper.loadNames("pc105", "de,gr,il", ",,biblicalSIL", ""), "keymap de, gr, il");
    expect(mapper.layoutCount() == 3, "three layouts");

    struct Case { const char *text; int layout; bool caps; };
    const Case cases[] = {
        {"Hallo Welt, äöüß ÄÖÜ! \"§$%&/()=?{[]}\\@€~+*#'-_.:;<>|", 0, false},
        {"„Anführung“ – und ‚einfache‘ … µ²³", 0, false},
        {"^`´ é è ê ñ É Ñ ç å", 0, false},
        {"Zeile eins\n\tZeile zwei", 0, false},
        {"Großschreibung BLEIBT richtig äÄ 123", 0, true},
        {"λόγος καὶ θεὸς ἦν", 0, false},
        {"Λόγος und Wort", 1, false},
        {"בראשית ברא", 0, false},
    };
    for (const Case &c : cases) {
        const QString text = QString::fromUtf8(c.text).normalized(QString::NormalizationForm_C);
        QString typed;
        QStringList how;
        for (const TextRun &run : mapper.plan(text.toStdU32String(), c.layout, c.caps)) {
            typed += run.layout < 0 ? QString::fromStdU32String(run.text) : QString::fromStdU32String(mapper.simulate(run.strokes, run.layout, c.caps));
            how << (run.layout < 0 ? QStringLiteral("paste „%1“").arg(QString::fromStdU32String(run.text)) : QStringLiteral("layout %1").arg(run.layout));
        }
        how.removeDuplicates();
        expect(typed == text, QStringLiteral("types \"%1\" (%2)").arg(text.simplified(), how.join(QStringLiteral(", "))));
        if (typed != text)
            std::printf("         got \"%s\"\n", qPrintable(typed));
    }
    const auto emoji = mapper.plan(U"ok 👍🏽", 0, false);
    expect(emoji.size() == 2 && emoji[1].layout == -1 && emoji[1].text == U"👍🏽", "an emoji goes through the clipboard in one piece");
    expect(mapper.shortcutKey(U'c', 1).code == 46, "Ctrl+C finds its key while the Greek layout is active");
    expect(mapper.shortcutKey(U'z', 0).code == 21, "Ctrl+Z is where the German layout has it");
}

void testCrypto()
{
    // RFC 5869, test case 1
    const Bytes okm = hkdf(Bytes(22, 0x0b), bytesOf("000102030405060708090a0b0c"), std::string("\xf0\xf1\xf2\xf3\xf4\xf5\xf6\xf7\xf8\xf9"), 42);
    expect(hexOf(okm) == QLatin1StringView("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"), "HKDF matches RFC 5869");

    const KeyPair a, b;
    const auto ab = a.agree(b.publicKey());
    const auto ba = b.agree(a.publicKey());
    expect(ab && ba && *ab == *ba, "both sides agree on the same key");
    PublicKey broken = b.publicKey();
    broken[40] ^= 1;
    expect(!a.agree(broken), "a point off the curve is refused");

    const Cipher cipher(*ab);
    const Bytes head{1, 2, 3}, plain{9, 8, 7, 6};
    Bytes sealed = cipher.seal(5, head, plain);
    expect(cipher.open(5, head, sealed) == plain, "decrypts what it encrypted");
    expect(!cipher.open(6, head, sealed), "another counter is refused");
    sealed[1] ^= 1;
    expect(!cipher.open(5, head, sealed), "a changed packet is refused");

    ReplayWindow window;
    expect(window.accept(3) && window.accept(1) && !window.accept(3) && !window.accept(1) && window.accept(200) && !window.accept(100) && window.accept(199)
               && !window.accept(0),
           "no packet counts twice");
}

// A hand moving in an arc; the packets arrive with Wi-Fi's jitter, some not at all.
void testPlayback(const char *name, double jitterMs, double lossPercent, double maxRoughness, double maxDelayMs)
{
    std::mt19937 random(7);
    std::exponential_distribution<double> jitter(1.0 / (jitterMs * 1000));
    std::uniform_real_distribution<double> chance(0, 100);
    const auto position = [](double t) { return 700 * std::sin(t * 3.1) + 120 * t; };  // px, t in s

    struct Packet { int64_t sent, arrives; double x; };
    std::vector<Packet> packets;
    for (int64_t t = 0; t < 3'000'000; t += 6'000) {
        if (chance(random) >= lossPercent)
            packets.push_back({t, t + 1'500 + static_cast<int64_t>(jitter(random)), position(static_cast<double>(t) / 1e6)});
    }
    std::ranges::sort(packets, {}, &Packet::arrives);

    Playback playback;
    const int64_t phoneClock = 987'654'321;
    size_t next = 0;
    std::vector<double> path;
    double errorSum = 0, plainRough = 0, rough = 0, lastArrived = 0;
    std::vector<double> plain;
    for (int64_t now = 0; now < 3'000'000; now += 2'000) {
        for (; next < packets.size() && packets[next].arrives <= now; ++next) {
            playback.add(packets[next].sent + phoneClock, now, {packets[next].x, 0, 0, 0, 0});
            lastArrived = packets[next].x;
        }
        path.push_back(playback.moving() ? playback.advance(now).x : playback.position().x);
        plain.push_back(lastArrived);
    }
    // roughness: how much the step from picture to picture (165 Hz, 6 ms) differs from its neighbours
    int n = 0;
    for (size_t i = 200; i + 6 < path.size(); i += 3, ++n) {
        const auto change = [i](const std::vector<double> &p) { return std::abs((p[i + 6] - p[i + 3]) - (p[i + 3] - p[i])); };
        rough += change(path);
        plainRough += change(plain);
        // how old is the position shown?
        double best = 1e9, bestDelay = 0;
        const double t = static_cast<double>(i) * 0.002;
        for (double d = 0; d < 0.06; d += 0.0005) {
            const double e = std::abs(position(t - d) - path[i]);
            if (e < best) { best = e; bestDelay = d; }
        }
        errorSum += bestDelay;
    }
    rough /= n;
    plainRough /= n;
    const double delay = errorSum / n * 1000;
    expect(rough < maxRoughness && rough < plainRough / 3 && delay < maxDelayMs,
           QStringLiteral("%1: roughness %2 px instead of %3 px, total delay %4 ms").arg(QLatin1StringView(name)).arg(rough, 0, 'f', 2).arg(plainRough, 0, 'f', 2).arg(delay, 0, 'f', 1));
    for (int64_t now = 3'000'000; now < 3'200'000; now += 2'000)
        playback.advance(now);
    expect(std::abs(playback.position().x - packets.back().x) < 1e-6 || lossPercent > 0, "  arrives exactly at the last position");
}

void testClickPlace()
{
    Playback playback;
    playback.add(1'000'000, 0, {});
    for (int i = 1; i <= 10; ++i)
        playback.add(1'000'000 + i * 6'000, i * 6'000, {i * 10.0, 0, 0, 0, 0});
    playback.advance(61'000);
    playback.jumpTo(1'000'000 + 60'000, 100, 0);
    expect(playback.position().x == 100 && !playback.moving(), "a click happens at the place where the finger was");
    playback.add(1'000'000 + 66'000, 66'000, {110, 0, 0, 0, 0});
    for (int64_t now = 66'000; now < 120'000; now += 2'000)
        playback.advance(now);
    expect(playback.position().x == 110, "and the movement continues from there");
}

void testCodes()
{
    const std::pair<const char *, const char *> messages[] = {
        {"Your code is 123456", "123456"},
        {"G-482913 is your Google verification code.", "482913"},
        {"Your WhatsApp code: 123-456. Don't share it.", "123456"},
        {"Ihre TAN lautet 7741 für die Überweisung über 1.250,00 EUR.", "7741"},
        {"Dein Bestätigungscode: 90 210 ist falsch, 903 211 ist richtig", "903211"},
        {"mTAN 550123 für Auftrag vom 24.12.2026", "550123"},
        {"Your PIN for 2026 is 4821", "4821"},
        {"See you at 1830 in room 4021", ""},
        {"Call me at +49 176 1234567 about the code", ""},
        {"Your order 48213377 has been sent", ""},
        {"Use promo code SAVE20 today", ""},
    };
    for (const auto &[message, code] : messages)
        expect(findCode(QString::fromUtf8(message)) == QLatin1String(code), QStringLiteral("code in “%1”: %2").arg(QString::fromUtf8(message), findCode(QString::fromUtf8(message))));
}

// Whatever happens to the list, a row stays with its entry.
void testSyncedList()
{
    SyncedList model;
    QAbstractItemModelTester tester(&model, QAbstractItemModelTester::FailureReportingMode::Fatal);
    std::mt19937 random(3);
    bool same = true;
    bool stays = true;
    for (int round = 0; round < 400; ++round) {
        QList<int> numbers;
        for (int i = 0; i < 12; ++i) {
            if (random() % 3)
                numbers.append(i);
        }
        if (round % 2)
            std::ranges::shuffle(numbers, random);
        QVariantList list;
        for (const int number : std::as_const(numbers))
            list.append(QVariantMap{{QStringLiteral("key"), number}, {QStringLiteral("text"), round / 5}});
        QHash<int, QPersistentModelIndex> before;
        for (int row = 0; row < model.rowCount(); ++row)
            before[model.data(model.index(row), Qt::UserRole).toMap()[QStringLiteral("key")].toInt()] = model.index(row);
        model.setList(list);
        same = same && model.list() == list;
        for (auto it = before.cbegin(); it != before.cend(); ++it)
            stays = stays && (numbers.contains(it.key()) ? it->data(Qt::UserRole).toMap()[QStringLiteral("key")].toInt() == it.key() : !it->isValid());
    }
    expect(same, "a followed list has the same entries in the same order");
    expect(stays, "and every entry keeps its row while others come and go");
    model.setList({QVariantMap{{QStringLiteral("key"), 1}}, QVariantMap{{QStringLiteral("key"), 1}}});
    expect(model.rowCount() == 2, "two entries with one key do no harm");
    model.setList({});
    expect(model.rowCount() == 0, "and it can become empty");
}
}  // namespace

int main()
{
    std::setlocale(LC_ALL, "de_DE.UTF-8");
    testSeam();
    testTyping();
    testCrypto();
    testPlayback("good Wi-Fi", 1.0, 0, 1.0, 16);
    testPlayback("busy Wi-Fi", 4.0, 2, 2.5, 28);
    testClickPlace();
    testCodes();
    testSyncedList();
    testMenuIcon();
    std::printf("%s\n", failures ? "THERE ARE FAILURES" : "all fine");
    return failures ? 1 : 0;
}
