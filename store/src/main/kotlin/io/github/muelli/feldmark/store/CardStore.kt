// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.store

import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.parser.Badge
import io.github.muelli.feldmark.parser.Detail
import io.github.muelli.feldmark.parser.Family
import io.github.muelli.feldmark.parser.Field
import io.github.muelli.feldmark.parser.FoundKey
import io.github.muelli.feldmark.parser.KeyType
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
    /** Only those that a copy needs. */
    val details: List<Detail> = emptyList(),
) {
    /** What the search knows by now, for example how the card can be rewritten. The user's own text stays. */
    fun updated(tag: Tag): Card =
        copy(type = tag.name, magic = tag.magic.ifEmpty { magic }, details = copyDetails(tag).ifEmpty { details })

    companion object {
        /** The same tag always gives the same card. Null if the client found nothing that tells two tags apart. */
        fun idOf(tag: Tag): String? {
            // LF_OTHER covers many kinds, so the kind belongs to the name.
            val kind = if (tag.family == Family.LF_OTHER) tag.name else tag.family.name
            return numberOf(tag)?.let { plain("$kind-$it") }
        }

        /** What tells the tag from others of its kind. */
        fun numberOf(tag: Tag): String? {
            val numbers = listOf(Field.FACILITY_CODE, Field.CARD_NUMBER).map { tag[it] }
            return tag.id ?: tag[Field.RAW] ?: numbers.takeIf { null !in it }?.joinToString("-")
        }

        fun of(tag: Tag, now: Instant): Card =
            Card(idOf(tag) ?: plain("${tag.family.name}-at-${now.epochSecond}"), tag.family, tag.name, tag.id, tag.magic, now)
                .copy(details = copyDetails(tag))

        private fun copyDetails(tag: Tag) = tag.details.filter { it.field in Badge.FIELDS }
        private operator fun Tag.get(field: Field) = details.firstOrNull { it.field == field }?.value
        private fun plain(text: String) = safeName(text.lowercase().replace(" ", ""))
    }
}

/**
 * The one key of a card that is not a MIFARE Classic: 16 hex digits for an iCLASS, 8 for the password of a T5577.
 * [elite]: the key belongs to one site, and the reader derives the card's key in another way.
 */
data class CardKey(val value: String, val elite: Boolean = false)

data class Dump(val name: String, val size: Long, val time: Instant)

/**
 * One folder per card: `card.txt` with one `name: value` per line, `notes.txt`, `keys.txt` with one
 * `sector type key` per line, or `key.txt` with the one key of another kind of card, `tried.txt` with
 * one key per line that a search has tried on all sectors, and the dumps in `dumps/`.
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
            details = Badge.FIELDS.mapNotNull { field -> values[name(field)]?.let { Detail(field, it) } },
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

    private fun name(field: Field) = field.name.lowercase()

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
            *card.details.map { name(it.field) to it.value }.toTypedArray(),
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

    /** The known keys of a MIFARE Classic card, for each sector with at least one. */
    fun keys(id: String): List<SectorKeys> = readKeys(id).entries.groupBy({ it.key.first }, { it.key.second to it.value })
        .map { (sector, keys) -> keys.toMap().let { SectorKeys(sector, it[KeyType.A], it[KeyType.B]) } }
        .sortedBy { it.sector }

    private fun readKeys(id: String): Map<Pair<Int, KeyType>, String> {
        val file = root.member(id).resolve(KEYS)
        if (!file.exists()) return emptyMap()
        return file.readLines().mapNotNull(KEY_LINE::matchEntire)
            .associate { (it.groupValues[1].toInt() to KeyType.valueOf(it.groupValues[2])) to it.groupValues[3] }
    }

    /** False if nothing is new, or if there is no such card any more. [replace]: a new key wins over a stored one. */
    fun addKeys(id: String, keys: List<FoundKey>, replace: Boolean = true): Boolean {
        val folder = root.member(id)
        if (!folder.isDirectory) return false
        val old = readKeys(id)
        val new = keys.associate { (it.sector to it.type) to it.key }
        val all = if (replace) old + new else new + old
        if (all == old) return false
        val lines = all.entries.sortedWith(compareBy({ it.key.first }, { it.key.second }))
            .joinToString("") { (place, key) -> "${place.first} ${place.second} $key\n" }
        folder.resolve(KEYS).replaceContent(lines.encodeToByteArray())
        Log.info(TAG) { "a card has ${all.size} keys now, before ${old.size}" }
        return true
    }

    /** The keys that were tried on every sector of a MIFARE Classic card. */
    fun tried(id: String): Set<String> =
        root.member(id).resolve(TRIED).takeIf { it.exists() }?.readLines().orEmpty().filter(TRIED_LINE::matches).toSet()

    /** Nothing happens if there is no such card any more. */
    fun addTried(id: String, keys: Collection<String>) {
        val folder = root.member(id)
        if (!folder.isDirectory) return
        val all = tried(id) + keys
        folder.resolve(TRIED).replaceContent(all.joinToString("") { "$it\n" }.encodeToByteArray())
        Log.debug(TAG) { "${all.size} keys were tried on a card" }
    }

    fun key(id: String): CardKey? = root.member(id).resolve(KEY).takeIf { it.exists() }?.readText()?.let(ONE_KEY::matchEntire)
        ?.let { CardKey(it.groupValues[1], it.groupValues[2].isNotEmpty()) }

    /** Null: the card has no key any more. */
    fun setKey(id: String, key: CardKey?) {
        val folder = root.member(id)
        if (!folder.isDirectory || key == key(id)) return
        val file = folder.resolve(KEY)
        if (key != null) file.replaceContent("${key.value}${if (key.elite) ELITE else ""}\n".encodeToByteArray())
        else if (!file.delete()) throw IOException("cannot delete the key")
        Log.info(TAG) { if (key == null) "a card has no key any more" else "a card has a new key" }
    }

    /** The next search then tries all keys again. */
    fun deleteKeys(id: String) {
        val files = listOf(KEYS, KEY, TRIED).map { root.member(id).resolve(it) }.filter { it.exists() }
        if (files.any { !it.delete() }) throw IOException("cannot delete the keys")
        Log.info(TAG) { "deleted the keys of a card" }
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
        const val KEYS = "keys.txt"
        const val KEY = "key.txt"
        const val TRIED = "tried.txt"
        const val ELITE = " elite"
        val ONE_KEY = Regex("([0-9A-F]{8}(?:[0-9A-F]{8})?)($ELITE)?\\s*")
        val TRIED_LINE = Regex("[0-9A-F]{12}")
        val KEY_LINE = Regex("(\\d{1,2}) ([AB]) ([0-9A-F]{12})")
        val LINE_BREAK = Regex("\\R")
    }
}
