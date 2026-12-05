package de.dennisguse.opentracks.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Byte pipe to an ELM327: Bluetooth SPP, BLE GATT, Wi-Fi TCP or the built-in simulator. */
interface ObdTransport : Closeable {
    @Throws(IOException::class)
    fun open()

    @Throws(IOException::class)
    fun write(text: String)

    /** Reads until the ELM prompt '>' or [timeoutMs]; returns what arrived (may lack the prompt). */
    @Throws(IOException::class)
    fun readUntilPrompt(timeoutMs: Long): String
}

/** Shared prompt-reading loop over an InputStream that has no read timeout of its own. */
abstract class StreamTransport : ObdTransport {
    protected var input: InputStream? = null
    protected var output: OutputStream? = null

    override fun write(text: String) {
        val out = output ?: throw IOException("Não conectado")
        // drop stale bytes from a previous timed-out command
        input?.let { while (it.available() > 0) it.read(ByteArray(it.available())) }
        out.write(text.toByteArray(Charsets.US_ASCII))
        out.flush()
    }

    override fun readUntilPrompt(timeoutMs: Long): String {
        val inp = input ?: throw IOException("Não conectado")
        val buf = StringBuilder()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (inp.available() > 0) {
                val c = inp.read()
                if (c < 0) throw IOException("Conexão encerrada pelo adaptador")
                if (c == '>'.code) return buf.toString()
                if (c != 0) buf.append(c.toChar())
            } else {
                Thread.sleep(5)
            }
        }
        return buf.toString()
    }
}

/** Classic Bluetooth (most ELM327 v1.5/v2.1 clones): RFCOMM serial port profile. */
@SuppressLint("MissingPermission")
class BluetoothClassicTransport(private val context: Context, private val address: String) : StreamTransport() {
    private var socket: BluetoothSocket? = null

    override fun open() {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: throw IOException("Bluetooth indisponível")
        if (!adapter.isEnabled) throw IOException("Bluetooth desligado")
        runCatching { adapter.cancelDiscovery() }
        val device = adapter.getRemoteDevice(address)
        // Clones differ: the secure socket works on most, some only accept insecure or channel 1.
        val attempts = listOf<(BluetoothDevice) -> BluetoothSocket>(
            { it.createRfcommSocketToServiceRecord(SPP) },
            { it.createInsecureRfcommSocketToServiceRecord(SPP) },
            { it.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType).invoke(it, 1) as BluetoothSocket }
        )
        var last: Exception? = null
        for (make in attempts) {
            val s = runCatching { make(device) }.getOrElse { last = it as? Exception; null } ?: continue
            try {
                s.connect()
                socket = s
                input = s.inputStream
                output = s.outputStream
                return
            } catch (e: IOException) {
                last = e
                runCatching { s.close() }
            }
        }
        throw IOException("Não foi possível conectar ao adaptador: ${last?.message ?: "sem resposta"}")
    }

    override fun close() {
        runCatching { socket?.close() }
        socket = null; input = null; output = null
    }

    companion object {
        val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}

/** Wi-Fi ELM327: TCP to the adapter's own network, bound to Wi-Fi so it does not leak to mobile data. */
class WifiTransport(private val context: Context, private val host: String, private val port: Int) : StreamTransport() {
    private var socket: Socket? = null

    override fun open() {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        val wifi = cm?.allNetworks?.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
            ?: throw IOException("Conecte o celular à rede Wi-Fi do adaptador")
        val s = wifi.socketFactory.createSocket()
        try {
            s.connect(InetSocketAddress(host, port), 5000)
        } catch (e: IOException) {
            runCatching { s.close() }
            throw IOException("Sem resposta de $host:$port")
        }
        socket = s
        input = s.getInputStream()
        output = s.getOutputStream()
    }

    override fun close() {
        runCatching { socket?.close() }
        socket = null; input = null; output = null
    }
}

