@file:SuppressLint("MissingPermission")
@file:Suppress("DEPRECATION")

package com.flit.share

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.net.*
import android.net.wifi.WifiNetworkSpecifier
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import java.security.SecureRandom
import java.util.UUID

private val SERVICE: UUID = UUID.fromString("7a1f0c3e-52b4-4f0e-9d0b-f117f117f117")
private val CREDENTIALS: UUID = UUID.fromString("7a1f0c3f-52b4-4f0e-9d0b-f117f117f117")

/** What the sender needs to reach the receiver. Carried by the QR code, or read over Bluetooth. */
data class Ticket(val ssid: String, val pass: String, val token: String, val name: String = "") {
    fun encode() = "flit1\n$ssid\n$pass\n$token\n$name"

    companion object {
        fun decode(text: String): Ticket? {
            val p = text.split("\n")
            return if (p.size in 4..5 && p[0] == "flit1") Ticket(p[1], p[2], p[3], p.getOrElse(4) { "" }) else null
        }

        fun random(): Ticket {
            val r = SecureRandom()
            val chars = "abcdefghjkmnpqrstuvwxyz23456789"
            fun word(n: Int) = (1..n).map { chars[r.nextInt(chars.length)] }.joinToString("")
            return Ticket("DIRECT-fl-${word(6)}", word(16), word(16))
        }

        fun randomCode() = SecureRandom().nextInt(10000).toString().padStart(4, '0')
    }
}

/** Receiver side: creates a Wi-Fi Direct group. The group owner is always 192.168.49.1. */
class HotLink(context: Context) {
    private val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager
    private val channel = manager.initialize(context, Looper.getMainLooper(), null)

    fun start(ticket: Ticket, onReady: () -> Unit, onError: (String) -> Unit) {
        // Try 5 GHz first, then let the phone choose a band.
        create(ticket, WifiP2pConfig.GROUP_OWNER_BAND_5GHZ, onReady) {
            create(ticket, WifiP2pConfig.GROUP_OWNER_BAND_AUTO, onReady) {
                onError("Could not start Wi-Fi Direct (error $it). Check that Wi-Fi is on, and on Android 12 or older that Location is on.")
            }
        }
    }

    private fun create(ticket: Ticket, band: Int, ok: () -> Unit, fail: (Int) -> Unit) {
        val config = WifiP2pConfig.Builder()
            .setNetworkName(ticket.ssid)
            .setPassphrase(ticket.pass)
            .setGroupOperatingBand(band)
            .build()
        val create = {
            manager.createGroup(channel, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = ok()
                override fun onFailure(reason: Int) = fail(reason)
            })
        }
        // Remove any old group first; it is fine if there is none.
        manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() = create()
            override fun onFailure(reason: Int) = create()
        })
    }

    fun stop() = manager.removeGroup(channel, null)
}

/** Sender side: joins the receiver's group. Android shows a one-tap confirmation. */
class Joiner(context: Context) {
    private val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var callback: ConnectivityManager.NetworkCallback? = null

    fun join(ticket: Ticket, onJoined: (Network) -> Unit, onError: (String) -> Unit) {
        stop()
        val specifier = WifiNetworkSpecifier.Builder()
            .setSsid(ticket.ssid)
            .setWpa2Passphrase(ticket.pass)
            .build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()
        var joined = false
        callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (joined) return
                joined = true
                onJoined(network)
            }

            override fun onUnavailable() = onError("Could not join the other phone")
        }.also { connectivity.requestNetwork(request, it, 45_000) }
    }

    fun stop() {
        callback?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        callback = null
    }
}

private fun adapter(context: Context): BluetoothAdapter? =
    (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

/** Receiver side: advertises the 4-digit code and hands the ticket to whoever typed it. */
class CodeBeacon(private val context: Context) {
    private var server: BluetoothGattServer? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private val advertising = object : AdvertiseCallback() {}

    fun start(code: String, ticket: Ticket): Boolean {
        val bluetooth = adapter(context)?.takeIf { it.isEnabled } ?: return false
        val le = bluetooth.bluetoothLeAdvertiser ?: return false
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val value = ticket.encode().toByteArray()
        server = manager.openGattServer(context, object : BluetoothGattServerCallback() {
            override fun onCharacteristicReadRequest(
                device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic,
            ) {
                val part = if (offset <= value.size) value.copyOfRange(offset, value.size) else ByteArray(0)
                server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, part)
            }
        }) ?: return false
        val service = BluetoothGattService(SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        service.addCharacteristic(
            BluetoothGattCharacteristic(
                CREDENTIALS,
                BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ,
            )
        )
        server?.addService(service)
        advertiser = le
        le.startAdvertising(
            AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setConnectable(true)
                .build(),
            AdvertiseData.Builder().addServiceData(ParcelUuid(SERVICE), code.toByteArray()).build(),
            advertising,
        )
        return true
    }

    fun stop() {
        runCatching { advertiser?.stopAdvertising(advertising) }
        runCatching { server?.close() }
        advertiser = null
        server = null
    }
}

/** Sender side: finds the phone advertising this code and reads its ticket. */
class CodeFinder(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var scanner: BluetoothLeScanner? = null
    private var scan: ScanCallback? = null
    private var gatt: BluetoothGatt? = null

    fun find(code: String, onTicket: (Ticket) -> Unit, onError: (String) -> Unit) {
        stop()
        val le = adapter(context)?.takeIf { it.isEnabled }?.bluetoothLeScanner
            ?: return onError("Turn on Bluetooth, or scan the QR instead")
        scanner = le
        val fail = { message: String -> main.post { stop(); onError(message) }; Unit }
        var found = false
        scan = object : ScanCallback() {
            override fun onScanResult(type: Int, result: ScanResult) {
                val data = result.scanRecord?.getServiceData(ParcelUuid(SERVICE)) ?: return
                if (found || String(data) != code) return
                found = true
                le.stopScan(this)
                gatt = result.device.connectGatt(context, false, reader(onTicket, fail), BluetoothDevice.TRANSPORT_LE)
            }

            override fun onScanFailed(errorCode: Int) = fail("Bluetooth scan failed ($errorCode)")
        }
        le.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scan)
        main.postDelayed({ stop(); onError("No phone found with code $code") }, 20_000)
    }

    private fun reader(onTicket: (Ticket) -> Unit, fail: (String) -> Unit) = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) g.discoverServices()
            else if (status != BluetoothGatt.GATT_SUCCESS) fail("Bluetooth connection failed")
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val c = g.getService(SERVICE)?.getCharacteristic(CREDENTIALS)
            if (c == null || !g.readCharacteristic(c)) fail("That phone did not answer")
        }

        // The older signature is still called on new Android versions.
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            val ticket = c.value?.let { Ticket.decode(String(it)) }
            if (status != BluetoothGatt.GATT_SUCCESS || ticket == null) return fail("Could not read the other phone")
            main.post { stop(); onTicket(ticket) }
        }
    }

    fun stop() {
        main.removeCallbacksAndMessages(null)
        scan?.let { s -> runCatching { scanner?.stopScan(s) } }
        runCatching { gatt?.close() }
        scan = null
        gatt = null
    }
}
