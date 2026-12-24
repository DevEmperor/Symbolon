import QtQuick

// Which SIM card of the phone writes or calls. Only there if it has more than one
Choice {
    id: sims
    property var phone
    readonly property var cards: phone ? phone.sims.sims ?? [] : []
    visible: cards.length > 1
    height: visible ? implicitHeight : 0
    cell: Math.min(150, (parent.width - spacing * (cards.length - 1)) / Math.max(1, cards.length))
    options: cards.length > 1 ? cards.map(card => ({ id: card.id, text: card.name })) : []
}
