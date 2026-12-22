// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.parser

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CommandTreeTest {
    private val tree = CommandTree.load()
    private fun labels(line: String) = tree.complete(line).map { it.label }

    @Test
    fun theListComesFromTheClientInTheApp() {
        val header = checkNotNull(CommandTree::class.java.getResource("commands.txt")).readText().lines().take(3).last()
        assertThat(header).contains("Client: ${System.getProperty("feldmark.client")}.")
    }

    @Test
    fun wordByWord() {
        assertThat(tree.complete("")).isEmpty()
        assertThat(labels("h")).containsExactly("help", "hf", "hints", "hw").inOrder()
        assertThat(tree.complete("hf mf rdb")).containsExactly(Completion("rdbl", "hf mf rdbl "))
        assertThat(labels("lf t55xx ")).containsAtLeast("detect", "dump", "chk")
        assertThat(tree.complete("no such")).isEmpty()
    }

    @Test
    fun aWholeWordShowsWhatFollowsAndLongerWords() {
        val labels = labels("hf mf")
        assertThat(labels).containsAtLeast("autopwn", "rdbl", "mfu", "mfdes")
        assertThat(labels.indexOf("autopwn")).isLessThan(labels.indexOf("mfu"))
        assertThat(tree.complete("hf mf").first { it.label == "autopwn" }.text).isEqualTo("hf mf autopwn ")
    }

    @Test
    fun optionsUntilAllAreGiven() {
        assertThat(labels("hf mf rdbl ")).containsExactly("--blk <dec>", "-a", "-b", "-c <dec>", "--key <hex>", "--verbose").inOrder()
        assertThat(labels("hf mf rdbl")).contains("--blk <dec>")
        assertThat(tree.complete("hf mf rdbl --k")).containsExactly(Completion("--key <hex>", "hf mf rdbl --key "))
        assertThat(labels("hf mf rdbl --blk 0 -k FFFFFFFFFFFF ")).containsExactly("-a", "-b", "-c <dec>", "--verbose")
    }

    @Test
    fun noOptionsWhereAValueGoes() {
        assertThat(labels("hf mf rdbl --blk ")).isEmpty()
        assertThat(labels("hf mf rdbl --blk 1")).isEmpty()
    }

    @Test
    fun helpForTheCommandInTheLine() {
        assertThat(tree.command("hf mf rdbl --blk 0")?.help).isEqualTo("Read MIFARE Classic block")
        assertThat(tree.command("  hf  mf rdbl")?.name).isEqualTo("hf mf rdbl")
        assertThat(tree.command("hf mf")).isNull()
    }

    @Test
    fun everyCommandOfTheAppExists() {
        val used = SniffKind.entries.flatMap { listOfNotNull(it.command, it.list) } + ClientOutput.HF_SEARCH + ClientOutput.LF_SEARCH
        assertThat(used.filter { tree.command(it) == null }).isEmpty()
    }
}
