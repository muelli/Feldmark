// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.pm3

import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Assert.assertThrows
import org.junit.Test

class AddressTest {
    @Test
    fun hostNamesAndIpv4AddressesWithOrWithoutPort() {
        for (address in listOf("192.168.43.17", "192.168.43.17:18888", "pm5.local", "pm5-lab")) {
            assertThat(Pm3Client.tcpPort(address)).isEqualTo("tcp:$address")
        }
    }

    @Test
    fun shortIpv4AddressesAreWrittenOut() {
        for ((short, long) in mapOf(
            "127.1" to "127.0.0.1", "127.1:18888" to "127.0.0.1:18888", "10.1.2" to "10.1.0.2",
            "192.168.299" to "192.168.1.43", "10.16777215" to "10.255.255.255",
        )) {
            assertThat(Pm3Client.tcpPort(short)).isEqualTo("tcp:$long")
        }
    }

    @Test
    fun whatIsNoShortAddressStays() {
        for (address in listOf("256.1", "10.16777216", "1.2.65536", "010.1", "10.08", "1.2.3.4.5", "10.pm5", "10..1", "99999999999999999999.1")) {
            assertThat(Pm3Client.tcpPort(address)).isEqualTo("tcp:$address")
        }
    }

    @Test
    fun theAppsOwnFormsAreNoNetworkAddresses() {
        assertThat(Pm3Client.isAddress("usb:")).isFalse()
        assertThat(Pm3Client.isAddress("ble:58:2A:BD:34:F1:82")).isFalse()
    }

    @Test
    fun onlyRandomNamesAreSocketNames() {
        val client = Pm3Client(File("unused")) { error("not started") }
        for (name in listOf("", "a b", "0".repeat(31), "0".repeat(32) + ";hw reset")) {
            assertThrows(IllegalArgumentException::class.java) { client.connectSocket(name) }
        }
    }

    @Test
    fun nothingThatWouldAddToTheClientCommand() {
        for (text in listOf("", "1.2.3.4 -b 1", "a;hw reset", "-p", "a\nb", "a:", "tcp:1.2.3.4")) {
            assertThat(Pm3Client.isAddress(text)).isFalse()
            assertThrows(IllegalArgumentException::class.java) { Pm3Client.tcpPort(text) }
        }
    }
}
