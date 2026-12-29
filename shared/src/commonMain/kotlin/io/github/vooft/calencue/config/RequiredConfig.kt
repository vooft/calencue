package io.github.vooft.calencue.config

/**
 * Build-time configuration the current platform cannot work without.
 *
 * @property missingKeys `local.properties` keys that are required on this platform but blank.
 */
data class RequiredConfig(val missingKeys: List<String>) {
    val isComplete: Boolean get() = missingKeys.isEmpty()

    companion object {
        const val KEY_DESKTOP_CLIENT_ID = "calencue.google.desktop.clientId"
        const val KEY_DESKTOP_CLIENT_SECRET = "calencue.google.desktop.clientSecret"
        const val KEY_IOS_CLIENT_ID = "calencue.google.ios.clientId"
        const val KEY_WEB_CLIENT_ID = "calencue.google.web.clientId"

        /** Builds a [RequiredConfig] from pairs of key name to configured value. */
        fun of(vararg entries: Pair<String, String>): RequiredConfig =
            RequiredConfig(entries.filter { it.second.isBlank() }.map { it.first })
    }
}
