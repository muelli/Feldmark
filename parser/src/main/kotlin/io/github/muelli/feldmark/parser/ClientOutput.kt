// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.parser

private val COLOUR = Regex("\u001B\\[[0-9;]*m")
internal fun String.withoutColours() = COLOUR.replace(this, "")

/** The commands of the search, and the readers of their output. The golden tests pin them to the client's commit. */
object ClientOutput {
    const val HF_SEARCH = "hf search"
    const val LF_SEARCH = "lf search"
    const val GEN4_GTU = "Gen 4 GTU"
    const val GEN4_GTU_INFO = "hf mf ginfo"

    private val PROGRESS = Regex("""^\[[|/\\-]]( Searching for .*|)$""")
    private val PREFIX = Regex("""^\[(=|\+|!!?|\?|#|-)] ?""")
    private val FOUND = Regex("""^Valid (.+?) found!?$""")

    /** Without colours, the mark at the start of the line, and progress updates. Indentation stays. */
    private fun clean(lines: List<String>): List<String> = lines
        .map { it.withoutColours().trimEnd() }
        .filterNot { PROGRESS.matches(it) }
        .map { PREFIX.replace(it, "") }

    /** One group per tag: its lines, ended by "Valid ... found". The last group holds the lines after the last tag. */
    private fun groups(lines: List<String>): List<Pair<String?, List<String>>> {
        val groups = mutableListOf<Pair<String?, List<String>>>()
        var current = mutableListOf<String>()
        for (line in lines) {
            val name = FOUND.find(line)?.groupValues?.get(1)
            if (name == null) current += line else {
                groups += name to current
                current = mutableListOf()
            }
        }
        return groups + (null to current)
    }

    fun hfSearch(output: List<String>): SearchResult {
        val lines = clean(output)
        val tags = groups(lines).mapNotNull { (name, group) -> name?.let { hfTag(it.replace(Regex(" tag\\b"), ""), group) } }
        return SearchResult(tags, tags.isNotEmpty() || lines.any { it.startsWith("No known/supported 13.56 MHz tags found") })
    }

    private fun hfTag(name: String, lines: List<String>): Tag = when {
        name == "ISO 14443-A" -> iso14443a(lines)
        name == "ISO 14443-B" -> Tag(Family.ISO14443B, name, lines.hex("""\s*UID *: ([0-9A-F ]+)"""), details = lines.output())
        name == "ISO 15693" -> Tag(Family.ISO15693, name, lines.hex("""UID\.+ ([0-9A-F ]+)"""), details = iso15693(lines))
        "iCLASS" in name -> Tag(Family.ICLASS, name, lines.hex(""".*CSN: ([0-9A-F ]+)"""))
        "FeliCa" in name -> Tag(Family.FELICA, name, lines.hex("""IDm\.*:? *([0-9A-F ]+)"""), details = lines.output())
        name == "Topaz" -> Tag(Family.TOPAZ, name, lines.hex("""\s*UID *: ([0-9A-F ]+)"""), details = lines.output())
        name.startsWith("LEGIC") -> Tag(Family.LEGIC, name, lines.hex(""".*MCD: ([0-9A-F ]+)"""), details = lines.output())
        else -> Tag(Family.HF_OTHER, name, details = lines.output())
    }

    private fun iso14443a(lines: List<String>): Tag {
        val types = lines.indented(after = "Possible types:")
        val nonce = lines.value("""Static nonce\.+ (yes)""")?.let { "static" } ?: lines.value("""Prng detection\.+ (weak|hard)""")
        return Tag(
            family = when {
                nonce != null || types.any { "classic" in it.lowercase() || "MIFARE Mini" in it } -> Family.MIFARE_CLASSIC
                types.any { "424" in it } -> Family.NTAG424
                types.any { "DESFire" in it } -> Family.DESFIRE
                types.any { "MIFARE Plus" in it } -> Family.MIFARE_PLUS
                types.any { "SEOS" in it } -> Family.SEOS
                types.any { "Ultralight" in it || "NTAG" in it } -> Family.ULTRALIGHT
                else -> Family.ISO14443A
            },
            name = types.firstOrNull() ?: "ISO 14443-A",
            id = lines.hex("""\s*UID: ([0-9A-F ]+)"""),
            magic = lines.mapNotNull { Regex("""Magic capabilities\.+ (.+)""").find(it)?.groupValues?.get(1) },
            details = types.drop(1).map { Detail(Field.TYPE, it) } + listOfNotNull(
                lines.detail(Field.MANUFACTURER, """ {6}(\S.*)"""),
                lines.detail(Field.ATQA, """ATQA: ([0-9A-F ]+)"""),
                lines.detail(Field.SAK, """ SAK: ([0-9A-F]+)(?: \[.*)?"""),
                lines.detail(Field.ATS, """ATS: ([0-9A-F ]+)(?:\[.*)?"""),
                nonce?.let { Detail(Field.NONCE, it) },
            ),
        )
    }

    /** Also for the output of `hf 15 info`, which holds more. */
    fun iso15693(output: List<String>): List<Detail> = clean(output).run {
        listOfNotNull(
            detail(Field.TYPE, """TYPE(?: MATCH|\.+) (.+)"""),
            detail(Field.DSFID, """DSFID\.+ (?:0x)?([0-9A-F]+)"""),
            detail(Field.AFI, """AFI\.+ (?:0x)?([0-9A-F]+)"""),
            detail(Field.IC_REFERENCE, """IC ref\.+ (?:0x)?([0-9A-F]+)"""),
            detail(Field.MEMORY, """\s*(\d+) total bytes""", " bytes"),
        )
    }

