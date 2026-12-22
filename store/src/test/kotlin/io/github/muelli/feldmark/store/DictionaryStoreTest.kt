// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.store

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DictionaryStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val store by lazy { DictionaryStore(folder.root.resolve("dictionaries")) }

    @Test
    fun onlyLinesWithAKeyCount() {
        val text = "# FFFFFFFFFFFF\nFFFFFFFFFFFF\n\na0a1a2a3a4a5 # comment\r\n A0A1A2A3A4A5\nABC\nFFFFFFFFFFFFzz\n0011223344556677\n"
        assertThat(DictionaryStore.countKeys(text)).isEqualTo(3)
    }

    @Test
    fun dictionariesComeAndGo() {
        assertThat(store.list()).isEmpty()
        val keys = "FFFFFFFFFFFF\n".encodeToByteArray()
        assertThat(store.add("My keys.txt", keys)).isEqualTo(Dictionary("My_keys.dic", 1))
        assertThat(store.add("My keys.dic", keys)?.name).isEqualTo("My_keys-2.dic")
        assertThat(store.read("My_keys.dic")).isEqualTo(keys)
        store.delete("My_keys-2.dic")
        assertThat(store.list()).containsExactly(Dictionary("My_keys.dic", 1))
    }

    @Test
    fun aFileWithoutKeysIsRefused() {
        assertThat(store.add("photo.jpg", ByteArray(100) { it.toByte() })).isNull()
        assertThat(store.list()).isEmpty()
    }
}
