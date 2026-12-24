// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.parser

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DeviceOutputTest {

    private fun golden(name: String): List<String> =
        checkNotNull(javaClass.getResource("/golden/$name.txt")).readText().lines().dropWhile { it.startsWith("#") }

    @Test
    fun theStatus() {
        val output = golden("hw-status-module")
        assertThat(DeviceOutput.battery(output)).isEqualTo("80 %, 3.98 V, 23.5 C, charging 210 mA")
        assertThat(DeviceOutput.module(output)).isEqualTo("V5 on ESP32-C2")
        assertThat(DeviceOutput.battery(listOf("[#] BWM", "[#]   Firmware............ V5"))).isNull()
        // Not the line about the client.
        assertThat(DeviceOutput.firmware(golden("hw-version"))).isEqualTo("Iceman/simulated/000000000")
    }

    @Test
    fun aLowBattery() {
        fun low(charge: String) = DeviceOutput.lowBattery(DeviceOutput.battery(listOf("[#]   Charge.............. $charge")))
        assertThat(low("\u001B[31m0 %\u001B[0m  3.21 V  23.5 C  \u001B[33mdischarging\u001B[0m 280 mA, ~0 h 0 min left")).isEqualTo(0)
        assertThat(low("20 %  3.60 V  23.5 C  discharging 280 mA, ~1 h 5 min left")).isEqualTo(20)
        assertThat(low("21 %  3.60 V  23.5 C  discharging 280 mA, ~1 h 9 min left")).isNull()
        assertThat(low("5 %  3.60 V  23.5 C  charging 210 mA")).isNull()
        assertThat(DeviceOutput.lowBattery(null)).isNull()
    }

    @Test
    fun aHotBatteryThatIsCharged() {
        fun hot(charge: String) = DeviceOutput.hotBattery(DeviceOutput.battery(listOf("[#]   Charge.............. $charge")))
        assertThat(hot("39 %  3.98 V  \u001B[31m50.7 C\u001B[0m  \u001B[32mcharging\u001B[0m 252 mA")).isEqualTo(50)
        assertThat(hot("9 %  3.31 V  45.1 C  pre-charge 40 mA")).isEqualTo(45)
        assertThat(hot("39 %  3.98 V  45.0 C  charging 252 mA")).isNull()
        assertThat(hot("39 %  3.72 V  50.7 C  discharging 240 mA, ~0 h 45 min left")).isNull()
        assertThat(hot("100 %  4.20 V  46.0 C  idle")).isNull()
        assertThat(hot("9 %  3.31 V  -5.1 C  charging 40 mA")).isNull()
        assertThat(DeviceOutput.hotBattery(null)).isNull()
    }

    private fun version(proxmark: String, warning: Boolean = true) = listOf(
        " [ Client ]", "  Iceman/master/1a6737804 2026-12-22 05:56:05 0123abcde", "  Compiler.................. Clang",
        " [ ARM ]", "  Bootrom.... Iceman/master/v4 2026-12-23 10:00:00 0123abcde", "  OS......... $proxmark",
    ) + if (warning) listOf("[!] ARM firmware does not match the source at the time the client was compiled") else emptyList()

    @Test
    fun theFirmwareIsComparedWithTheClient() {
        val old = "Iceman/master/v4.23346-1378-gfed4cece0 2026-12-05 10:38:03 98765fedc"
        assertThat(DeviceOutput.firmwareMatch(version(old))).isEqualTo(FirmwareMatch.OLDER)
        // Built later, but perhaps from an old source: not older for sure.
        assertThat(DeviceOutput.firmwareMatch(version("Fork/main/v1 2026-12-24 10:38:03 98765fedc"))).isEqualTo(FirmwareMatch.DIFFERENT)
        // Built on the same day, perhaps in another time zone.
        assertThat(DeviceOutput.firmwareMatch(version("Fork/main/v1 2026-12-22 01:00:00 98765fedc"))).isEqualTo(FirmwareMatch.DIFFERENT)
        assertThat(DeviceOutput.firmwareMatch(version("Fork/main/v1"))).isEqualTo(FirmwareMatch.DIFFERENT)
        // The date alone says nothing: releases have the date of their commit.
        assertThat(DeviceOutput.firmwareMatch(version(old, warning = false))).isEqualTo(FirmwareMatch.SAME)
        assertThat(DeviceOutput.firmwareMatch(golden("hw-version"))).isEqualTo(FirmwareMatch.DIFFERENT)
        assertThat(DeviceOutput.firmwareMatch(listOf("[!] timeout"))).isNull()
    }

    @Test
    fun bluetooth() {
        assertThat(DeviceOutput.bluetooth(golden("pm5-bwm-ble-status")))
            .isEqualTo(BluetoothSettings(on = true, connected = false, name = "Proxmark5", pairing = false, factoryPasskey = false, paired = 2))
        val paired = checkNotNull(DeviceOutput.bluetooth(golden("pm5-bwm-ble-pairing")))
        assertThat(paired.pairing).isTrue()
        assertThat(paired.factoryPasskey).isFalse()
        assertThat(DeviceOutput.bluetooth(golden("pm5-bwm-ble-status-none"))).isNull()
        val factory = DeviceOutput.bluetooth(
            listOf(
                "[=] BLE................. \u001B[32mon\u001B[0m, \u001B[32mclient connected\u001B[0m",
                "[=] Pairing............. required, passkey 123456 ( default )",
                "[=] Bonded devices...... 8 (or more)",
            ),
        )
        assertThat(factory).isEqualTo(BluetoothSettings(true, connected = true, name = null, pairing = true, factoryPasskey = true, paired = 8))
        assertThat(DeviceOutput.bluetooth(listOf("[=] BLE................. off ( USB/WiFi only )"))?.on).isFalse()
    }

    @Test
    fun wifi() {
        assertThat(DeviceOutput.wifi(golden("pm5-bwm-wifi-status"))).isEqualTo(WifiSettings(WifiLink.OFF))
        assertThat(DeviceOutput.wifi(golden("pm5-bwm-wifi-on"))).isEqualTo(WifiSettings(WifiLink.CONNECTED, "192.168.43.17"))
        fun link(state: String) = DeviceOutput.wifi(listOf("[+] WiFi................ $state"))?.link
        assertThat(link("associated, waiting for a DHCP lease")).isEqualTo(WifiLink.NO_ADDRESS)
        assertThat(link("reconnecting")).isEqualTo(WifiLink.CONNECTING)
        assertThat(link("connect task stopped")).isEqualTo(WifiLink.NOT_CONNECTED)
        assertThat(link("not connected (configured)")).isEqualTo(WifiLink.NOT_CONNECTED)
        assertThat(DeviceOutput.wifi(emptyList())).isNull()
    }

    @Test
    fun idle() {
        assertThat(DeviceOutput.idle(golden("pm5-bwm-idle"))).isEqualTo(0)
        assertThat(DeviceOutput.idle(golden("pm5-bwm-idle-set"))).isEqualTo(300)
        assertThat(DeviceOutput.idle(emptyList())).isNull()
        assertThat(DeviceOutput.setIdle(0)).isEqualTo("pm5 bwm idle --off")
        assertThat(DeviceOutput.setIdle(900)).isEqualTo("pm5 bwm idle -t 900")
    }

    @Test
    fun aNameThatTheModuleCannotTake() {
        assertThat(DeviceOutput.setName("Field 1")).isEqualTo("pm5 bwm name --set \"Field 1\"")
        for (name in listOf("", " ", "Sixteen letters!", "Müller", "a\"b c")) assertThat(DeviceOutput.setName(name)).isNull()
    }

    @Test
    fun aNetworkThatTheClientCannotTake() {
        assertThat(DeviceOutput.joinWifi("My phone", "a secret of mine")).isEqualTo("pm5 bwm wifi on --ssid \"My phone\" --pwd \"a secret of mine\"")
        assertThat(DeviceOutput.joinWifi("Café", "")).isEqualTo("pm5 bwm wifi on --ssid \"Café\"")
        // The client has no escapes, but a word can have quotes inside.
        assertThat(DeviceOutput.joinWifi("a", "it'sFine\"")).isEqualTo("pm5 bwm wifi on --ssid \"a\" --pwd it'sFine\"")
        assertThat(DeviceOutput.joinWifi("Tobi's phone", "")).isNull()
        assertThat(DeviceOutput.joinWifi("a", "short")).isNull()
        assertThat(DeviceOutput.joinWifi("a", "x".repeat(64))).isNull()
        assertThat(DeviceOutput.joinWifi("", "")).isNull()
        assertThat(DeviceOutput.joinWifi("ü".repeat(17), "")).isNull()
        assertThat(DeviceOutput.joinWifi("a\nhw reset", "")).isNull()
    }
}
