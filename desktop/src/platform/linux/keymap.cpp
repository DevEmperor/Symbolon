#include "keymap.h"

#include <clocale>
#include <cstdlib>

#include <linux/input-event-codes.h>
#include <xkbcommon/xkbcommon-compose.h>
#include <xkbcommon/xkbcommon.h>

namespace symbolon {

namespace {
constexpr int kEvdevOffset = 8;

// The letters, digits and signs; not the keypad, whose meaning depends on Num Lock.
std::vector<uint16_t> typingKeys()
{
    std::vector<uint16_t> keys;
    const auto range = [&keys](uint16_t from, uint16_t to) {
        for (uint16_t k = from; k <= to; ++k)
            keys.push_back(k);
    };
    range(KEY_1, KEY_EQUAL);
    range(KEY_Q, KEY_RIGHTBRACE);
    range(KEY_A, KEY_GRAVE);
    range(KEY_BACKSLASH, KEY_SLASH);
    keys.push_back(KEY_102ND);
    keys.push_back(KEY_SPACE);
    return keys;
}

xkb_compose_table *composeTable(xkb_context *context)
{
    const char *locale = std::setlocale(LC_CTYPE, nullptr);
    if (!locale || !*locale || std::string(locale) == "C")
        locale = "en_US.UTF-8";
    return xkb_compose_table_new_from_locale(context, locale, XKB_COMPOSE_COMPILE_NO_FLAGS);
}

std::u32string decode(const char *utf8)
{
    std::u32string out;
    const auto *p = reinterpret_cast<const unsigned char *>(utf8);
    while (*p) {
        const int extra = *p < 0x80 ? 0 : *p < 0xe0 ? 1 : *p < 0xf0 ? 2 : 3;
        char32_t c = extra == 0 ? *p : *p & (0x3f >> extra);
        ++p;
        for (int i = 0; i < extra && *p; ++i, ++p)
            c = c << 6 | (*p & 0x3f);
        out.push_back(c);
    }
    return out;
}
}  // namespace

KeyMapper::KeyMapper() : m_context(xkb_context_new(XKB_CONTEXT_NO_FLAGS)) {}

KeyMapper::~KeyMapper()
{
    xkb_keymap_unref(m_keymap);
    xkb_context_unref(m_context);
}

bool KeyMapper::load(const std::string &keymapText)
{
    xkb_keymap *keymap = xkb_keymap_new_from_string(m_context, keymapText.c_str(), XKB_KEYMAP_FORMAT_TEXT_V1, XKB_KEYMAP_COMPILE_NO_FLAGS);
    if (!keymap)
        return false;
    xkb_keymap_unref(m_keymap);
    m_keymap = keymap;
    build();
    return true;
}

bool KeyMapper::loadNames(const char *model, const char *layouts, const char *variants, const char *options)
{
    const xkb_rule_names names{nullptr, model, layouts, variants, options};
    xkb_keymap *keymap = xkb_keymap_new_from_names(m_context, &names, XKB_KEYMAP_COMPILE_NO_FLAGS);
    if (!keymap)
        return false;
    xkb_keymap_unref(m_keymap);
    m_keymap = keymap;
    build();
    return true;
}

void KeyMapper::build()
{
    const auto mask = [this](const char *name) -> uint32_t {
        const xkb_mod_index_t index = xkb_keymap_mod_get_index(m_keymap, name);
        return index == XKB_MOD_INVALID ? 0 : 1u << index;
    };
    m_shiftMask = mask(XKB_MOD_NAME_SHIFT);
    m_lockMask = mask(XKB_MOD_NAME_CAPS);

    // What the right Alt key does is asked, not assumed.
    xkb_state *state = xkb_state_new(m_keymap);
    xkb_state_update_key(state, KEY_RIGHTALT + kEvdevOffset, XKB_KEY_DOWN);
    m_altGrMask = xkb_state_serialize_mods(state, XKB_STATE_MODS_DEPRESSED);
    if (xkb_state_key_get_one_sym(state, KEY_RIGHTALT + kEvdevOffset) == XKB_KEY_Alt_R)
        m_altGrMask = 0;
    xkb_state_unref(state);

    m_layouts.clear();
    const int count = static_cast<int>(xkb_keymap_num_layouts(m_keymap));
    for (int layout = 0; layout < count; ++layout)
        m_layouts.push_back({buildTable(layout, false), buildTable(layout, true)});
}

KeyMapper::Table KeyMapper::buildTable(int layout, bool capsLock) const
{
    Table table;
    std::unordered_map<xkb_keysym_t, Stroke> bySymbol;
    xkb_state *state = xkb_state_new(m_keymap);
    // fewest modifiers first, so that the simplest way to type a character wins
    for (const uint8_t mods : {0, +ModShift, +ModAltGr, ModShift | ModAltGr}) {
        if ((mods & ModAltGr) && !m_altGrMask)
            continue;
        const uint32_t depressed = (mods & ModShift ? m_shiftMask : 0) | (mods & ModAltGr ? m_altGrMask : 0);
        xkb_state_update_mask(state, depressed, 0, capsLock ? m_lockMask : 0, 0, 0, static_cast<xkb_layout_index_t>(layout));
        for (const uint16_t key : typingKeys()) {
            const xkb_keysym_t symbol = xkb_state_key_get_one_sym(state, key + kEvdevOffset);
            if (symbol == XKB_KEY_NoSymbol)
                continue;
            bySymbol.try_emplace(symbol, Stroke{key, mods});
            if (const uint32_t character = xkb_keysym_to_utf32(symbol))
                table.try_emplace(character, std::vector<Stroke>{{key, mods}});
        }
    }
    xkb_state_unref(state);

    // Accents: every two- or three-key sequence of the system's compose table whose keys this layout has.
    if (xkb_compose_table *compose = composeTable(m_context)) {
        xkb_compose_table_iterator *it = xkb_compose_table_iterator_new(compose);
        Table longer;
        while (xkb_compose_table_entry *entry = xkb_compose_table_iterator_next(it)) {
            size_t length = 0;
            const xkb_keysym_t *sequence = xkb_compose_table_entry_sequence(entry, &length);
            if (length < 2 || length > 3)
                continue;
            const std::u32string result = decode(xkb_compose_table_entry_utf8(entry));
            if (result.size() != 1 || table.contains(result[0]))
                continue;
            std::vector<Stroke> strokes;
            for (size_t i = 0; i < length; ++i) {
                const auto found = bySymbol.find(sequence[i]);
                if (found == bySymbol.end())
                    break;
                strokes.push_back(found->second);
            }
            if (strokes.size() != length)
                continue;
            auto &known = longer[result[0]];
            if (known.empty() || known.size() > strokes.size())
                known = std::move(strokes);
        }
        xkb_compose_table_iterator_free(it);
        xkb_compose_table_unref(compose);
        table.merge(longer);
    }

    table[U'\n'] = {{KEY_ENTER, 0}};
    table[U'\t'] = {{KEY_TAB, 0}};
    return table;
}

std::vector<TextRun> KeyMapper::plan(const std::u32string &text, int activeLayout, bool capsLock) const
{
    std::vector<TextRun> runs;
    const auto tableOf = [this, capsLock](int layout) -> const Table & {
        return capsLock ? m_layouts[layout].withCapsLock : m_layouts[layout].plain;
    };
    for (const char32_t character : text) {
        if (character == U'\r')
            continue;
        // the active layout, then the one just used, then all others
        std::vector<int> order;
        if (activeLayout >= 0 && activeLayout < layoutCount())
            order.push_back(activeLayout);
        if (!runs.empty() && runs.back().layout >= 0)
            order.push_back(runs.back().layout);
        for (int i = 0; i < layoutCount(); ++i)
            order.push_back(i);

        int layout = -1;
        const std::vector<Stroke> *strokes = nullptr;
        for (const int candidate : order) {
            const Table &table = tableOf(candidate);
            if (const auto found = table.find(character); found != table.end()) {
                layout = candidate;
                strokes = &found->second;
                break;
            }
        }
        // a space between Greek words is typed without going back to the first layout
        if (!runs.empty() && runs.back().layout >= 0 && runs.back().layout != layout && character == U' ') {
            layout = runs.back().layout;
            const Table &table = tableOf(layout);
            if (const auto found = table.find(character); found != table.end())
                strokes = &found->second;
        }
        if (runs.empty() || runs.back().layout != layout)
            runs.push_back({layout, {}, {}});
        TextRun &run = runs.back();
        run.text.push_back(character);
        if (strokes)
            run.strokes.insert(run.strokes.end(), strokes->begin(), strokes->end());
    }
    return runs;
}

Stroke KeyMapper::shortcutKey(char32_t character, int activeLayout) const
{
    std::vector<int> order;
    if (activeLayout >= 0 && activeLayout < layoutCount())
        order.push_back(activeLayout);
    for (int i = 0; i < layoutCount(); ++i)
        order.push_back(i);
    for (const int layout : order) {
        const auto found = m_layouts[layout].plain.find(character);
        if (found != m_layouts[layout].plain.end() && found->second.size() == 1)
            return found->second[0];
    }
    return {};
}

std::u32string KeyMapper::simulate(const std::vector<Stroke> &strokes, int layout, bool capsLock) const
{
    std::u32string out;
    xkb_state *state = xkb_state_new(m_keymap);
    xkb_compose_table *table = composeTable(m_context);
    xkb_compose_state *compose = xkb_compose_state_new(table, XKB_COMPOSE_STATE_NO_FLAGS);
    for (const Stroke &stroke : strokes) {
        const uint32_t depressed = (stroke.mods & ModShift ? m_shiftMask : 0) | (stroke.mods & ModAltGr ? m_altGrMask : 0);
        xkb_state_update_mask(state, depressed, 0, capsLock ? m_lockMask : 0, 0, 0, static_cast<xkb_layout_index_t>(layout));
        const xkb_keysym_t symbol = xkb_state_key_get_one_sym(state, stroke.code + kEvdevOffset);
        xkb_compose_state_feed(compose, symbol);
        switch (xkb_compose_state_get_status(compose)) {
        case XKB_COMPOSE_COMPOSED: {
            char buffer[32] = {};
            xkb_compose_state_get_utf8(compose, buffer, sizeof buffer);
            out += decode(buffer);
            xkb_compose_state_reset(compose);
            break;
        }
        case XKB_COMPOSE_NOTHING:
            if (symbol == XKB_KEY_Return)
                out.push_back(U'\n');
            else if (symbol == XKB_KEY_Tab)
                out.push_back(U'\t');
            else if (const uint32_t character = xkb_keysym_to_utf32(symbol))
                out.push_back(character);
            break;
        case XKB_COMPOSE_CANCELLED:
            xkb_compose_state_reset(compose);
            break;
        case XKB_COMPOSE_COMPOSING:
            break;
        }
    }
    xkb_compose_state_unref(compose);
    xkb_compose_table_unref(table);
    xkb_state_unref(state);
    return out;
}

}  // namespace symbolon
