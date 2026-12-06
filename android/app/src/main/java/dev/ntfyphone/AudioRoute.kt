package dev.ntfyphone

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

/** One entry in the call-audio menu. */
data class AudioChoice(val route: String, val label: String)

/**
 * Picks where a call is played: the earpiece, the loudspeaker, Bluetooth or
 * wired earphones.
 *
 * Android 12+ exposes the real list of communication devices, so each is
 * selected by identity. Older releases only have the speaker flag and SCO, which
 * is why they get a smaller best-effort menu.
 */
object AudioRoute {
    const val EARPIECE = "earpiece"
    const val SPEAKER = "speaker"
    const val BLUETOOTH = "bluetooth"
    const val WIRED = "wired"

    private val BLUETOOTH_TYPES = intArrayOf(
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER,
        AudioDeviceInfo.TYPE_HEARING_AID
    )

    private val WIRED_TYPES = intArrayOf(
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_ACCESSORY
    )

    private fun am(c: Context) = c.getSystemService(AudioManager::class.java)

    /** Real communication devices on Android 12+, empty on older releases. */
    private fun devices(c: Context): List<AudioDeviceInfo> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return emptyList()
        return runCatching { am(c)?.availableCommunicationDevices }.getOrNull().orEmpty()
    }

    private fun productName(device: AudioDeviceInfo, fallback: String): String {
        val name = runCatching { device.productName?.toString() }.getOrNull()
        return name?.takeIf { it.isNotBlank() && it != "null" } ?: fallback
    }

    private fun bluetoothName(c: Context): String? =
        devices(c).firstOrNull { it.type in BLUETOOTH_TYPES }
            ?.let { productName(it, "Bluetooth") }

    private fun wiredName(c: Context): String? =
        devices(c).firstOrNull { it.type in WIRED_TYPES }
            ?.let { productName(it, "Earphones") }

    /** Bluetooth headset connected (any profile) on releases before Android 12. */
    private fun legacyBluetooth(c: Context): Boolean = try {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        adapter != null && adapter.isEnabled &&
            (adapter.getProfileConnectionState(BluetoothProfile.HEADSET) ==
                BluetoothProfile.STATE_CONNECTED ||
                adapter.getProfileConnectionState(BluetoothProfile.A2DP) ==
                BluetoothProfile.STATE_CONNECTED)
    } catch (_: SecurityException) {
        false
    } catch (_: Exception) {
        false
    }

    private fun legacyWired(c: Context): Boolean = try {
        @Suppress("DEPRECATION")
        am(c)?.isWiredHeadsetOn == true
    } catch (_: Exception) {
        false
    }

    fun hasBluetooth(c: Context): Boolean =
        devices(c).any { it.type in BLUETOOTH_TYPES } || legacyBluetooth(c)

    fun hasExternal(c: Context): Boolean =
        devices(c).any { it.type in BLUETOOTH_TYPES || it.type in WIRED_TYPES } ||
            legacyBluetooth(c) || legacyWired(c)

    /** Every route worth offering. Two entries means only phone audio is present. */
    fun choices(c: Context): List<AudioChoice> {
        val choices = mutableListOf(
            AudioChoice(EARPIECE, "Phone earpiece"),
            AudioChoice(SPEAKER, "Loudspeaker")
        )
        if (hasBluetooth(c)) {
            val name = bluetoothName(c)
            choices.add(AudioChoice(BLUETOOTH, name ?: "Bluetooth device"))
        }
        if (devices(c).any { it.type in WIRED_TYPES } || legacyWired(c)) {
            val name = wiredName(c)
            choices.add(AudioChoice(WIRED, name ?: "Wired earphones"))
        }
        return choices
    }

    fun label(c: Context, route: String): String = when (route) {
        SPEAKER -> "Loudspeaker"
        BLUETOOTH -> bluetoothName(c) ?: "Bluetooth"
        WIRED -> wiredName(c) ?: "Earphones"
        else -> "Earpiece"
    }

    fun isAvailable(c: Context, route: String): Boolean = when (route) {
        BLUETOOTH -> hasBluetooth(c)
        WIRED -> devices(c).any { it.type in WIRED_TYPES } || legacyWired(c)
        SPEAKER, EARPIECE -> {
            val list = devices(c)
            if (list.isEmpty()) true else list.any {
                it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                    it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            }
        }
        else -> true
    }

    /** True when the route exists but nothing is connected for it any more. */
    fun exists(route: String): Boolean =
        route == EARPIECE || route == SPEAKER || route == BLUETOOTH || route == WIRED

    private fun pick(c: Context, route: String): AudioDeviceInfo? {
        val list = devices(c)
        if (list.isEmpty()) return null
        return when (route) {
            SPEAKER -> list.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            EARPIECE -> list.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
            // SCO is the call profile; A2DP-only headsets only work through SCO.
            BLUETOOTH -> list.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                ?: list.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
                ?: list.firstOrNull { it.type in BLUETOOTH_TYPES }
            WIRED -> list.firstOrNull { it.type in WIRED_TYPES }
            else -> null
        }
    }

    /**
     * Routes the live call. Returns true when the platform accepted the device;
     * the legacy flags are the fallback for Android 11 and older.
     */
    fun apply(c: Context, manager: AudioManager, route: String): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val device = pick(c, route)
            if (device != null &&
                runCatching { manager.setCommunicationDevice(device) }.getOrDefault(false)
            ) {
                return true
            }
        }
        return legacy(manager, route)
    }

    @Suppress("DEPRECATION")
    private fun legacy(manager: AudioManager, route: String): Boolean = try {
        when (route) {
            BLUETOOTH -> {
                manager.isSpeakerphoneOn = false
                manager.startBluetoothSco()
                manager.isBluetoothScoOn = true
                true
            }
            SPEAKER -> {
                stopSco(manager)
                manager.isSpeakerphoneOn = true
                true
            }
            else -> {
                stopSco(manager)
                manager.isSpeakerphoneOn = false
                true
            }
        }
    } catch (_: Exception) {
        false
    }

    @Suppress("DEPRECATION")
    fun stopSco(manager: AudioManager) {
        try {
            manager.stopBluetoothSco()
            manager.isBluetoothScoOn = false
        } catch (_: Exception) {
        }
    }

    fun clear(manager: AudioManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { manager.clearCommunicationDevice() }
        }
        stopSco(manager)
    }
}
