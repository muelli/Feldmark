// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.store

import com.google.common.truth.Truth.assertThat
import kotlin.io.path.createTempDirectory
import org.junit.After
import org.junit.Test

class LineFileTest {
    private val folder = createTempDirectory().toFile()
    private val file = folder.resolve("new/lines.txt")

    @After
    fun clean() { folder.deleteRecursively() }

    @Test
    fun theNewestIsFirstAndNothingTwice() {
        val lines = LineFile(file, max = 3)
        listOf("a", "b", "a", "c", "d").forEach(lines::add)
        assertThat(LineFile(file).list()).containsExactly("d", "c", "a").inOrder()
        assertThat(lines.remove("c")).containsExactly("d", "a").inOrder()
        assertThat(folder.resolve("new").list()).asList().containsExactly("lines.txt")
    }

    @Test
    fun theInitialListCanBeEmptied() {
        val lines = LineFile(file, listOf("a", "b"))
        assertThat(lines.list()).containsExactly("a", "b").inOrder()
        assertThat(lines.add("c")).containsExactly("c", "a", "b").inOrder()
        lines.clear()
        assertThat(LineFile(file, listOf("a")).list()).isEmpty()
    }
}
