package dev.guber.relay

fun useDarkTheme(setting: String, systemDark: Boolean) = when (setting) {
    "dark" -> true
    "light" -> false
    else -> systemDark
}
