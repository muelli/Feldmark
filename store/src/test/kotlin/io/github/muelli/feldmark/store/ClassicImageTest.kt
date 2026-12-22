// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.store

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ClassicImageTest {
    private val blockZero = "9A3B5C7D8008040046656C646D61726B"
    private val trailer = "FFFFFFFFFFFFFF078069FFFFFFFFFFFF"

    private fun image(size: Int = 1024, uidLength: Int = 4): ClassicImage {
        val empty = ClassicImage(ByteArray(size), uidLength)
        val trailers = (0 until empty.blocks).filter(ClassicImage::isTrailer)
        return trailers.fold(empty.with(0, blockZero)) { image, block -> image.with(block, trailer) }
    }

    @Test
    fun aNewUidGetsItsCheckByte() {
        val image = image().with(0, "11223344" + blockZero.drop(8))
        assertThat(image.block(0)).isEqualTo("1122334444" + blockZero.drop(10))
        assertThat(image.uid).isEqualTo("11 22 33 44")
        assertThat(image.problems()).isEmpty()
    }

    @Test
    fun aWrongCheckByteStaysButIsAProblem() {
        val image = image().with(0, "9A3B5C7D00" + blockZero.drop(10))
        assertThat(image.problems()).containsExactly(ImageProblem.CheckByte(0x80))
        assertThat(image(uidLength = 7).with(0, "04A1B2C3D4E5F6" + "0".repeat(18)).problems()).isEmpty()
    }

    @Test
    fun changesAgainstTheOriginal() {
        val original = image()
        val changed = original.with(5, "AB".repeat(16)).with(1, "00".repeat(16))
        assertThat(changed.changes(original)).containsExactly(5)
        assertThat(original.block(5)).isEqualTo("00".repeat(16))
        assertThat(changed.restore(5, original).changes(original)).isEmpty()
    }

    @Test
    fun undoKeepsAWrongCheckByteOfTheFile() {
        val original = image().with(0, "9A3B5C7D00" + blockZero.drop(10))
        assertThat(original.with(0, "11223344" + blockZero.drop(8)).restore(0, original).changes(original)).isEmpty()
    }

    /** The conditions as `hf mf acl` explains them. */
    @Test
    fun accessBits() {
        fun access(bits: String) = image().with(7, "FFFFFFFFFFFF${bits}00FFFFFFFFFFFF").access(7)
        assertThat(access("FF0780")).isEqualTo(AccessBits(listOf(0, 0, 0), 1))
        assertThat(access("7F0788")).isEqualTo(AccessBits(listOf(0, 0, 0), 3))
        assertThat(access("08778F")).isEqualTo(AccessBits(listOf(6, 6, 6), 3))
        assertThat(access("0F00FF")).isEqualTo(AccessBits(listOf(3, 3, 3), 3))
        assertThat(access("FF0781")).isNull()
    }

    @Test
    fun invalidAccessBitsAreAProblem() {
        val image = image().with(7, "FFFFFFFFFFFFFF078169FFFFFFFFFFFF")
        assertThat(image.problems()).containsExactly(ImageProblem.AccessBits(7))
    }

    @Test
    fun aSectorThatWasNotReadGetsTheAccessBitsOfANewCard() {
        val image = image().with(7, "FFFFFFFFFFFF00000000FFFFFFFFFFFF")
        assertThat(image.problems()).isEmpty()
        assertThat(ClassicImage(image.complete(), 4).block(7)).isEqualTo("FFFFFFFFFFFFFF078069FFFFFFFFFFFF")
        // The file keeps what is there.
        assertThat(ClassicImage(image.content(), 4).block(7)).isEqualTo("FFFFFFFFFFFF00000000FFFFFFFFFFFF")
    }

    @Test
    fun theLargeSectorsOfA4k() {
        assertThat((0..255).filter(ClassicImage::isTrailer)).hasSize(40)
        assertThat(ClassicImage.sector(127)).isEqualTo(31)
        assertThat(ClassicImage.sector(144)).isEqualTo(33)
        assertThat(ClassicImage.firstBlock(39)).isEqualTo(240)
        assertThat(ClassicImage.isTrailer(255)).isTrue()
        assertThat(ClassicImage.isTrailer(131)).isFalse()
        assertThat(image(4096).problems()).isEmpty()
    }

    @Test
    fun theMakersSectorsOfAnEv1AreLeftOut() {
        val image = checkNotNull(ClassicImage.of(ByteArray(1152), 7))
        assertThat(image.blocks).isEqualTo(64)
        assertThat(image.content().size).isEqualTo(1024)
        assertThat(ClassicImage.of(ByteArray(1000), 4)).isNull()
    }
}
