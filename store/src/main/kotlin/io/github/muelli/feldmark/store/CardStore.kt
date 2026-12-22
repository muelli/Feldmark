// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.store

import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.Field
import io.github.muelli.feldmark.parser.Tag
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.format.DateTimeParseException

/** A card that the user keeps. [id] is also the name of its folder. */
data class Card(
    val id: String,
    val family: Family,
    /** The client's name for the tag. */
    val type: String,
    val uid: String? = null,
    val magic: List<String> = emptyList(),
    val created: Instant = Instant.EPOCH,
    val name: String = "",
    val location: String = "",
    val notes: String = "",
) {
    companion object {
        /** The same tag always gives the same card. Null if the client found nothing that tells two tags apart. */
        fun idOf(tag: Tag): String? {
            val numbers = listOf(Field.FACILITY_CODE, Field.CARD_NUMBER).map { tag[it] }
            val unique = tag.id ?: tag[Field.RAW] ?: numbers.takeIf { null !in it }?.joinToString("-")
            // LF_OTHER covers many kinds, so the kind belongs to the name.
            val kind = if (tag.family == Family.LF_OTHER) tag.name else tag.family.name
            return unique?.let { plain("$kind-$it") }
        }

        fun of(tag: Tag, now: Instant): Card =
            Card(idOf(tag) ?: plain("${tag.family.name}-at-${now.epochSecond}"), tag.family, tag.name, tag.id, tag.magic, now)

        private operator fun Tag.get(field: Field) = details.firstOrNull { it.field == field }?.value
        private fun plain(text: String) = safeName(text.lowercase().replace(" ", ""))
    }
}

data class Dump(val name: String, val size: Long, val time: Instant)

/**
 * One folder per card: `card.txt` with one `name: value` per line, `notes.txt`, and the dumps in `dumps/`.
 * Every call works on the files, so call it off the main thread.
 */
class CardStore(private val root: File) {

    /** The newest card first. A folder that cannot be read stays on the disk, but is not in the list. */
    fun list(): List<Card> = root.list().orEmpty().mapNotNull(::load).sortedByDescending { it.created }

    fun load(id: String): Card? = try {
        val folder = root.member(id)
        val values = folder.resolve(CARD).readLines().associate { it.substringBefore(": ") to it.substringAfter(": ", "") }
        Card(
            id = id,
            family = Family.valueOf(values.getValue("family")),
            type = values.getValue("type"),
            uid = values["uid"],
            magic = values["magic"]?.split("; ").orEmpty(),
            created = Instant.parse(values.getValue("created")),
            name = values["name"].orEmpty(),
            location = values["location"].orEmpty(),
            notes = folder.resolve(NOTES).takeIf { it.exists() }?.readText().orEmpty(),
        )
    } catch (e: IOException) {
        unreadable(e)
    } catch (e: IllegalArgumentException) {
        unreadable(e)
    } catch (e: NoSuchElementException) {
        unreadable(e)
    } catch (e: DateTimeParseException) {
        unreadable(e)
    }

    private fun unreadable(e: Exception): Card? {
        Log.warn(TAG) { "skipping a card that cannot be read: ${e.javaClass.simpleName}" }
        return null
    }

    fun save(card: Card) {
        val folder = root.member(card.id)
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("cannot create a folder")
        val lines = listOfNotNull(
            "family" to card.family.name,
            "type" to card.type,
            card.uid?.let { "uid" to it },
            card.magic.takeIf { it.isNotEmpty() }?.let { "magic" to it.joinToString("; ") },
            "created" to card.created.toString(),
            "name" to card.name,
            "location" to card.location,
        ).filter { it.second.isNotEmpty() }
        folder.resolve(NOTES).replaceContent(card.notes.encodeToByteArray())
        folder.resolve(CARD).replaceContent(
            lines.joinToString("") { (name, value) -> "$name: ${value.replace(LINE_BREAK, " ")}\n" }.encodeToByteArray(),
        )
        Log.debug(TAG) { "saved a card, ${card.family}" }
    }

    /** Also deletes its dumps. */
    fun delete(id: String) {
        if (!root.member(id).deleteRecursively()) throw IOException("cannot delete all files of the card")
        Log.info(TAG) { "deleted a card" }
    }

    fun dumps(id: String): List<Dump> =
        folder(id).listFiles().orEmpty().map { Dump(it.name, it.length(), Instant.ofEpochMilli(it.lastModified())) }
            .sortedByDescending { it.time }

    /** Never replaces a dump: a second one of the same name gets a number. */
    fun addDump(id: String, name: String, content: ByteArray): Dump {
        check(root.member(id).isDirectory) { "No such card" }
        val folder = folder(id).apply { mkdir() }
        val file = folder.unused(safeName(name))
        file.replaceContent(content)
        Log.info(TAG) { "added a dump, ${content.size} bytes" }
        return Dump(file.name, file.length(), Instant.ofEpochMilli(file.lastModified()))
    }

    fun readDump(id: String, name: String): ByteArray = folder(id).member(name).readBytes()

    fun deleteDump(id: String, name: String) {
        if (!folder(id).member(name).delete()) throw IOException("cannot delete a dump")
        Log.info(TAG) { "deleted a dump" }
    }

    private fun folder(id: String) = root.member(id).resolve("dumps")

    private companion object {
        const val TAG = "CardStore"
        const val CARD = "card.txt"
        const val NOTES = "notes.txt"
        val LINE_BREAK = Regex("\\R")
    }
}
