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
import androidx.compose.ui.window.Dialog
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

    private var showTerminatedDialog by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        bluetoothManager = getSystemService(BluetoothManager::class.java)
            ?: throw IllegalStateException("BluetoothManager not available")
        bluetoothAdapter = bluetoothManager.adapter
        advertiser = bluetoothAdapter?.bluetoothLeAdvertiser
        scanner = bluetoothAdapter?.bluetoothLeScanner

        permissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { perms -> havePermissions.value = perms.all { it.value } }

        setContent { AppUI() }
    }

    @Composable
    fun AppUI() {
        val requiredPermissions = arrayOf(
            Manifest.permission.CAMERA,
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.VIBRATE,
            Manifest.permission.INTERNET,
            Manifest.permission.BLUETOOTH,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )

        if (!requiredPermissions.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }) {
            permissionLauncher.launch(requiredPermissions)
        } else havePermissions.value = true

        val ctx = LocalContext.current
        var fsm by remember { mutableStateOf(FSM.Start) }
        var serverButton by remember { mutableStateOf("Start Server") }
        var clientButton by remember { mutableStateOf("Start Client") }
        var qrToShow by remember { mutableStateOf("") }
        var showCamera by remember { mutableStateOf(false) }
        var msg by remember { mutableStateOf("") }

        if (showTerminatedDialog) {
            Dialog(onDismissRequest = { showTerminatedDialog = false }) {
                Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 8.dp) {
                    Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Connection Terminated")
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = {
                            showTerminatedDialog = false
                            stopAll()
                            serverButton = "Start Server"
                            clientButton = "Start Client"
                            fsm = FSM.Start
                        }) { Text("Ok") }
                    }
                }
            }
        }

        Scaffold(bottomBar = {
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
                        FSM.Start -> showCamera = true
                        FSM.Connecting -> if (clientButton != "Show QR") showCamera = true
                        FSM.Connected -> {
                            disconnectClient()
                            messages.add("Disconnected")
                            fsm = FSM.Start
                            serverButton = "Start Server"
                            clientButton = "Start Client"
                        }
                    }
                }) { Text(clientButton) }
            }
        }) { pad ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(pad)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {

                Text("Bluetooth Lab 9/10", style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.height(20.dp))

                if (qrToShow.isNotEmpty() && clientButton == "Show QR") {
                    AsyncImage(
                        model = "https://api.qrserver.com/v1/create-qr-code/?size=250x250&data=$qrToShow",
                        contentDescription = "QR Code",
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
                        messages.add("Scanning BLE for server with UUID = $scannedUUID")
                        scanForServerAndConnect(scannedUUID)
                    }
                }
            }
        }
    }

    @androidx.annotation.OptIn(ExperimentalGetImage::class)
    @OptIn(ExperimentalGetImage::class)
    @Composable
    fun CameraPreview(onUUID: (UUID) -> Unit) {
        val ctx = LocalContext.current
        AndroidView(factory = { container ->
            val view = PreviewView(container)
            val preview = Preview.Builder().build()
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build().apply {
                    setAnalyzer(ContextCompat.getMainExecutor(ctx)) { imgProxy ->
                        imgProxy.image?.let { mediaImage ->
                            val input = InputImage.fromMediaImage(mediaImage, imgProxy.imageInfo.rotationDegrees)
                            qrScanner.process(input)
                                .addOnSuccessListener { codes ->
                                    codes.firstOrNull()?.rawValue?.let { raw ->
                                        try { onUUID(UUID.fromString(raw)) } catch (_: Exception) {}
                                    }
                                }
                                .addOnCompleteListener { imgProxy.close() }
                        } ?: imgProxy.close()
                    }
                }

            val providerFuture = ProcessCameraProvider.getInstance(ctx)
            providerFuture.addListener({
                val provider = providerFuture.get()
                provider.unbindAll()
                provider.bindToLifecycle(ctx as ComponentActivity, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                preview.setSurfaceProvider(view.surfaceProvider)
            }, ContextCompat.getMainExecutor(ctx))

            view
        }, modifier = Modifier.fillMaxSize())
    }

    // — SERVER START WITH GATT CHARS —
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private fun startServer(ctx: Context) {
        if (bluetoothAdapter == null) { messages.add("Bluetooth not supported"); return }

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

        gattServer = bluetoothManager.openGattServer(ctx, object : BluetoothGattServerCallback() {
            override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                runOnUiThread {
                    when (newState) {
                        BluetoothProfile.STATE_CONNECTED -> {
                            connectedDevice = device
                            messages.add("Client connected: ${device.name ?: "Unknown"}")
                            vibrate()
                            stopAdvertising()
                        }
                        BluetoothProfile.STATE_DISCONNECTED -> showTerminatedDialog = true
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
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_ADVERTISE)
    private fun startAdvertising(uuid: UUID) {
        advertiser?.startAdvertising(
            AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY).setConnectable(true).build(),
            AdvertiseData.Builder().setIncludeDeviceName(true).addServiceUuid(ParcelUuid(uuid)).build(),
            advertiseCallback
        )
    }

    private val advertiseCallback = object : AdvertiseCallback() {}
    @RequiresPermission(Manifest.permission.BLUETOOTH_ADVERTISE)
    private fun stopAdvertising() { advertiser?.stopAdvertising(advertiseCallback) }

    // — SCAN & CONNECT CLIENT —
    @RequiresPermission(allOf=[Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT])
    private fun scanForServerAndConnect(targetUUID: UUID) {
        if (scanner == null) { messages.add("BLE scanner not available"); return }

        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(targetUUID)).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()

        scanner?.startScan(listOf(filter), settings, object : ScanCallback() {
            @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                scanner?.stopScan(this)
                val device = result.device
                messages.add("Found server device: ${device.name ?: "Unknown"} — connecting…")
                connectGattClient(device, targetUUID)
            }

            override fun onScanFailed(errorCode: Int) { messages.add("Scan failed: $errorCode") }
        })
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private fun connectGattClient(device: BluetoothDevice, uuid: UUID) {
        gattClient = device.connectGatt(this, false, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                runOnUiThread {
                    when (newState) {
                        BluetoothProfile.STATE_CONNECTED -> {
                            messages.add("Connected to server: ${device.name ?: "Unknown"}")
                            vibrate()
                            gatt.discoverServices()
                        }
                        BluetoothProfile.STATE_DISCONNECTED -> showTerminatedDialog = true
                    }
                }
            }

            @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                val service = gatt.getService(uuid)
                val outgoing = service?.getCharacteristic(outgoingUUID)
                if (outgoing != null) {
                    gatt.setCharacteristicNotification(outgoing, true)
                    messages.add("Subscribed to server messages")
                } else messages.add("Server service/characteristic not found")
            }

            override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                val msg = characteristic.value.toString(Charsets.UTF_8)
                runOnUiThread { messages.add("Server: $msg") }
            }
        })
    }

    // — SEND MESSAGE (SERVER & CLIENT) —
    private fun sendMessage(msg: String) {
        connectedDevice?.let { dev ->
            val out = gattServer?.getService(serviceUUID!!)?.getCharacteristic(outgoingUUID)
            out?.value = msg.toByteArray()
            gattServer?.notifyCharacteristicChanged(dev, out, false)
        }

        gattClient?.let { gatt ->
            val incoming = gatt.getService(serviceUUID!!)?.getCharacteristic(incomingUUID)
            incoming?.let {
                it.value = msg.toByteArray()
                gatt.writeCharacteristic(it)
            }
        }
    }

    // — CLEANUP —
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private fun stopAll() {
        stopAdvertising()
        gattServer?.close()
        gattServer = null
        disconnectClient()
        messages.clear()
        serviceUUID = null
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private fun disconnectClient() {
        gattClient?.disconnect()
        gattClient?.close()
        gattClient = null
    }

    // — VIBRATE —
    private fun vibrate() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(VibrationEffect.createOneShot(300, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                @Suppress("DEPRECATION")
                v?.vibrate(300)
            }
        } catch (_: Exception) {}
    }

    enum class FSM { Start, Connecting, Connected }
}