    /** The output of `hf iclass info`. Keys that the client tried are not in the result. */
    fun iclass(output: List<String>): List<Detail> = clean(output).run {
        listOfNotNull(
            detail(Field.CREDENTIAL, """\s*Credential\.+ (.+)"""),
            detail(Field.TYPE, """\s*Card type\.+ (.+)"""),
            detail(Field.CHIP, """\s*Card chip\.+ (.+)"""),
            detail(Field.CSN_RANGE, """\s*CSN\.+ (.+)"""),
            detail(Field.CONFIGURATION, """\s*Config: ([0-9A-F ]+?)  .*"""),
        )
    }

    /** The output of `hf mf ginfo`. The card's password is not in the result. */
    fun gen4Gtu(output: List<String>): List<Detail> = clean(output).run {
        listOfNotNull(
            detail(Field.MODE, """[0-9A-F]{2}\.{14} (.+)"""),
            detail(Field.UID_LENGTH, """\.\.[0-9A-F]{2}\.{12} UID (.+)"""),
            detail(Field.GTU_MODE, """\.{12}[0-9A-F]{2}\.\. GTU mode (.+)"""),
        )
    }

    /** The search uses the output of `hf search` to choose the next command. */
    fun infoFor(tag: Tag): Pair<String, (List<String>) -> List<Detail>>? = when {
        tag.family == Family.ISO15693 -> "hf 15 info" to ::iso15693
        tag.family == Family.ICLASS -> "hf iclass info" to ::iclass
        GEN4_GTU in tag.magic -> GEN4_GTU_INFO to ::gen4Gtu
        else -> null
    }

    fun lfSearch(output: List<String>): SearchResult {
        val lines = clean(output)
        val chip = lines.value("""Chipset\.+ (.+)""")
        val (doubtful, found) = groups(lines).filter { it.first != null }.partition { (_, group) -> group.any { LF_DOUBT in it } }
        val tags = found.mapNotNull { (name, group) ->
            name?.let { lfTag(it.removeSuffix(" ID"), group.dropWhile { line -> !line.startsWith("Checking for known tags") }.drop(1)) }
        }
        return when {
            // The chip imitates the tag that the client named.
            tags.isNotEmpty() -> SearchResult(tags.map { if (chip == null) it else it.with(listOf(Detail(Field.CHIP, chip))) }, true)
            chip != null -> SearchResult(listOf(Tag(if (chip.startsWith("T55")) Family.T55XX else Family.LF_OTHER, chip)), true)
            else -> SearchResult(emptyList(), doubtful.isNotEmpty() || lines.any { LF_NOTHING.containsMatchIn(it) })
        }
    }

    /** The client prints this before a tag that it found in noise, but still calls the tag valid. */
    private const val LF_DOUBT = "false positive?"
    private val LF_NOTHING = Regex("""^No known (125/134 kHz|LF) tags found|^Hint: try `hf search`""")

    private fun lfTag(name: String, lines: List<String>): Tag {
        // HID prints one line per format that fits. The client puts the most likely one first.
        val card = lines.firstNotNullOfOrNull { CARD.find(it) }
        val details = listOfNotNull(
            lines.detail(Field.FORMAT, """\[.{8}] (.+?) {2,}.*""") ?: lines.detail(Field.FORMAT, """AWID - len: (\d+) .*"""),
            card?.let { Detail(Field.FACILITY_CODE, it.groupValues[1]) },
            card?.let { Detail(Field.CARD_NUMBER, it.groupValues[2]) },
            lines.detail(Field.RAW, """(?i)(?:.*\W)?raw(?::|\.+) ([0-9A-F ]+)(?: \(.*)?"""),
        )
        return Tag(
            family = when (name) {
                "EM410x" -> Family.EM410X
                "HID Prox" -> Family.HID_PROX
                else -> Family.LF_OTHER
            },
            name = name,
            id = lines.value("""(?:EM 410x ID|Animal code\.+|KERI - Internal ID:|Viking - Card) ([0-9A-F ]+).*"""),
            details = details.ifEmpty { if (name == "EM410x") emptyList() else lines.output() },
        )
    }

    private val CARD = Regex("""(?:FC|Facility): (\d+)\s+(?:CN|Card|Card No\.): (\d+)""")

    private fun List<String>.value(pattern: String): String? =
        Regex(pattern).let { regex -> firstNotNullOfOrNull { regex.matchEntire(it)?.groupValues?.get(1)?.trim() } }

    private fun List<String>.hex(pattern: String): String? =
        Regex(pattern).let { regex -> firstNotNullOfOrNull { regex.matchAt(it, 0)?.groupValues?.get(1)?.trim() } }

    private fun List<String>.detail(field: Field, pattern: String, unit: String = ""): Detail? =
        value(pattern)?.let { Detail(field, it + unit) }

    private fun List<String>.indented(after: String): List<String> =
        dropWhile { it != after }.drop(1).takeWhile { it.startsWith("   ") }.map { it.trim() }.distinct()

    /** For tags without a reader of their own: what the client says, up to a few lines. */
    private fun List<String>.output(): List<Detail> =
        map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("Hint:") }.take(6).map { Detail(Field.OUTPUT, it) }
}
