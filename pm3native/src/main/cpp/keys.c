// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
#include "keys.h"

#include "comms.h"
#include "mifare/mifarehost.h"
#include "pm3_cmd.h"
#include "stop.h"

// The search for keys sends them to the Proxmark in lists. This function takes the place of the client's own (--wrap),
// divides the lists, and keeps what was found when the user stops the search.

#define ABORT_MS 1500

int __real_mf_check_keys_fast_skip(uint8_t sectorsCnt, uint8_t firstChunk, uint8_t lastChunk, uint8_t strategy, uint32_t size, uint8_t *keyBlock, sector_t *e_sector, bool verbose, const uint8_t *skip_sectors);
int __wrap_mf_check_keys_fast_skip(uint8_t sectorsCnt, uint8_t firstChunk, uint8_t lastChunk, uint8_t strategy, uint32_t size, uint8_t *keyBlock, sector_t *e_sector, bool verbose, const uint8_t *skip_sectors);

int __wrap_mf_check_keys_fast_skip(uint8_t sectorsCnt, uint8_t firstChunk, uint8_t lastChunk, uint8_t strategy, uint32_t size, uint8_t *keyBlock, sector_t *e_sector, bool verbose, const uint8_t *skip_sectors) {
    int result = PM3_ESOFT;
    for (uint32_t i = 0; i < size; i += KEYS_AT_ONCE) {
        uint32_t count = MIN(size - i, KEYS_AT_ONCE);
        bool first = firstChunk && (i == 0);
        bool last = lastChunk && (i + count == size);
        uint8_t *keys = keyBlock + (i * MIFARE_KEY_SIZE);
        result = __real_mf_check_keys_fast_skip(sectorsCnt, first, last, strategy, count, keys, e_sector, verbose, skip_sectors);
        if ((result == PM3_SUCCESS) || (result == PM3_ETIMEOUT) || (last && (result != PM3_EOPABORTED))) {
            return result;
        }
        bool aborted = result == PM3_EOPABORTED;
        if ((aborted == false) && (stopped() == false)) {
            continue;
        }
        if (aborted) {
            // The answer to the list that was stopped.
            PacketResponseNG response;
            WaitForResponseTimeout(CMD_HF_MIFARE_CHKKEYS_FAST, &response, ABORT_MS);
        }
        // The Proxmark names the keys only in its answer to the last list, so a stop would lose them. The first strategy
        // ends after one sector. Before the end of the first list, there may still be the keys of another card.
        if ((first && aborted) == false) {
            __real_mf_check_keys_fast_skip(sectorsCnt, false, true, 1, 1, keys, e_sector, false, skip_sectors);
        }
        return PM3_EOPABORTED;
    }
    return result;
}
