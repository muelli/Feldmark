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
