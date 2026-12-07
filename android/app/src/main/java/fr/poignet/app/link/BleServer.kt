package fr.poignet.app.link

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import fr.poignet.app.data.Journal
import fr.poignet.core.Chunker
import fr.poignet.core.Reassembler
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Serveur GATT : le téléphone annonce un service BLE, l'app montre (centrale CoreBluetooth) s'y connecte
 * quand elle est active. Pas d'appairage Bluetooth système : l'authentification est assurée par le
 * chiffrement AES-GCM des enveloppes (clé du QR code).
 *
 * Envoi par indications (accusées au niveau ATT) un fragment à la fois : fiable même pour de gros messages.
 */
@SuppressLint("MissingPermission") // Les autorisations sont vérifiées par LinkService avant start().
class BleServer(
    private val ctx: Context,
    private val onMessage: (ByteArray) -> Unit,
    private val onLinkChange: (connected: Boolean, subscribed: Boolean) -> Unit,
    /** Des fragments n'ont pas pu partir : les messages correspondants doivent être renvoyés. */
    private val onSendFailed: () -> Unit = {},
) {
    companion object {
        val SERVICE: UUID = UUID.fromString("8a3f0001-5c1e-4b7d-9a2e-706f69676e74")
        val TX: UUID = UUID.fromString("8a3f0002-5c1e-4b7d-9a2e-706f69676e74") // téléphone -> montre (indicate)
        val RX: UUID = UUID.fromString("8a3f0003-5c1e-4b7d-9a2e-706f69676e74") // montre -> téléphone (write)
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private val manager = ctx.getSystemService(BluetoothManager::class.java)
    private var server: BluetoothGattServer? = null
    private var tx: BluetoothGattCharacteristic? = null
    @Volatile private var device: BluetoothDevice? = null
    @Volatile var subscribed = false
        private set
    private var mtu = 23
    /** MTU négocié par appareil (la négociation précède l'abonnement). */
    private val mtuByAddress = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val reassembler = Reassembler()
    private val outChunks = ConcurrentLinkedQueue<ByteArray>()
    @Volatile private var inFlight = false
    private var msgId = 0
    private var advertising = false

    val isReady get() = device != null && subscribed

    fun start(): Boolean {
        val adapter = manager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            Journal.w("ble", "Bluetooth désactivé")
            return false
        }
        if (server == null) {
            server = manager.openGattServer(ctx, callback) ?: return false.also { Journal.e("ble", "ouverture du serveur GATT impossible") }
            val svc = BluetoothGattService(SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
            tx = BluetoothGattCharacteristic(TX, BluetoothGattCharacteristic.PROPERTY_INDICATE, BluetoothGattCharacteristic.PERMISSION_READ).apply {
                addDescriptor(BluetoothGattDescriptor(CCCD, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE))
            }
            svc.addCharacteristic(tx)
            svc.addCharacteristic(
                BluetoothGattCharacteristic(
                    RX,
                    BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                    BluetoothGattCharacteristic.PERMISSION_WRITE,
                ),
            )
            server?.addService(svc)
        }
        startAdvertising()
        return true
    }

    private fun startAdvertising() {
        if (advertising) return
        val adv = manager?.adapter?.bluetoothLeAdvertiser ?: return
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED) // compromis latence/batterie
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        val data = AdvertiseData.Builder().setIncludeDeviceName(false).addServiceUuid(ParcelUuid(SERVICE)).build()
        adv.startAdvertising(settings, data, advCallback)
    }

    private val advCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            advertising = true
            Journal.i("ble", "annonce BLE active")
        }

        override fun onStartFailure(errorCode: Int) {
            advertising = errorCode == ADVERTISE_FAILED_ALREADY_STARTED
            Journal.e("ble", "échec de l'annonce BLE (code $errorCode)")
        }
    }

    fun stop() {
        runCatching { manager?.adapter?.bluetoothLeAdvertiser?.stopAdvertising(advCallback) }
        advertising = false
        runCatching { server?.close() }
        server = null
        device = null
        subscribed = false
        outChunks.clear()
    }

    /** Met un message scellé en file d'envoi BLE. */
    fun send(envelope: ByteArray): Boolean {
        if (!isReady) return false
        msgId = (msgId + 1) and 0xff
        Chunker.split(envelope, maxOf(20, mtu - 3), msgId).forEach { outChunks.add(it) }
        pump()
        return true
    }

    @Synchronized
    private fun pump() {
        if (inFlight) return
        val d = device ?: return
        val c = tx ?: return
        val chunk = outChunks.poll() ?: return
        inFlight = true
        val ok = if (Build.VERSION.SDK_INT >= 33) {
            server?.notifyCharacteristicChanged(d, c, true, chunk) == android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            c.value = chunk
            @Suppress("DEPRECATION")
            server?.notifyCharacteristicChanged(d, c, true) == true
        }
        if (!ok) {
            inFlight = false
            Journal.w("ble", "échec d'indication, renvoi des messages non accusés")
            outChunks.clear()
            onSendFailed()
        }
    }

    private val callback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(dev: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                // N'importe quel appareil à proximité peut se connecter à une annonce BLE : la montre n'est
                // retenue qu'au moment où elle s'abonne aux indications (voir onDescriptorWriteRequest).
                Journal.d("ble", "connexion BLE entrante")
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                mtuByAddress.remove(dev.address)
                if (dev.address != device?.address) return
                device = null
                subscribed = false
                inFlight = false
                outChunks.clear()
                Journal.i("ble", "montre déconnectée (statut $status)")
                onLinkChange(false, false)
                advertising = false
                startAdvertising() // Android peut couper l'annonce à la connexion
            }
        }

        override fun onMtuChanged(dev: BluetoothDevice, newMtu: Int) {
            mtuByAddress[dev.address] = newMtu
            if (device != null && dev.address != device?.address) return
            mtu = newMtu
            Journal.d("ble", "MTU = $newMtu")
        }

        override fun onDescriptorWriteRequest(
            dev: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            if (descriptor.uuid == CCCD) {
                val on = value != null && value.isNotEmpty() && value[0].toInt() != 0
                if (on) {
                    if (device?.address != dev.address) { mtu = mtuByAddress[dev.address] ?: 23; outChunks.clear(); inFlight = false }
                    device = dev
                    Journal.i("ble", "montre connectée en BLE")
                } else if (dev.address != device?.address) {
                    if (responseNeeded) server?.sendResponse(dev, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                    return
                }
                subscribed = on
                onLinkChange(true, subscribed)
            }
            if (responseNeeded) server?.sendResponse(dev, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
        }

        override fun onCharacteristicWriteRequest(
            dev: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            if (characteristic.uuid == RX && value != null && !preparedWrite) {
                reassembler.push(value)?.let { onMessage(it) }
                if (responseNeeded) server?.sendResponse(dev, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            } else if (responseNeeded) {
                server?.sendResponse(dev, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, 0, null)
            }
        }

        override fun onNotificationSent(dev: BluetoothDevice, status: Int) {
            inFlight = false
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Journal.w("ble", "indication non confirmée ($status)")
                outChunks.clear()
                onSendFailed()
                return
            }
            pump()
        }
    }
}
