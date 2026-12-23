// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
#include "comms.h"
#include "pm3_cmd.h"

// For the hardnested attack, the Proxmark collects nonces for 2.9 s before it answers. The client waits for 3.0 s,
// without an allowance for the way through the air, so over Wi-Fi and Bluetooth the attack ended with "No response".
// The linker puts this function in the place of the client's own (--wrap), so that its source stays as it is.
#define MORE_MS 3000

bool __real_WaitForResponseTimeout(uint32_t cmd, PacketResponseNG *response, size_t ms_timeout);
bool __wrap_WaitForResponseTimeout(uint32_t cmd, PacketResponseNG *response, size_t ms_timeout);

bool __wrap_WaitForResponseTimeout(uint32_t cmd, PacketResponseNG *response, size_t ms_timeout) {
    if (cmd == CMD_HF_MIFARE_ACQ_ENCRYPTED_NONCES) {
        ms_timeout += MORE_MS;
    }
    return __real_WaitForResponseTimeout(cmd, response, ms_timeout);
}