/** BLE ELM327 clones (Vgate, Veepeak BLE…): one notify and one write characteristic in a vendor service. */
@SuppressLint("MissingPermission")
class BleTransport(private val context: Context, private val address: String) : ObdTransport {
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private val rx = ByteArrayOutputStream()
    private val lock = Object()
    @Volatile private var disconnected = false
    private val ready = CountDownLatch(1)
    @Volatile private var setupError: String? = null
    @Volatile private var writeDone = CountDownLatch(1)

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                disconnected = true
                setupError = setupError ?: "Adaptador desconectou (código $status)"
                ready.countDown()
                synchronized(lock) { lock.notifyAll() }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val pair = findSerialPair(g)
            if (pair == null) {
                setupError = "Serviço serial do adaptador não encontrado"
                ready.countDown(); return
            }
            val (notify, write) = pair
            writeChar = write
            g.setCharacteristicNotification(notify, true)
            val cccd = notify.getDescriptor(CCCD)
            if (cccd == null) { ready.countDown(); return }
            val value = if (notify.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0)
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(cccd, value)
            } else {
                @Suppress("DEPRECATION")
                cccd.value = value
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            ready.countDown()
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            writeDone.countDown()
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            synchronized(lock) { rx.write(value); lock.notifyAll() }
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
            @Suppress("DEPRECATION")
            val v = c.value ?: return
            synchronized(lock) { rx.write(v); lock.notifyAll() }
        }
    }

    override fun open() {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: throw IOException("Bluetooth indisponível")
        if (!adapter.isEnabled) throw IOException("Bluetooth desligado")
        val device = adapter.getRemoteDevice(address)
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        if (!ready.await(15, TimeUnit.SECONDS)) {
            close(); throw IOException("O adaptador BLE não respondeu")
        }
        setupError?.let { close(); throw IOException(it) }
        if (writeChar == null) { close(); throw IOException("Serviço serial do adaptador não encontrado") }
    }

    override fun write(text: String) {
        val g = gatt ?: throw IOException("Não conectado")
        val c = writeChar ?: throw IOException("Não conectado")
        if (disconnected) throw IOException("Adaptador desconectou")
        synchronized(lock) { rx.reset() }
        val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        text.toByteArray(Charsets.US_ASCII).toList().chunked(20).forEach { chunk ->
            writeDone = CountDownLatch(1)
            val bytes = chunk.toByteArray()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(c, bytes, type)
            } else {
                @Suppress("DEPRECATION")
                c.writeType = type
                @Suppress("DEPRECATION")
                c.value = bytes
                @Suppress("DEPRECATION")
                g.writeCharacteristic(c)
            }
            writeDone.await(1, TimeUnit.SECONDS)
        }
    }

    override fun readUntilPrompt(timeoutMs: Long): String {
        val deadline = System.currentTimeMillis() + timeoutMs
        synchronized(lock) {
            while (true) {
                val text = rx.toString(Charsets.US_ASCII.name())
                val p = text.indexOf('>')
                if (p >= 0) return text.substring(0, p)
                if (disconnected) throw IOException("Adaptador desconectou")
                val left = deadline - System.currentTimeMillis()
                if (left <= 0) return text
                lock.wait(left)
            }
        }
    }

    override fun close() {
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
    }

    private fun findSerialPair(g: BluetoothGatt): Pair<BluetoothGattCharacteristic, BluetoothGattCharacteristic>? {
        val services = g.services.filterNot { it.uuid.toString().substring(4, 8).lowercase() in STANDARD_SERVICES }
        // known vendor layouts first (FFF0: FFF1 notify / FFF2 write; FFE0: FFE1 both), then anything that fits
        val ordered = services.sortedBy { s -> KNOWN_SERVICES.indexOf(s.uuid.toString().substring(4, 8).lowercase()).let { if (it < 0) 99 else it } }
        for (s in ordered) {
            val notify = s.characteristics.firstOrNull {
                it.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
            } ?: continue
            val write = s.characteristics.firstOrNull {
                it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
            } ?: continue
            return notify to write
        }
        return null
    }

    companion object {
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private val STANDARD_SERVICES = setOf("1800", "1801", "180a", "180f")
        private val KNOWN_SERVICES = listOf("fff0", "ffe0", "18f0")
    }
}
