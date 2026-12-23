// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
#include "keys.h"

#include "mifare/mifarehost.h"
#include "pm3_cmd.h"
#include "stop.h"

// The search for keys sends them to the Proxmark in lists. This function takes the place of the client's own (--wrap)
// and divides the lists.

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
        if ((result == PM3_SUCCESS) || (result == PM3_ETIMEOUT) || (result == PM3_EOPABORTED)) {
            return result;
        }
        if (stopped()) {
            return PM3_EOPABORTED;
        }
    }
    return result;
}
