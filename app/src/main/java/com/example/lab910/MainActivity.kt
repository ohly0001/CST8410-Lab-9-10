package com.example.lab910

import android.Manifest
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.ParcelUuid
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresPermission
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import java.util.UUID

private lateinit var permissionLauncher: ActivityResultLauncher<Array<String>>
private val havePermissions = mutableStateOf(false)

class MainActivity : ComponentActivity() {

    // Bluetooth
    private lateinit var bluetoothManager: BluetoothManager
    private var bluetoothAdapter: BluetoothAdapter? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanner: BluetoothLeScanner? = null

    // GATT
    private var gattServer: BluetoothGattServer? = null
    private var gattClient: BluetoothGatt? = null
    private var connectedDevice: BluetoothDevice? = null

    // UUIDs
    private var serviceUUID: UUID? = null
    private val incomingUUID = UUID.fromString("0000180A-0000-1000-8000-00805F9B34FB")
    private val outgoingUUID = UUID.fromString("0000180B-0000-1000-8000-00805F9B34FB")

    private val messages = mutableStateListOf<String>()
    private val qrScanner by lazy { BarcodeScanning.getClient() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Initialize Bluetooth manager & adapters (safe)
        bluetoothManager = getSystemService(BluetoothManager::class.java)
            ?: throw IllegalStateException("BluetoothManager not available")
        bluetoothAdapter = bluetoothManager.adapter
        advertiser = bluetoothAdapter?.bluetoothLeAdvertiser
        scanner = bluetoothAdapter?.bluetoothLeScanner

        // Initialize permission launcher BEFORE any call to launch
        permissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { perms ->
            val ok = perms.all { it.value }
            havePermissions.value = ok
            runOnUiThread {
                if (!ok) {
                    messages.add("Required permissions were not granted.")
                } else {
                    messages.add("Permissions granted.")
                }
            }
        }

        setContent { AppUI() }
    }

    // — UI —
    @Composable
    fun AppUI() {
        val requiredPermissions =
            arrayOf(
                Manifest.permission.CAMERA, // <-- added CAMERA permission
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.VIBRATE,
                Manifest.permission.INTERNET,
                Manifest.permission.BLUETOOTH,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )

        val allPermissionsGranted = requiredPermissions.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }

        // request perms if not granted
        if (allPermissionsGranted) {
            havePermissions.value = true
            Log.d("Activity", "All required permissions are already granted.")
        } else {
            // safe to call launcher now (was uninitialized before)
            permissionLauncher.launch(requiredPermissions)
        }

        val ctx = LocalContext.current

        var fsm by remember { mutableStateOf(FSM.Start) }
        var serverButton by remember { mutableStateOf("Start Server") }
        var clientButton by remember { mutableStateOf("Start Client") }
        var qrToShow by remember { mutableStateOf("") }
        var showCamera by remember { mutableStateOf(false) }
        var msg by remember { mutableStateOf("") }

