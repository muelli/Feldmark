// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import java.util.UUID

/** Android's Bluetooth stack behind [Gatt]. Without the permission its calls throw a SecurityException. */
@SuppressLint("MissingPermission")
class AndroidGatt(private val context: Context, address: String) : Gatt {
    private val device: BluetoothDevice =
        context.getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice(address)
    private var gatt: BluetoothGatt? = null
    private var events: Gatt.Events? = null
    private val data get() = gatt?.getService(SERVICE)?.getCharacteristic(DATA)

    override val bonded get() = device.bondState == BluetoothDevice.BOND_BONDED

    private val bondReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            @Suppress("DEPRECATION") // The new function fails on some phones with Android 13.
            if (intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) != device) return
            when (intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)) {
                BluetoothDevice.BOND_BONDED -> events?.on(GattEvent.Bonded(true))
                BluetoothDevice.BOND_NONE -> events?.on(GattEvent.Bonded(false))
            }
        }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> events?.on(GattEvent.Connected)
                BluetoothProfile.STATE_DISCONNECTED -> events?.on(GattEvent.Disconnected(status))
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            events?.on(GattEvent.Mtu(mtu, status))
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            events?.on(GattEvent.Discovered(status == BluetoothGatt.GATT_SUCCESS && data != null))
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            events?.on(GattEvent.Subscribed(status))
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            events?.on(GattEvent.Written(status))
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            events?.onNotification(value)
        }

        @Deprecated("Android 12 calls only this one")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) events?.onNotification(characteristic.value.copyOf())
        }
    }

    override fun connect(events: Gatt.Events) {
        this.events = events
        context.registerReceiver(bondReceiver, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED))
        @Suppress("DEPRECATION") // The new function does not exist on older versions.
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
    }

    override fun requestMtu(mtu: Int): Boolean {
        gatt?.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
        return gatt?.requestMtu(mtu) ?: false
    }

    override fun discover() = gatt?.discoverServices() ?: false

    @Suppress("DEPRECATION")
    override fun subscribe(): Boolean {
        val gatt = gatt ?: return false
        val data = data ?: return false
        val descriptor = data.getDescriptor(NOTIFICATIONS) ?: return false
        val on = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        if (!gatt.setCharacteristicNotification(data, true)) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return gatt.writeDescriptor(descriptor, on) == BluetoothStatusCodes.SUCCESS
        }
        descriptor.value = on
        return gatt.writeDescriptor(descriptor)
    }

    @Suppress("DEPRECATION")
    override fun write(bytes: ByteArray): Boolean {
        val gatt = gatt ?: return false
        val data = data ?: return false
        val type = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return gatt.writeCharacteristic(data, bytes, type) == BluetoothStatusCodes.SUCCESS
        }
        data.writeType = type
        data.value = bytes
        return gatt.writeCharacteristic(data)
    }

    override fun bond() = device.createBond()

    override fun close() {
        val gatt = gatt ?: return
        this.gatt = null
        events = null
        context.unregisterReceiver(bondReceiver)
        gatt.disconnect()
        gatt.close()
    }

    companion object {
        val SERVICE: UUID = UUID.fromString("0000ae86-0000-1000-8000-00805f9b34fb")
        private val DATA = UUID.fromString("0000ae88-0000-1000-8000-00805f9b34fb")
        private val NOTIFICATIONS = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
