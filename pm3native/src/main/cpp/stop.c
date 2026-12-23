// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
#include "stop.h"

#include "pm3_cmd.h"
#include "ui.h"
#include "util.h"

// `hf mf autopwn` goes on with the next attack after a stop, because only some of its steps ask for one. With these
// functions in the place of the client's own (--wrap), no attack starts after a stop. The client then ends the command,
// and has already named all keys that it found.

// The app reports a stop on every second call only, see bridge.c.
bool stopped(void) {
    if (kbd_enter_pressed() || kbd_enter_pressed()) {
        PrintAndLogEx(WARNING, "aborted via keyboard");
        return true;
    }
    return false;
}

int __real_mf_nested(uint8_t blockNo, uint8_t keyType, uint8_t *key, uint8_t trgBlockNo, uint8_t trgKeyType, uint8_t *resultKey, bool calibrate);
int __wrap_mf_nested(uint8_t blockNo, uint8_t keyType, uint8_t *key, uint8_t trgBlockNo, uint8_t trgKeyType, uint8_t *resultKey, bool calibrate);
int __real_mf_static_nested(uint8_t blockNo, uint8_t keyType, uint8_t *key, uint8_t trgBlockNo, uint8_t trgKeyType, uint8_t *resultKey, bool forceDetectDist);
int __wrap_mf_static_nested(uint8_t blockNo, uint8_t keyType, uint8_t *key, uint8_t trgBlockNo, uint8_t trgKeyType, uint8_t *resultKey, bool forceDetectDist);
int __real_mfnestedhard(uint8_t blockNo, uint8_t keyType, uint8_t *key, uint8_t trgBlockNo, uint8_t trgKeyType, uint8_t *trgkey, bool nonce_file_read, bool nonce_file_write, bool slow, int tests, uint64_t *foundkey, char *filename);
int __wrap_mfnestedhard(uint8_t blockNo, uint8_t keyType, uint8_t *key, uint8_t trgBlockNo, uint8_t trgKeyType, uint8_t *trgkey, bool nonce_file_read, bool nonce_file_write, bool slow, int tests, uint64_t *foundkey, char *filename);

int __wrap_mf_nested(uint8_t blockNo, uint8_t keyType, uint8_t *key, uint8_t trgBlockNo, uint8_t trgKeyType, uint8_t *resultKey, bool calibrate) {
    return stopped() ? PM3_EOPABORTED : __real_mf_nested(blockNo, keyType, key, trgBlockNo, trgKeyType, resultKey, calibrate);
}

int __wrap_mf_static_nested(uint8_t blockNo, uint8_t keyType, uint8_t *key, uint8_t trgBlockNo, uint8_t trgKeyType, uint8_t *resultKey, bool forceDetectDist) {
    return stopped() ? PM3_EOPABORTED : __real_mf_static_nested(blockNo, keyType, key, trgBlockNo, trgKeyType, resultKey, forceDetectDist);
}

int __wrap_mfnestedhard(uint8_t blockNo, uint8_t keyType, uint8_t *key, uint8_t trgBlockNo, uint8_t trgKeyType, uint8_t *trgkey, bool nonce_file_read, bool nonce_file_write, bool slow, int tests, uint64_t *foundkey, char *filename) {
    return stopped() ? PM3_EOPABORTED : __real_mfnestedhard(blockNo, keyType, key, trgBlockNo, trgKeyType, trgkey, nonce_file_read, nonce_file_write, slow, tests, foundkey, filename);
}
