package com.fitztv.ui.components

/** Settings groups, in order, shared by the TV and phone apps. */
enum class SettingsGroup(val label: String) {
    SOURCES("Sources"),
    PLAYBACK("Playback"),
    LOOK("Look & scores"),
    GUIDE("Guide"),
    TEAMS("My teams"),
    ALERTS("Alerts"),
    UPDATES("Updates"),
    DIAGNOSTICS("Diagnostics"),
}
