package com.example.lab910

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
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
import android.os.Build
import android.os.Bundle
import android.os.ParcelUuid
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresPermission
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
import androidx.compose.material3.AlertDialog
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
import coil3.compose.AsyncImage
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScanning
import java.util.UUID

@RequiresApi(Build.VERSION_CODES.S)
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

    private val scanner: BarcodeScanner by lazy { BarcodeScanning.getClient() }

    private var logMessages = mutableStateListOf<String>()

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
        var buttonText by remember { mutableStateOf("Start Server") }
        var clientButtonText by remember { mutableStateOf("Start Client") }
        var qrUUID by remember { mutableStateOf("") }
        var inputMessage by remember { mutableStateOf("") }
        var showDisconnectDialog by remember { mutableStateOf(false) }

        if (showDisconnectDialog) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text("Connection Terminated") },
                confirmButton = {
                    Button(onClick = {
                        showDisconnectDialog = false
                        resetUIState(fsmState = fsmState)
                    }) { Text("Ok") }
                }
            )
        }

        Scaffold(
            bottomBar = {
                BottomAppBar {
                    Button(onClick = {
                        when (fsmState) {
                            FSMState.Start -> {
                                if (buttonText == "Start Server") {
                                    startServer(context) { uuid ->
                                        qrUUID = uuid.toString()
                                        logMessages.add("Server started: $uuid")
                                        buttonText = "Stop Server"
                                        clientButtonText = "Show QR"
                                        fsmState = FSMState.Connecting
                                    }
                                }
                            }
                            FSMState.Connected -> {
                                stopServer()
                                resetUIState()
                            }
                            FSMState.Connecting -> {
                                stopServer()
                                resetUIState()
                            }
                        }
                    }) { Text(buttonText) }

                    Spacer(modifier = Modifier.width(16.dp))

                    Button(onClick = {
                        when (fsmState) {
                            FSMState.Start -> scanQRCode(context) { uuid ->
                                logMessages.add("Trying to connect to $uuid")
                                connectToServer(context, uuid) { deviceName ->
                                    logMessages.add("Connected to $deviceName")
                                    vibrateDevice()
                                    fsmState = FSMState.Connected
                                }
                            }
                            FSMState.Connecting -> qrUUID = serviceUUID.toString()
                            FSMState.Connected -> {
                                disconnectClient()
                                resetUIState()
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
                    }) { Text("Send") }
                    Spacer(modifier = Modifier.height(16.dp))
                }

                logMessages.forEach { msg -> Text(msg) }
            }
        }
    }

    private fun resetUIState(fsmState: FSMState = FSMState.Start) {
        stopServer()
        logMessages.clear()
        serviceUUID = null
        connectedDevice = null
        gattClient = null
    }

    private fun startServer(context: Context, onStarted: (UUID) -> Unit) {
        serviceUUID = UUID.randomUUID()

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

        val gattService = BluetoothGattService(serviceUUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        gattService.addCharacteristic(incomingChar)
        gattService.addCharacteristic(outgoingChar)

        gattServer = bluetoothManager.openGattServer(context, object : BluetoothGattServerCallback() {

            override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    connectedDevice = device
                    stopAdvertising()
                    vibrateDevice()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    runOnUiThread { showDisconnectAlert() }
                }
            }

            override fun onCharacteristicWriteRequest(
                device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
                preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray
            ) {
                if (characteristic.uuid == incomingUUID) {
                    val msg = value.toString(Charsets.UTF_8)
                    runOnUiThread { logMessages.add("Client sent: $msg") }
                    gattServer?.notifyCharacteristicChanged(
                        device,
                        gattServer!!.getService(serviceUUID)!!.getCharacteristic(outgoingUUID),
                        false
                    )
                }
            }
        })

        gattServer?.addService(gattService)
        startAdvertising()
        onStarted(serviceUUID!!)
    }

    private fun startAdvertising() {
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setConnectable(true)
            .setTimeout(0)
            .build()

        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(true)
            .addServiceUuid(ParcelUuid(serviceUUID))
            .build()

        bluetoothLeAdvertiser?.startAdvertising(settings, data, object : AdvertiseCallback() {})
    }

    private fun stopAdvertising() {
        bluetoothLeAdvertiser?.stopAdvertising(object : AdvertiseCallback() {})
    }

    private fun stopServer() {
        stopAdvertising()
        gattServer?.close()
        gattServer = null
        disconnectClient()
    }

    private fun disconnectClient() {
        gattClient?.disconnect()
        gattClient?.close()
        gattClient = null
        connectedDevice = null
    }

    private fun sendMessageToPeer(msg: String) {
        connectedDevice?.let { device ->
            val characteristic = gattServer?.getService(serviceUUID)?.getCharacteristic(outgoingUUID)
            characteristic?.value = msg.toByteArray()
            gattServer?.notifyCharacteristicChanged(device, characteristic, false)
        }
    }

    private fun showDisconnectAlert() {
        runOnUiThread { logMessages.add("Connection terminated") }
    }

    @RequiresPermission(Manifest.permission.VIBRATE)
    private fun vibrateDevice() {
        val vibratorManager = getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager?
        val vibrator = vibratorManager?.defaultVibrator
        vibrator?.vibrate(VibrationEffect.createOneShot(300, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private fun scanQRCode(context: Context, onResult: (UUID) -> Unit) {
        // Here integrate ML Kit camera scanning logic
        // For example: pass a Bitmap to InputImage and detect Barcode
        // On success: parse UUID and call onResult(parsedUUID)
    }

    private fun connectToServer(context: Context, uuid: UUID, onConnected: (String) -> Unit) {
        // Implement BLE GATT client connection
        // Discover services, subscribe to outgoing characteristic notifications
        // On success: call onConnected(deviceName)
    }

    enum class FSMState { Start, Connecting, Connected }
}