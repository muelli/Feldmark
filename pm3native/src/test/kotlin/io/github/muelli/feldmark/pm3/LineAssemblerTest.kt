// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.pm3

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LineAssemblerTest {
    private val lines = mutableListOf<String>()
    private val assembler = LineAssembler(lines::add)

    @Test
    fun coloursGoAndLinesAreJoinedAcrossCalls() {
        assembler.add("[=] \u001B[32mPrototype")
        assembler.add("\u001B[0m ok\n\n[+] done\n")
        assertThat(lines).containsExactly("[=] Prototype ok", "", "[+] done").inOrder()
    }

    @Test
    fun eachProgressUpdateIsALineOfItsOwn() {
        assembler.add("\r[|] 1 of 2")
        assembler.add("\r[/] 2 of 2")
        assembler.add("\r[+] found\n")
        assertThat(lines).containsExactly("[|] 1 of 2", "[/] 2 of 2", "[+] found").inOrder()
    }

    @Test
    fun theLastLineNeedsNoLineEnd() {
        assembler.add("half")
        assembler.end()
        assertThat(lines).containsExactly("half")
    }
}
