/*
 * WHAT: Wakes the tutor when the phone connects to a car's hands-free, so it can ask "Ready?".
 * HOW: A Bluetooth connection is one of the few events the system still delivers to an app that
 * is not running, and it lets the app start its service. The service then waits until Android
 * Auto really shows on the car screen; another hands-free device alone never starts a session.
 */
package com.flux.englishtutor.car

import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class CarBluetoothReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BluetoothDevice.ACTION_ACL_CONNECTED) return
        @Suppress("DEPRECATION")
        val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
        // Без разрешения «Устройства поблизости» класс устройства неизвестен: это могут быть наушники
        // или часы, поэтому приложение не будится и «экран машины» не ждёт.
        val deviceClass = try {
            device?.bluetoothClass?.deviceClass
        } catch (e: SecurityException) {
            null
        }
        if (deviceClass == null || deviceClass !in CAR_CLASSES) return
        TutorService.carConnected(context)
    }

    private companion object {
        val CAR_CLASSES = setOf(
            BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO,
            BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE,
        )
    }
}
