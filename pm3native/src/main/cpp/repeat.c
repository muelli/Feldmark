// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
#include "keys.h"

#include <string.h>

#include "comms.h"
#include "pm3_cmd.h"
#include "stop.h"
#include "ui.h"
#include "util_posix.h"

// A request or its answer can get lost on the way, and the Proxmark says nothing about it. The client then ends the
// hardnested attack, and waits for 24 minutes in the search for keys. These functions ask again. The linker puts them
// in the place of the client's own (--wrap), so that its source stays as it is.

// The Proxmark collects nonces for 2.9 s before it answers, and the client waits for 3.0 s. That is not enough over
// Wi-Fi and Bluetooth. After this much more, the Proxmark is idle.
#define MORE_MS 3000
#define REPEATS 3
// A short list of keys takes the Proxmark some seconds.
#define PATIENCE_MS 15000
#define ABORT_MS 1500

static struct {
    uint16_t cmd;
    uint8_t data[PM3_CMD_DATA_SIZE];
    size_t length;
    uint64_t sent;
} g_request;
static uint64_t g_patience;

void __real_SendCommandNG(uint16_t cmd, uint8_t *data, size_t len);
void __wrap_SendCommandNG(uint16_t cmd, uint8_t *data, size_t len);
bool __real_WaitForResponseTimeout(uint32_t cmd, PacketResponseNG *response, size_t ms_timeout);
bool __wrap_WaitForResponseTimeout(uint32_t cmd, PacketResponseNG *response, size_t ms_timeout);

void __wrap_SendCommandNG(uint16_t cmd, uint8_t *data, size_t len) {
    if (((cmd == CMD_HF_MIFARE_CHKKEYS_FAST) || (cmd == CMD_HF_MIFARE_ACQ_ENCRYPTED_NONCES)) && (len <= sizeof(g_request.data))) {
        g_request.cmd = cmd;
        g_request.length = len;
        memcpy(g_request.data, data, len);
        g_request.sent = msclock();
    }
    if (cmd == CMD_HF_MIFARE_CHKKEYS_FAST) {
        const mf_chkkeys_fast_t *keys = (const mf_chkkeys_fast_t *)data;
        if (keys->first_chunk || (g_patience == 0)) {
            // Other commands of the client still send more keys at once.
            g_patience = PATIENCE_MS * ((keys->key_count + KEYS_AT_ONCE - 1) / KEYS_AT_ONCE);
        }
        // Keys in the memory of the Proxmark can be any number.
        if (keys->use_flashmemory) {
            g_patience = UINT64_MAX;
        }
    }
    __real_SendCommandNG(cmd, data, len);
}

static void repeat(void) {
    __real_SendCommandNG(g_request.cmd, g_request.data, g_request.length);
    g_request.sent = msclock();
}

// To repeat a list does no harm, because the Proxmark keeps what it found. But a new one makes it leave out the rest of
// the present one, and answer twice. So it first has to stop. If it answers then, it was only slow.
static void repeat_keys(void) {
    if (msclock() - g_request.sent < g_patience) {
        return;
    }
    PrintAndLogEx(WARNING, "The Proxmark does not answer, asking again");
    PacketResponseNG response;
    __real_SendCommandNG(CMD_BREAK_LOOP, NULL, 0);
    if (__real_WaitForResponseTimeout(CMD_HF_MIFARE_CHKKEYS_FAST, &response, ABORT_MS)) {
        g_patience *= 2;
    }
    repeat();
}

static bool wait_for_nonces(PacketResponseNG *response, size_t ms_timeout) {
    for (int i = 0; __real_WaitForResponseTimeout(CMD_HF_MIFARE_ACQ_ENCRYPTED_NONCES, response, ms_timeout + MORE_MS) == false; i++) {
        if ((i == REPEATS) || IsCommunicationThreadDead() || stopped()) {
            return false;
        }
        PrintAndLogEx(WARNING, "The Proxmark does not answer, asking again");
        repeat();
    }
    return true;
}

bool __wrap_WaitForResponseTimeout(uint32_t cmd, PacketResponseNG *response, size_t ms_timeout) {
    if ((cmd == CMD_HF_MIFARE_ACQ_ENCRYPTED_NONCES) && (g_request.cmd == cmd)) {
        return wait_for_nonces(response, ms_timeout);
    }
    bool answered = __real_WaitForResponseTimeout(cmd, response, ms_timeout);
    if ((cmd == CMD_HF_MIFARE_CHKKEYS_FAST) && (g_request.cmd == cmd) && (answered == false)) {
        repeat_keys();
    }
    return answered;
}
