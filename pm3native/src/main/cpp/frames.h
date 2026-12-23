// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
#pragma once

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

/** Gets all bytes that the client exchanges with the Proxmark, on the client's communication thread. */
typedef void (*frame_hook_t)(bool sent, const uint8_t *data, size_t length);

/** Before the first connection. */
void set_frame_hook(frame_hook_t hook);
