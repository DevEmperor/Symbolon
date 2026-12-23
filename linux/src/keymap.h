// Turns text into key presses for the keyboard layouts the desktop has set up.
#pragma once

#include <cstdint>
#include <string>
#include <unordered_map>
#include <vector>

struct xkb_context;
struct xkb_keymap;

namespace symbolon {

enum StrokeMod : uint8_t {
    ModShift = 1,
    ModAltGr = 2,
};

struct Stroke {
    uint16_t code = 0;  // Linux key code
    uint8_t mods = 0;
};

struct TextRun {
    int layout = -1;              // -1: no layout has these characters, paste `text` instead
    std::vector<Stroke> strokes;
    std::u32string text;
};

class KeyMapper {
public:
    KeyMapper();
    ~KeyMapper();
    KeyMapper(const KeyMapper &) = delete;
    KeyMapper &operator=(const KeyMapper &) = delete;

    // The keymap in the text form that Wayland hands to every program.
    bool load(const std::string &keymapText);
    bool loadNames(const char *model, const char *layouts, const char *variants, const char *options);
    int layoutCount() const { return static_cast<int>(m_layouts.size()); }

    // Characters are typed with the active layout if possible, otherwise with another one of the list.
    std::vector<TextRun> plan(const std::u32string &text, int activeLayout, bool capsLock) const;

    // The key for a shortcut such as Ctrl+C, also while a Greek layout is active.
    Stroke shortcutKey(char32_t character, int activeLayout) const;

    // What the desktop would make of these strokes, for the tests.
    std::u32string simulate(const std::vector<Stroke> &strokes, int layout, bool capsLock) const;

private:
    using Table = std::unordered_map<char32_t, std::vector<Stroke>>;
    struct Layout {
        Table plain;
        Table withCapsLock;
    };

    void build();
    Table buildTable(int layout, bool capsLock) const;

    xkb_context *m_context = nullptr;
    xkb_keymap *m_keymap = nullptr;
    uint32_t m_shiftMask = 0;
    uint32_t m_altGrMask = 0;
    uint32_t m_lockMask = 0;
    std::vector<Layout> m_layouts;
};

}  // namespace symbolon