        Scaffold(
            bottomBar = {
                BottomAppBar {
                    Button(onClick = {
                        when (fsm) {
                            FSM.Start -> {
                                startServer(ctx)
                                serverButton = "Stop Server"
                                clientButton = "Show QR"
                                qrToShow = serviceUUID?.toString() ?: ""
                                messages.add("Server started with UUID: $qrToShow")
                                fsm = FSM.Connecting
                            }
                            FSM.Connecting, FSM.Connected -> {
                                stopAll()
                                serverButton = "Start Server"
                                clientButton = "Start Client"
                                qrToShow = ""
                                fsm = FSM.Start
                            }
                        }
                    }) { Text(serverButton) }

                    Spacer(Modifier.width(12.dp))

                    Button(onClick = {
                        when (fsm) {
                            FSM.Start -> {
                                // Only show camera if we have permission
                                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA)
                                    == PackageManager.PERMISSION_GRANTED
                                ) {
                                    showCamera = true
                                } else {
                                    permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                                }
                            }
                            FSM.Connecting -> {
                                if (clientButton == "Show QR") {
                                    // Just display server QR
                                } else {
                                    if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA)
                                        == PackageManager.PERMISSION_GRANTED
                                    ) {
                                        showCamera = true
                                    } else {
                                        permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                                    }
                                }
                            }
                            FSM.Connected -> {
                                disconnectClient()
                                messages.add("Disconnected.")
                                fsm = FSM.Start
                                serverButton = "Start Server"
                                clientButton = "Start Client"
                            }
                        }
                    }) { Text(clientButton) }
                }
            }
        ) { pad ->
            Column(
                Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {

                Text("Bluetooth Lab 9/10", style = MaterialTheme.typography.headlineMedium)

                Spacer(Modifier.height(20.dp))

                if (qrToShow.isNotEmpty() && clientButton == "Show QR") {
                    AsyncImage(
                        model = "https://api.qrserver.com/v1/create-qr-code/?size=250x250&data=$qrToShow",
                        contentDescription = "QR",
                        modifier = Modifier.size(250.dp)
                    )
                }

                if (fsm == FSM.Connected) {
                    OutlinedTextField(
                        value = msg,
                        onValueChange = { msg = it },
                        label = { Text("Message") },
                        modifier = Modifier.fillMaxWidth(0.8f)
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = {
                        sendMessage(msg)
                        messages.add("You: $msg")
                        msg = ""
                    }) { Text("Send") }
                }

                Spacer(Modifier.height(16.dp))

                messages.forEach { Text(it) }

                if (showCamera) {
                    CameraPreview { scannedUUID ->
                        showCamera = false
                        runOnUiThread { messages.add("Scanning BLE for server with UUID = $scannedUUID") }
                        scanForServerAndConnect(scannedUUID)
                    }
                }
            }
        }
    }

    // — CAMERA (QR SCAN) —
    @androidx.annotation.OptIn(ExperimentalGetImage::class)
    @OptIn(ExperimentalGetImage::class)
    @Composable
    fun CameraPreview(onUUID: (UUID) -> Unit) {
        val ctx = LocalContext.current

        AndroidView(
            factory = { container ->
                val view = PreviewView(container)

                val preview = Preview.Builder().build()
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build().apply {
                        setAnalyzer(ContextCompat.getMainExecutor(ctx)) { imgProxy ->
                            // make sure we always close the proxy
                            try {
                                val media = imgProxy.image
                                if (media == null) {
                                    imgProxy.close()
                                    return@setAnalyzer
                                }
                                val input = InputImage.fromMediaImage(media, imgProxy.imageInfo.rotationDegrees)

                                qrScanner.process(input)
                                    .addOnSuccessListener { codes ->
                                        codes.firstOrNull()?.rawValue?.let {
                                            try {
                                                val uuid = UUID.fromString(it)
                                                onUUID(uuid)
                                            } catch (_: Exception) {
                                                // ignore bad parse
                                            }
                                        }
                                    }
                                    .addOnFailureListener { e ->
                                        Log.w("Camera", "QR processing failed: ${e.message}")
                                    }
                                    .addOnCompleteListener {
                                        // ALWAYS close proxy after ML Kit finishes
                                        try {
                                            imgProxy.close()
                                        } catch (_: Exception) {}
                                    }
                            } catch (e: Exception) {
                                Log.w("Camera", "Analyzer exception: ${e.message}")
                                try { imgProxy.close() } catch (_: Exception) {}
                            }
                        }
                    }

                // Bind camera in a safe way
                val providerFuture = ProcessCameraProvider.getInstance(ctx)
                providerFuture.addListener({
                    try {
                        val provider = providerFuture.get()
                        provider.unbindAll()
                        provider.bindToLifecycle(
                            this@MainActivity,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            analysis
                        )
                        preview.setSurfaceProvider(view.surfaceProvider)
                    } catch (e: Exception) {
                        runOnUiThread { messages.add("Camera bind failed: ${e.message}") }
                        Log.e("Camera", "bind", e)
                    }
                }, ContextCompat.getMainExecutor(ctx))

                view
            }
        )
    }

    // — SERVER —
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private fun startServer(ctx: Context) {
        // check BLE support
        if (bluetoothAdapter == null) {
            messages.add("Bluetooth not supported on this device.")
            return
        }

        serviceUUID = UUID.randomUUID()

        val incoming = BluetoothGattCharacteristic(
            incomingUUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_WRITE or BluetoothGattCharacteristic.PERMISSION_READ
        )

        val outgoing = BluetoothGattCharacteristic(
            outgoingUUID,
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ
        )

        val service = BluetoothGattService(serviceUUID!!, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        service.addCharacteristic(incoming)
        service.addCharacteristic(outgoing)

        try {
            gattServer = bluetoothManager.openGattServer(ctx, object : BluetoothGattServerCallback() {

                override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                    runOnUiThread {
                        when (newState) {
                            BluetoothProfile.STATE_CONNECTED -> {
                                connectedDevice = device
                                messages.add("Client connected: ${device.name ?: "Unknown"}")
                                vibrate()
                            }
                            BluetoothProfile.STATE_DISCONNECTED -> {
                                messages.add("Connection Terminated")
                                stopAll()
                            }
                        }
                    }
                }

                @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
                override fun onCharacteristicWriteRequest(
                    device: BluetoothDevice, requestId: Int,
                    characteristic: BluetoothGattCharacteristic,
                    preparedWrite: Boolean, responseNeeded: Boolean,
                    offset: Int, value: ByteArray
                ) {
                    if (characteristic.uuid == incomingUUID) {
                        val msg = value.toString(Charsets.UTF_8)
                        runOnUiThread { messages.add("Client: $msg") }

                        val out = gattServer?.getService(serviceUUID!!)?.getCharacteristic(outgoingUUID)
                        out?.value = msg.toByteArray()
                        gattServer?.notifyCharacteristicChanged(device, out, false)
                    }
                }
            })

            gattServer?.addService(service)
            startAdvertising(serviceUUID!!)
        } catch (e: Exception) {
            runOnUiThread { messages.add("Failed to start server: ${e.message}") }
            Log.e("BLE", "startServer", e)
        }
    }

    private fun startAdvertising(uuid: UUID) {
        if (advertiser == null) {
            messages.add("Device does not support BLE advertising.")
            return
        }

        try {
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setConnectable(true)
                .build()

            val data = AdvertiseData.Builder()
                .setIncludeDeviceName(true)
                .addServiceUuid(ParcelUuid(uuid))
                .build()

            advertiser?.startAdvertising(settings, data, advertiseCallback)
        } catch (e: Exception) {
            runOnUiThread { messages.add("Advertising start failed: ${e.message}") }
            Log.e("BLE", "startAdvertising", e)
        }
    }

    private val advertiseCallback = object : AdvertiseCallback() {}

    @RequiresPermission(Manifest.permission.BLUETOOTH_ADVERTISE)
    private fun stopAdvertising() {
        try {
            advertiser?.stopAdvertising(advertiseCallback)
        } catch (e: Exception) {
            Log.w("BLE", "stopAdvertising failed: ${e.message}")
        }
    }

    // — CLIENT BLE SCANNING —
    @RequiresPermission(Manifest.permission.BLUETOOTH_SCAN)
    private fun scanForServerAndConnect(targetUUID: UUID) {
        if (scanner == null) {
            runOnUiThread { messages.add("BLE scanner not available.") }
            return
        }

        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(targetUUID))
            .build()

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        scanner?.startScan(listOf(filter), settings, object : ScanCallback() {
            @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
            override fun onScanResult(type: Int, result: ScanResult) {
                try {
                    scanner?.stopScan(this)
                } catch (_: Exception) {}

                val device = result.device
                runOnUiThread { messages.add("Found server device: ${device.name ?: "Unknown"} — connecting…") }

                connectGattClient(device, targetUUID)
            }

            override fun onScanFailed(errorCode: Int) {
                runOnUiThread { messages.add("Scan failed: $errorCode") }
            }
        })
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private fun connectGattClient(device: BluetoothDevice, uuid: UUID) {
        try {
            gattClient = device.connectGatt(this, false, object : BluetoothGattCallback() {

                override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                    runOnUiThread {
                        if (newState == BluetoothProfile.STATE_CONNECTED) {
                            messages.add("Connected to server: ${device.name ?: "Unknown"}")
                            vibrate()
                            gatt.discoverServices()
                        } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                            messages.add("Server disconnected")
                        }
                    }
                }

                @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
                override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                    val service = try { gatt.getService(uuid) } catch (e: Exception) { null }
                    val outgoing = service?.getCharacteristic(outgoingUUID)

                    if (outgoing != null) {
                        gatt.setCharacteristicNotification(outgoing, true)
                        runOnUiThread { messages.add("Subscribed to server messages") }
                    } else {
                        runOnUiThread { messages.add("Server service/characteristic not found") }
                    }
                }

                override fun onCharacteristicChanged(gatt: BluetoothGatt, c: BluetoothGattCharacteristic) {
                    val msg = c.value.toString(Charsets.UTF_8)
                    runOnUiThread { messages.add("Server: $msg") }
                }
            })
        } catch (e: Exception) {
            runOnUiThread { messages.add("Failed to connect to GATT: ${e.message}") }
            Log.e("BLE", "connectGattClient", e)
        }
    }

    // — SEND MESSAGE —
    private fun sendMessage(msg: String) {

        // SERVER -> CLIENT
        connectedDevice?.let { dev ->
            val out = try { gattServer?.getService(serviceUUID!!)?.getCharacteristic(outgoingUUID) } catch (e: Exception) { null }
            out?.value = msg.toByteArray()
            try {
                if (out != null) gattServer?.notifyCharacteristicChanged(dev, out, false)
            } catch (e: Exception) {
                Log.w("BLE", "notify failed: ${e.message}")
            }
        }

        // CLIENT -> SERVER
        gattClient?.let { gatt ->
            val service = try { gatt.getService(serviceUUID!!) } catch (e: Exception) { null }
            val incoming = service?.getCharacteristic(incomingUUID)
            if (incoming != null) {
                incoming.value = msg.toByteArray()
                try { gatt.writeCharacteristic(incoming) } catch (e: Exception) {
                    runOnUiThread { messages.add("Write failed: ${e.message}") }
                }
            } else {
                runOnUiThread { messages.add("Can't write: incoming characteristic not found.") }
            }
        }
    }

    // — CLEANUP —
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private fun stopAll() {
        stopAdvertising()
        try { gattServer?.close() } catch (_: Exception) {}
        gattServer = null
        disconnectClient()
        runOnUiThread { messages.clear() }
        serviceUUID = null
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private fun disconnectClient() {
        try {
            gattClient?.disconnect()
            gattClient?.close()
        } catch (_: Exception) {}
        gattClient = null
    }

    // — VIBRATE (safe across SDKs) —
    private fun vibrate() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(
                    VibrationEffect.createOneShot(300, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                @Suppress("DEPRECATION")
                v?.vibrate(300)
            }
        } catch (e: Exception) {
            Log.w("Vibrate", "vibrate failed: ${e.message}")
        }
    }

    enum class FSM { Start, Connecting, Connected }
}
