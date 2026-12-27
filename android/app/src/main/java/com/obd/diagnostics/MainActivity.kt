package com.obd.diagnostics

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.obd.diagnostics.bt.ReplayTransport
import com.obd.diagnostics.data.CsvExporter
import com.obd.diagnostics.databinding.ActivityMainBinding
import com.obd.diagnostics.ui.DashboardFragment
import com.obd.diagnostics.ui.DtcFragment
import com.obd.diagnostics.ui.ExplorerFragment
import com.obd.diagnostics.ui.MoreFragment
import com.obd.diagnostics.ui.TripsFragment
import com.obd.diagnostics.vm.TelemetryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    val vm: TelemetryViewModel by viewModels()
    private var currentTabId: Int = R.id.nav_dashboard

    private val btPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted.values.all { it }) pickPairedDeviceAndConnect()
    }

    private val csvPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val rows = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        ReplayTransport.parseCsv(stream)
                    } ?: emptyList()
                }.getOrDefault(emptyList())
            }
            vm.startReplay(rows, vm.state.value.replaySpeed)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragmentContainer, DashboardFragment())
                .commit()
        }

        binding.bottomNav.setOnItemSelectedListener { item ->
            if (item.itemId == currentTabId) return@setOnItemSelectedListener true
            currentTabId = item.itemId
            val frag = when (item.itemId) {
                R.id.nav_explorer -> ExplorerFragment()
                R.id.nav_dtc -> DtcFragment()
                R.id.nav_trips -> TripsFragment()
                R.id.nav_more -> MoreFragment()
                else -> DashboardFragment()
            }
            supportFragmentManager.beginTransaction()
                .setCustomAnimations(R.anim.tab_fade_in, R.anim.tab_fade_out)
                .replace(R.id.fragmentContainer, frag)
                .commit()
            true
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.state.collect { s ->
                    if (s.keepScreenOn && s.connected) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }
            }
        }

        if (!vm.state.value.onboardingShown) {
            showWelcomeDialog()
        }
    }

    private fun showWelcomeDialog() {
        AlertDialog.Builder(this)
            .setTitle("Welcome to OBD Diagnostics")
            .setMessage(
                "• Demo Sim is ON by default so you can explore live gauges, fuel graphs, fault injection, and gear benchmarks offline.\n\n" +
                    "• For a real car: pair your ELM327 Bluetooth adapter, switch Demo Sim OFF, and tap Start.\n\n" +
                    "• Keep your eyes on the road — use responsibly."
            )
            .setNegativeButton("Got It") { _, _ -> vm.markOnboardingShown() }
            .setPositiveButton("Start Demo") { _, _ ->
                vm.markOnboardingShown()
                vm.setSimulatorMode(true)
                vm.startSession()
            }
            .show()
    }

    fun requestCsvReplay() {
        csvPickerLauncher.launch(arrayOf("text/*", "text/csv", "application/octet-stream"))
    }

    fun shareExportUri(uri: Uri?, mimeType: String, subject: String) {
        if (uri == null) {
            AlertDialog.Builder(this)
                .setTitle("Nothing to Share Yet")
                .setMessage("Tap Save CSV (or JSON/Raw Log) first to generate a file, then tap Share.")
                .setPositiveButton("OK", null)
                .show()
            return
        }
        val intent = CsvExporter.buildShareIntent(uri, mimeType, subject)
        startActivity(Intent.createChooser(intent, "Share OBD Report"))
    }

    fun requestLiveConnect() {
        val required = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = required.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            pickPairedDeviceAndConnect()
        } else {
            btPermLauncher.launch(missing.toTypedArray())
        }
    }

    @SuppressLint("MissingPermission")
    private fun pickPairedDeviceAndConnect() {
        val adapter = BluetoothAdapter.getDefaultAdapter() ?: return
        val devices: List<BluetoothDevice> = adapter.bondedDevices.toList()
        if (devices.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("No Paired Devices")
                .setMessage("Pair your ELM327 adapter in Android Bluetooth settings first.")
                .setPositiveButton("OK", null)
                .show()
            return
        }
        val labels = devices.map { "${it.name ?: "Unknown"} (${it.address})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Select ELM327 Adapter")
            .setItems(labels) { _, which -> vm.startSession(devices[which]) }
            .show()
    }
}
