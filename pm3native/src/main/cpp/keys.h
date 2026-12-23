// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
#pragma once

/**
 * The client sends 255 keys at once, in seven Bluetooth packets. If one gets lost, the Proxmark drops the rest. So many
 * fit into one packet of 253 bytes. The user also sees more often how far the search is.
 */
#define KEYS_AT_ONCE 38
