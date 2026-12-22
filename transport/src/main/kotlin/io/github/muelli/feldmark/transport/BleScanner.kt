// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import io.github.muelli.feldmark.log.Log
import java.io.Closeable

data class FoundProxmark(val address: String, val name: String)

/** Finds Proxmarks in range by the service that their wireless module advertises. The name can be changed. */
fun interface ProxmarkScanner {
    /** Null if Bluetooth is off or missing. Closing the result ends the search. */
    fun start(onFound: (FoundProxmark) -> Unit): Closeable?
}

@SuppressLint("MissingPermission")
class BleScanner(private val context: Context) : ProxmarkScanner {
    override fun start(onFound: (FoundProxmark) -> Unit): Closeable? {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        val scanner = adapter?.bluetoothLeScanner ?: return null
        val callback = object : ScanCallback() {
            override fun onScanResult(type: Int, result: ScanResult) {
                val name = result.scanRecord?.deviceName ?: result.device.name
                Log.trace(TAG) { "found ${result.device.address}, name $name, ${result.rssi} dBm" }
                onFound(FoundProxmark(result.device.address, name.orEmpty()))
            }

            override fun onScanFailed(error: Int) = Log.error(TAG) { "search failed: $error" }
        }
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(AndroidGatt.SERVICE)).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        Log.debug(TAG) { "search" }
        scanner.startScan(listOf(filter), settings, callback)
        return Closeable {
            Log.debug(TAG) { "search ends" }
            // It fails if Bluetooth was turned off meanwhile.
            if (adapter.isEnabled) scanner.stopScan(callback)
        }
    }

    private companion object {
        const val TAG = "Scanner"
    }
}
