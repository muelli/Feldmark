// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.parser

/** [connected]: somebody uses it now. [factoryPasskey]: everybody knows the passkey. */
data class BluetoothSettings(
    val on: Boolean,
    val connected: Boolean,
    val name: String?,
    val pairing: Boolean?,
    val factoryPasskey: Boolean,
    val paired: Int?,
)

enum class WifiLink { OFF, NOT_CONNECTED, CONNECTING, NO_ADDRESS, CONNECTED }

data class WifiSettings(val link: WifiLink, val address: String? = null)

/** The firmware of the Proxmark against the app's client. [DIFFERENT]: perhaps newer, perhaps not. */
enum class FirmwareMatch { SAME, OLDER, DIFFERENT }

/** The settings of the PM5 and its wireless module (BWM). */
object DeviceOutput {
    const val STATUS = "hw status"
    const val VERSION = "hw version"
    const val BLUETOOTH = "pm5 bwm ble status"
    const val WIFI = "pm5 bwm wifi status"
    const val WIFI_OFF = "pm5 bwm wifi off"
    const val IDLE = "pm5 bwm idle"
    const val FORGET_PAIRED = "pm5 bwm ble forget --all"
    const val MAX_NAME = 15
    private const val LOW_BATTERY = 20
    /** In °C. Lithium cells should not be charged above it. The firmware shows higher ones in red. */
    private const val HOT = 45
    private const val MAX_SSID = 32
    private const val MIN_PASSWORD = 8
    private const val MAX_PASSWORD = 63

    private const val MISMATCH = "ARM firmware does not match"

    private val TEMPERATURE = Regex("""(\d+\.\d) C\b""")
    private val SPACES = Regex(" {2,}")
    private val DATE = Regex("""\b\d{4}-\d\d-\d\d\b""")

    /** From `hw status`: level, voltage, temperature and state, or null without a battery. */
    fun battery(output: List<String>): String? = field(output, "Charge")?.replace(SPACES, ", ")

    /** The level in per cent if [battery] is nearly empty and nothing charges it. */
    fun lowBattery(battery: String?): Int? =
        battery?.takeIf { "discharging" in it }?.substringBefore(" %")?.toIntOrNull()?.takeIf { it <= LOW_BATTERY }

    /** The temperature in °C if [battery] is too hot for the charging that goes on. */
    fun hotBattery(battery: String?): Int? =
        battery?.takeIf { "discharging" !in it && "charg" in it }?.let(TEMPERATURE::find)?.groupValues?.get(1)?.toDouble()?.takeIf { it > HOT }?.toInt()

    /** The firmware of the wireless module, from `hw status`. */
    fun module(output: List<String>): String? = field(output, "Firmware")?.substringBefore(", link")

    /** The firmware of the Proxmark, from `hw version`. */
    fun firmware(output: List<String>): String? = field(output, "OS")

    /** From `hw version`. The client compares the sources. The dates tell which is older. Null without an answer. */
    fun firmwareMatch(output: List<String>): FirmwareMatch? {
        val firmware = firmware(output) ?: return null
        if (output.none { MISMATCH in it }) return FirmwareMatch.SAME
        val client = output.dropWhile { "[ Client ]" !in it }.getOrNull(1).orEmpty()
        val built = DATE.find(firmware)?.value ?: return FirmwareMatch.DIFFERENT
        val expected = DATE.find(client)?.value ?: return FirmwareMatch.DIFFERENT
        return if (built < expected) FirmwareMatch.OLDER else FirmwareMatch.DIFFERENT
    }

    fun bluetooth(output: List<String>): BluetoothSettings? {
        val state = field(output, "BLE") ?: return null
        val pairing = field(output, "Pairing")
        return BluetoothSettings(
            on = !state.startsWith("off"),
            connected = "client connected" in state,
            name = field(output, "Name"),
            pairing = pairing?.startsWith("required"),
            factoryPasskey = pairing?.contains("( default )") ?: false,
            paired = field(output, "Bonded devices")?.substringBefore(' ')?.toIntOrNull(),
        )
    }

    fun wifi(output: List<String>): WifiSettings? {
        val state = field(output, "WiFi") ?: return null
        val link = when {
            state.startsWith("off") -> WifiLink.OFF
            state.startsWith("connected") -> WifiLink.CONNECTED
            state.startsWith("associated") -> WifiLink.NO_ADDRESS
            state.startsWith("connecting") || state.startsWith("reconnecting") -> WifiLink.CONNECTING
            else -> WifiLink.NOT_CONNECTED
        }
        return WifiSettings(link, state.substringAfter(", IP ", "").ifEmpty { null })
    }

    /** Seconds until the PM5 switches itself off on battery. 0 is never, and null means that it does not say. */
    fun idle(output: List<String>): Int? = field(output, "Idle timeout")?.let {
        if (it.startsWith("off")) 0 else it.substringBefore(' ').toIntOrNull()
    }

    private fun field(output: List<String>, name: String): String? {
        val pattern = Regex("""^(?:\[.] ?)? *${Regex.escape(name)}\.{2,} +(.*\S) *$""")
        return output.firstNotNullOfOrNull { pattern.find(it.withoutColours())?.groupValues?.get(1) }
    }

    fun setIdle(seconds: Int) = if (seconds == 0) "$IDLE --off" else "$IDLE -t $seconds"

    /** Null if the module or the client cannot take the name. */
    fun setName(name: String): String? =
        if (name.isBlank() || name.length > MAX_NAME || name.any { it !in ' '..'~' }) null else quote(name)?.let { "pm5 bwm name --set $it" }

    /** Null if a network cannot have this name or password, or if the client cannot take them. Without a password: an open network. */
    fun joinWifi(ssid: String, password: String): String? {
        val size = password.encodeToByteArray().size
        if (ssid.isEmpty() || ssid.encodeToByteArray().size > MAX_SSID || size !in MIN_PASSWORD..MAX_PASSWORD && size != 0) return null
        val name = quote(ssid) ?: return null
        val secret = if (password.isEmpty()) "" else " --pwd " + (quote(password) ?: return null)
        return "pm5 bwm wifi on --ssid $name$secret"
    }

    /**
     * The client has no escapes: either kind of quote ends either kind of quoted text. Without spaces, a text
     * needs no quotes, and can have them inside. So the only text without a form is one with both.
     */
    private fun quote(text: String): String? = when {
        text.any { it.isISOControl() } -> null
        text.none { it == '"' || it == '\'' } -> "\"$text\""
        text.none { it.isWhitespace() } && text.first() != '"' && text.first() != '\'' -> text
        else -> null
    }
}
