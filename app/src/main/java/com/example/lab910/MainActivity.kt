package com.example.lab910

import android.Manifest
import android.bluetooth.*
import android.bluetooth.le.*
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
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.*


@RequiresApi(Build.VERSION_CODES.S)
class MainActivity : ComponentActivity() {

    private lateinit var bluetoothManager: BluetoothManager
    private var bluetoothAdapter: BluetoothAdapter? = null
    private var bluetoothLeAdvertiser: BluetoothLeAdvertiser? = null
    private var gattServer: BluetoothGattServer? = null
    private var connectedDevice: BluetoothDevice? = null

    private var serviceUUID: UUID? = null

    private val incomingUUID = UUID.fromString("0000180A-0000-1000-8000-00805F9B34FB")
    private val outgoingUUID = UUID.fromString("0000180B-0000-1000-8000-00805F9B34FB")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        bluetoothManager = getSystemService(BluetoothManager::class.java)
        bluetoothAdapter = bluetoothManager.adapter
        bluetoothLeAdvertiser = bluetoothAdapter?.bluetoothLeAdvertiser

        setContent {
            LabApp()
        }
    }

    @Composable
    fun LabApp() {
        val context = LocalContext.current

        var fsmState by remember { mutableStateOf(FSMState.Start) }
        var buttonText by remember { mutableStateOf("Start Server") }
        var clientButtonText by remember { mutableStateOf("Start Client") }
        var qrUUID by remember { mutableStateOf("") }
        var logMessages by remember { mutableStateOf(listOf<String>()) }

        Scaffold(
            bottomBar = {
                BottomAppBar {
                    Button(onClick = {
                        when (fsmState) {
                            FSMState.Start -> {
                                if (buttonText == "Start Server") {
                                    startServer(context) { uuid ->
                                        qrUUID = uuid.toString()
                                        logMessages = logMessages + "Server started: $uuid"
                                        buttonText = "Stop Server"
                                        clientButtonText = "Show QR"
                                        fsmState = FSMState.Connecting
                                    }
                                } else {
                                    stopServer()
                                    buttonText = "Start Server"
                                    clientButtonText = "Start Client"
                                    fsmState = FSMState.Start
                                    logMessages = listOf("Server stopped")
                                }
                            }
                            else -> {}
                        }
                    }) {
                        Text(buttonText)
                    }
                    Spacer(modifier = Modifier.width(16.dp))
                    Button(onClick = {
                        when (fsmState) {
                            FSMState.Start -> {
                                // Launch client scanner
                                scanQRCode(context) { uuid ->
                                    logMessages = logMessages + "Trying to connect to $uuid"
                                    connectToServer(context, uuid) { deviceName ->
                                        logMessages = logMessages + "Connected to $deviceName"
                                        vibrateDevice()
                                        fsmState = FSMState.Connected
                                    }
                                }
                            }
                            FSMState.Connecting -> {
                                // Show QR Code
                                qrUUID = serviceUUID.toString()
                            }
                            else -> {}
                        }
                    }) {
                        Text(clientButtonText)
                    }
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                verticalArrangement = Arrangement.Center,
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
                }

                Spacer(modifier = Modifier.height(16.dp))

                logMessages.forEach { msg ->
                    Text(msg)
                }
            }
        }
    }

    private fun startServer(context: Context, onStarted: (UUID) -> Unit) {
        serviceUUID = UUID.randomUUID()

        val gattService = BluetoothGattService(serviceUUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        gattService.addCharacteristic(
            BluetoothGattCharacteristic(
                incomingUUID,
                BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_WRITE or BluetoothGattCharacteristic.PERMISSION_READ
            )
        )
        gattService.addCharacteristic(
            BluetoothGattCharacteristic(
                outgoingUUID,
                BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ
            )
        )

        gattServer = bluetoothManager.openGattServer(context, object : BluetoothGattServerCallback() {
            override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    connectedDevice = device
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
                    lifecycleScope.launch(Dispatchers.Main) {
                        // handle incoming message
                    }
                }
            }
        })

        gattServer?.addService(gattService)

        // Start advertising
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
        onStarted(serviceUUID!!)
    }

    private fun stopServer() {
        bluetoothLeAdvertiser?.stopAdvertising(object : AdvertiseCallback() {})
        gattServer?.close()
        gattServer = null
        connectedDevice = null
    }

    private fun scanQRCode(context: Context, onResult: (UUID) -> Unit) {
        // This is a placeholder: launch ML Kit QR scanner
        // Once QR scanned, parse UUID and call onResult(uuid)
    }

    private fun connectToServer(context: Context, uuid: UUID, onConnected: (String) -> Unit) {
        // This is a placeholder for GATT client connection
        // Once connected, call onConnected(deviceName)
    }

    @RequiresPermission(Manifest.permission.VIBRATE)
    private fun vibrateDevice() {
        val vibratorManager = getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager?
        val vibrator = vibratorManager?.defaultVibrator
        vibrator?.vibrate(VibrationEffect.createOneShot(300, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    enum class FSMState {
        Start, Connecting, Connected
    }
}