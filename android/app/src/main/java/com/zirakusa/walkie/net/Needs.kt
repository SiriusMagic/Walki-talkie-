package com.zirakusa.walkie.net

/**
 * The runtime permissions the radio needs on each Android version (Nearby Connections' own list), plus the
 * microphone for push-to-talk and the notification that keeps the radio listening. Pure: tested on the JVM.
 */
object Needs {
    const val MIC = "android.permission.RECORD_AUDIO"
    const val NOTIFY = "android.permission.POST_NOTIFICATIONS"
    private const val FINE = "android.permission.ACCESS_FINE_LOCATION"
    private val BLUETOOTH = listOf("android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_ADVERTISE",
        "android.permission.BLUETOOTH_CONNECT")
    private const val WIFI = "android.permission.NEARBY_WIFI_DEVICES"

    /** Without these the radio cannot find anyone. */
    fun radio(sdk: Int): List<String> = when {
        sdk >= 33 -> BLUETOOTH + WIFI
        sdk >= 31 -> BLUETOOTH + FINE
        else -> listOf(FINE)
    }

    /** Everything the app asks for on the permissions screen. */
    fun all(sdk: Int): List<String> = radio(sdk) + MIC + (if (sdk >= 33) listOf(NOTIFY) else emptyList())
}
