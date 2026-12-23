// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
#include "frames.h"

#include "pm3_cmd.h"
#include "uart/uart.h"

// Over Wi-Fi, the client talks to the Proxmark by itself. These functions show the app what it says. The linker puts
// them in the place of the client's own (--wrap).

static frame_hook_t g_hook;

int __real_uart_send(const serial_port sp, const uint8_t *pbtTx, const uint32_t len);
int __wrap_uart_send(const serial_port sp, const uint8_t *pbtTx, const uint32_t len);
int __real_uart_receive(const serial_port sp, uint8_t *pbtRx, uint32_t pszMaxRxLen, uint32_t *pszRxLen);
int __wrap_uart_receive(const serial_port sp, uint8_t *pbtRx, uint32_t pszMaxRxLen, uint32_t *pszRxLen);

void set_frame_hook(frame_hook_t hook) {
    g_hook = hook;
}

int __wrap_uart_send(const serial_port sp, const uint8_t *pbtTx, const uint32_t len) {
    if (g_hook != NULL) {
        g_hook(true, pbtTx, len);
    }
    return __real_uart_send(sp, pbtTx, len);
}

int __wrap_uart_receive(const serial_port sp, uint8_t *pbtRx, uint32_t pszMaxRxLen, uint32_t *pszRxLen) {
    int result = __real_uart_receive(sp, pbtRx, pszMaxRxLen, pszRxLen);
    // The client asks all the time, mostly for nothing.
    if ((g_hook != NULL) && (result == PM3_SUCCESS) && (*pszRxLen > 0)) {
        g_hook(false, pbtRx, *pszRxLen);
    }
    return result;
}
