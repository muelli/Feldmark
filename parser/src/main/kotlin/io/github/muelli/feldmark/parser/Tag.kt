// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.parser

/** What kind of tag it is. [infoCommand] reads more about it and writes nothing. */
enum class Family(val label: String, val infoCommand: String? = null) {
    MIFARE_CLASSIC("MIFARE Classic", "hf mf info"),
    ULTRALIGHT("MIFARE Ultralight / NTAG", "hf mfu info"),
    NTAG424("NTAG 424 DNA", "hf ntag424 info"),
    DESFIRE("MIFARE DESFire", "hf mfdes info"),
    MIFARE_PLUS("MIFARE Plus", "hf mfp info"),
    SEOS("HID Seos", "hf seos info"),
    ISO14443A("ISO 14443-A", "hf 14a info"),
    ISO14443B("ISO 14443-B", "hf 14b info"),
    ISO15693("ISO 15693", "hf 15 info"),
    ICLASS("HID iCLASS / PicoPass", "hf iclass info"),
    FELICA("FeliCa", "hf felica info"),
    TOPAZ("Topaz", "hf topaz info"),
    LEGIC("LEGIC Prime", "hf legic info"),
    HF_OTHER("13.56 MHz"),
    EM410X("EM410x", "lf em 410x reader"),
    HID_PROX("HID Prox", "lf hid reader"),
    T55XX("T55xx", "lf t55xx detect"),
    LF_OTHER("125 kHz"),
}

enum class Field {
    TYPE, MANUFACTURER, ATQA, SAK, ATS, NONCE, DSFID, AFI, IC_REFERENCE, MEMORY, CREDENTIAL, CSN_RANGE, CHIP,
    CONFIGURATION, FORMAT, FACILITY_CODE, CARD_NUMBER, RAW, MODE, UID_LENGTH, GTU_MODE, OUTPUT,
}

data class Detail(val field: Field, val value: String)

/** [name] is the client's own name for the tag. [magic] says how the card can be rewritten, if the client found a way. */
data class Tag(
    val family: Family,
    val name: String,
    val id: String? = null,
    val magic: List<String> = emptyList(),
    val details: List<Detail> = emptyList(),
) {
    /** The more specific [more] replaces what the search said about the same field. */
    fun with(more: List<Detail>): Tag {
        val fields = more.map { it.field }.toSet()
        return copy(details = details.filter { it.field !in fields } + more)
    }
}

/** [complete] is false if the client did not say how the search ended. Then no tag does not mean no card. */
data class SearchResult(val tags: List<Tag>, val complete: Boolean)
