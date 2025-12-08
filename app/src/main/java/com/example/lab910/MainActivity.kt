package com.example.lab910

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.Context
import android.os.Bundle
import android.os.ParcelUuid
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.RequiresPermission
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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

class MainActivity : ComponentActivity() {

    private lateinit var bluetoothManager: BluetoothManager
    private var bluetoothAdapter: BluetoothAdapter? = null
    private var bluetoothLeAdvertiser: BluetoothLeAdvertiser? = null
    private var gattServer: BluetoothGattServer? = null
    private var connectedDevice: BluetoothDevice? = null
    private var gattClient: BluetoothGatt? = null

    private var serviceUUID: UUID? = null
    private val incomingUUID = UUID.fromString("0000180A-0000-1000-8000-00805F9B34FB")
    private val outgoingUUID = UUID.fromString("0000180B-0000-1000-8000-00805F9B34FB")

    private val scanner by lazy { BarcodeScanning.getClient() }
    private val logMessages = mutableStateListOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        bluetoothManager = getSystemService(BluetoothManager::class.java)
        bluetoothAdapter = bluetoothManager.adapter
        bluetoothLeAdvertiser = bluetoothAdapter?.bluetoothLeAdvertiser

        setContent { LabApp() }
    }

    @Composable
    fun LabApp() {
        val context = LocalContext.current
        var fsmState by remember { mutableStateOf(FSMState.Start) }
        var serverButtonText by remember { mutableStateOf("Start Server") }
        var clientButtonText by remember { mutableStateOf("Start Client") }
        var qrUUID by remember { mutableStateOf("") }
        var inputMessage by remember { mutableStateOf("") }
        var showCamera by remember { mutableStateOf(false) }

        Scaffold(
            bottomBar = {
                BottomAppBar {
                    // Server Button
                    Button(onClick = {
                        when (fsmState) {
                            FSMState.Start -> {
                                if (serverButtonText == "Start Server") {
                                    startServer(context) { uuid ->
                                        serviceUUID = uuid
                                        qrUUID = uuid.toString()
                                        logMessages.add("Server started: $uuid")
                                        serverButtonText = "Stop Server"
                                        clientButtonText = "Show QR"
                                        fsmState = FSMState.Connecting
                                    }
                                }
                            }
                            FSMState.Connected, FSMState.Connecting -> {
                                resetUIState()
                                serverButtonText = "Start Server"
                                clientButtonText = "Start Client"
                                fsmState = FSMState.Start
                            }
                        }
                    }) { Text(serverButtonText) }

                    Spacer(modifier = Modifier.width(16.dp))

                    // Client Button
                    Button(onClick = {
                        when (fsmState) {
                            FSMState.Start -> showCamera = true
                            FSMState.Connecting -> {
                                if (clientButtonText == "Show QR") {
                                    qrUUID = serviceUUID?.toString().orEmpty()
                                } else {
                                    showCamera = true
                                }
                            }
                            FSMState.Connected -> {
                                disconnectClient()
                                resetUIState()
                                serverButtonText = "Start Server"
                                clientButtonText = "Start Client"
                                fsmState = FSMState.Start
                            }
                        }
                    }) { Text(clientButtonText) }
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Welcome to Lab 9/10", style = MaterialTheme.typography.headlineMedium)
                Spacer(modifier = Modifier.height(24.dp))

                if (qrUUID.isNotEmpty() && clientButtonText == "Show QR") {
                    AsyncImage(
                        model = "https://api.qrserver.com/v1/create-qr-code/?size=200x200&data=$qrUUID",
                        contentDescription = "Server QR Code",
                        modifier = Modifier.size(200.dp)
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                }

                if (fsmState == FSMState.Connected) {
                    OutlinedTextField(
                        value = inputMessage,
                        onValueChange = { inputMessage = it },
                        label = { Text("Enter Message") },
                        modifier = Modifier.fillMaxWidth(0.8f)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(onClick = {
                        sendMessageToPeer(inputMessage)
                        logMessages.add("You sent: $inputMessage")
                        inputMessage = ""
                    }) { Text("Send") }
                    Spacer(modifier = Modifier.height(16.dp))
                }

                logMessages.forEach { Text(it) }

                if (showCamera) CameraPreview { uuid ->
                    showCamera = false
                    connectToServer(context, uuid) { deviceName ->
                        logMessages.add("Connected to $deviceName")
                        vibrateDevice()
                        fsmState = FSMState.Connected
                    }
                }
            }
        }
    }

    @androidx.annotation.OptIn(ExperimentalGetImage::class)
    @OptIn(ExperimentalGetImage::class)
    @Composable
    fun CameraPreview(onUUIDDetected: (UUID) -> Unit) {
        val context = LocalContext.current
        val cameraProviderFuture = remember { ProcessCameraProvider.getInstance(context) }

        AndroidView(
            factory = { ctx ->
                PreviewView(ctx).apply {
                    val preview = Preview.Builder().build()
                    cameraProviderFuture.get().bindToLifecycle(
                        this@MainActivity,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        ImageAnalysis.Builder().build().apply {
                            setAnalyzer(ContextCompat.getMainExecutor(ctx)) { imageProxy ->
                                val mediaImage = imageProxy.image
                                if (mediaImage != null) {
                                    val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
                                    scanner.process(image)
                                        .addOnSuccessListener { barcodes ->
                                            barcodes.forEach { barcode ->
                                                barcode.rawValue?.takeIf { it.isNotBlank() }?.let { text ->
                                                    try { onUUIDDetected(UUID.fromString(text)) } catch (_: Exception) {}
                                                }
                                            }
                                        }
                                        .addOnCompleteListener { imageProxy.close() }
                                } else imageProxy.close()
                            }
                        }
                    )
                }
            }
        )
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private fun startServer(context: Context, onStarted: (UUID) -> Unit) {
        val uuid = UUID.randomUUID()
        serviceUUID = uuid

        val incomingChar = BluetoothGattCharacteristic(
            incomingUUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_WRITE or BluetoothGattCharacteristic.PERMISSION_READ
        )

        val outgoingChar = BluetoothGattCharacteristic(
            outgoingUUID,
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ
        )

        val gattService = BluetoothGattService(uuid, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
            addCharacteristic(incomingChar)
            addCharacteristic(outgoingChar)
        }

        gattServer = bluetoothManager.openGattServer(context, object : BluetoothGattServerCallback() {
            override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                runOnUiThread {
                    when (newState) {
                        BluetoothProfile.STATE_CONNECTED -> {
                            connectedDevice = device
                            logMessages.add("Connected to ${device.name ?: "Unknown"} with UUID $uuid")
                            stopAdvertising()
                            vibrateDevice()
                        }
                        BluetoothProfile.STATE_DISCONNECTED -> {
                            logMessages.add("Connection Terminated")
                            resetUIState()
                        }
                    }
                }
            }

            override fun onCharacteristicWriteRequest(
                device: BluetoothDevice,
                requestId: Int,
                characteristic: BluetoothGattCharacteristic,
                preparedWrite: Boolean,
                responseNeeded: Boolean,
                offset: Int,
                value: ByteArray
            ) {
                if (characteristic.uuid == incomingUUID) {
                    val msg = value.toString(Charsets.UTF_8)
                    runOnUiThread { logMessages.add("Client sent: $msg") }
                    // Echo to outgoing characteristic
                    gattServer?.getService(uuid)?.getCharacteristic(outgoingUUID)?.let { outChar ->
                        outChar.value = msg.toByteArray()
                        gattServer?.notifyCharacteristicChanged(device, outChar, false)
                    }
                }
            }
        })

        gattServer?.addService(gattService)
        startAdvertising(uuid)
        onStarted(uuid)
    }

    private fun startAdvertising(uuid: UUID) {
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setConnectable(true)
            .setTimeout(0)
            .build()

        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(true)
            .addServiceUuid(ParcelUuid(uuid))
            .build()

        bluetoothLeAdvertiser?.startAdvertising(settings, data, object : AdvertiseCallback() {})
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_ADVERTISE)
    private fun stopAdvertising() {
        bluetoothLeAdvertiser?.stopAdvertising(object : AdvertiseCallback() {})
    }

    private fun sendMessageToPeer(msg: String) {
        val uuid = serviceUUID ?: return

        connectedDevice?.let { device ->
            gattServer?.getService(uuid)?.getCharacteristic(outgoingUUID)?.let { characteristic ->
                characteristic.value = msg.toByteArray()
                gattServer?.notifyCharacteristicChanged(device, characteristic, false)
            }
        }

        gattClient?.let { client ->
            client.getService(uuid)?.getCharacteristic(incomingUUID)?.let { characteristic ->
                characteristic.value = msg.toByteArray()
                client.writeCharacteristic(characteristic)
            }
        }
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private fun connectToServer(context: Context, uuid: UUID, onConnected: (String) -> Unit) {
        val device = bluetoothAdapter?.bondedDevices?.firstOrNull { it.name == "YourServerName" } ?: return

        gattClient = device.connectGatt(context, false, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                runOnUiThread {
                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        gatt.discoverServices()
                        onConnected(device.name ?: "Unknown")
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        logMessages.add("Connection Terminated")
                        resetUIState()
                    }
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                gatt.getService(uuid)?.getCharacteristic(outgoingUUID)?.let { outgoing ->
                    gatt.setCharacteristicNotification(outgoing, true)
                }
            }

            override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                runOnUiThread {
                    logMessages.add("Server sent: ${characteristic.value.toString(Charsets.UTF_8)}")
                }
            }
        })
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_ADVERTISE)
    private fun resetUIState() {
        stopServer()
        logMessages.clear()
        serviceUUID = null
        connectedDevice = null
        gattClient = null
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_ADVERTISE)
    private fun stopServer() {
        stopAdvertising()
        gattServer?.close()
        gattServer = null
        disconnectClient()
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    private fun disconnectClient() {
        gattClient?.disconnect()
        gattClient?.close()
        gattClient = null
        connectedDevice = null
    }

    @RequiresPermission(Manifest.permission.VIBRATE)
    private fun vibrateDevice() {
        val vibratorManager = getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager?
        val vibrator = vibratorManager?.defaultVibrator
        vibrator?.vibrate(VibrationEffect.createOneShot(300, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    enum class FSMState { Start, Connecting, Connected }
}