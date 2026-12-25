pragma Singleton
import QtQuick

// The pages of the window, in the order in which they stand in the sidebar. `home` and the settings are always there
QtObject {
    readonly property var groups: [
        [
            { page: "overview", text: "Home", icon: "home", fixed: true }, { page: "notifications", text: "Notifications", icon: "bell" },
            { page: "messages", text: "Messages", icon: "message" }, { page: "calls", text: "Calls", icon: "call" }
        ],
        [
            { page: "photos", text: "Photos", icon: "photos" }, { page: "files", text: "Files", icon: "folder" }, { page: "clipboard", text: "Clipboard", icon: "clipboard" },
            { page: "notes", text: "Notes", icon: "note" }, { page: "share", text: "Share", icon: "qr" }
        ],
        [{ page: "control", text: "Screen", icon: "phone" }, { page: "apps", text: "Apps", icon: "grid" }, { page: "camera", text: "Camera", icon: "webcam" }],
        [{ page: "commands", text: "Deck", icon: "deck" }, { page: "commands/rules", text: "Rules", icon: "wand" }]
    ]
    readonly property var all: groups.reduce((list, group) => list.concat(group), [])
    // without what somebody does not want to see
    readonly property var shown: groups.map(group => group.filter(place => settings.hiddenPages.indexOf(place.page) < 0)).filter(group => group.length > 0)

    // Whether this entry stands for the page that is open
    function active(page) { return app.page === page || app.page.split("/")[0] === page && !all.some(place => place.page === app.page) }
}
