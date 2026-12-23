import QtQuick

// Why a page cannot show anything: no connection, a permission that is missing on the phone, or switched off there
Empty {
    id: missing
    property string need        // as in phone.can: "sms", "files" …
    property string permission  // what it is called for the user: "to read text messages"
    readonly property var phone: app.current
    readonly property string condition: !phone.connected ? "away" : phone.can[need] ?? "yes"
    readonly property bool blocked: condition !== "yes"
    property bool asked: false
    onConditionChanged: asked = false

    visible: blocked
    title: condition === "away" ? phone.name + " is not connected" : condition === "off" ? "Switched off on the phone" : asked ? "Look at the phone" : "The phone has to allow it"
    text: condition === "away" ? "It connects by itself as soon as it is in the same Wi-Fi."
        : condition === "off" ? "You can switch it on in the settings of Symbolon on " + phone.name + "."
        : asked ? "The question is waiting there."
                : "Symbolon needs the permission " + permission + "."
    action: condition === "permission" && !asked ? "Ask on the phone" : ""
    onClicked: {
        asked = true
        phone.askFor(need)
    }
}
