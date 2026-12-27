package com.obd.diagnostics.vm

import android.app.Application
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.obd.diagnostics.bt.ElmProtocol
import com.obd.diagnostics.bt.ObdTransport
import com.obd.diagnostics.bt.RawCommEntry
import com.obd.diagnostics.bt.RawCommLog
import com.obd.diagnostics.bt.ReplayRow
import com.obd.diagnostics.bt.ReplayTransport
import com.obd.diagnostics.bt.SimTransport
import com.obd.diagnostics.bt.SppTransport
import com.obd.diagnostics.data.AdapterInfo
import com.obd.diagnostics.data.AppDatabase
import com.obd.diagnostics.data.CloudSyncClient
import com.obd.diagnostics.data.CsvExporter
import com.obd.diagnostics.data.EmbeddedApiServer
import com.obd.diagnostics.data.DtcHistoryEntity
import com.obd.diagnostics.data.RemoteSyncManager
import com.obd.diagnostics.data.RepairRecordEntity
import com.obd.diagnostics.data.TelemetryEntity
import com.obd.diagnostics.data.TripRecordEntity
import com.obd.diagnostics.data.VehicleProfile
import com.obd.diagnostics.obd.AiContext
import com.obd.diagnostics.obd.AiMechanic
import com.obd.diagnostics.obd.AnomalyAlert
import com.obd.diagnostics.obd.AnomalyDetector
import com.obd.diagnostics.obd.CorrelationPair
import com.obd.diagnostics.obd.DataSourceTag
import com.obd.diagnostics.obd.DiscoveredPid
import com.obd.diagnostics.obd.DtcCatalog
import com.obd.diagnostics.obd.DtcDecoder
import com.obd.diagnostics.obd.DtcEntry
import com.obd.diagnostics.obd.FreezeFrameData
import com.obd.diagnostics.obd.GearBenchmarkEngine
import com.obd.diagnostics.obd.GearPullBenchmark
import com.obd.diagnostics.obd.GearStats
import com.obd.diagnostics.obd.Mode05Result
import com.obd.diagnostics.obd.MonitorTestResult
import com.obd.diagnostics.obd.PidCatalog
import com.obd.diagnostics.obd.PidDecoder
import com.obd.diagnostics.obd.ReadinessStatus
import com.obd.diagnostics.obd.TelemetrySample
import com.obd.diagnostics.obd.UpgradeAdvisor
import com.obd.diagnostics.obd.UpgradeRecommendation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class FuelType(val label: String, val afr: Double, val densityGPerL: Double, val defaultPriceInr: Double) {
    PETROL("Petrol", 14.7, 745.0, 96.0),
    DIESEL("Diesel", 14.5, 832.0, 89.0),
    CNG("CNG", 17.2, 650.0, 75.0)
}

data class TelemetryUiState(
    val connected: Boolean = false,
    val paused: Boolean = false,
    val simulatorMode: Boolean = true,
    val replayMode: Boolean = false,
    val replaySpeed: Int = 1,
    val statusText: String = "Disconnected",
    val activeSourceTag: DataSourceTag = DataSourceTag.UNAVAILABLE,
    val vehicleProfile: VehicleProfile = VehicleProfile(),
    val adapterInfo: AdapterInfo = AdapterInfo(),
    val rpm: Double = 0.0,
    val speedKmh: Double = 0.0,
    val coolantC: Double = 0.0,
    val intakeAirC: Double = 0.0,
    val voltageV: Double = 0.0,
    val throttlePct: Double = 0.0,
    val engineLoadPct: Double = 0.0,
    val brakeEstPct: Double = 0.0,
    val totalTrimPct: Double = 0.0,
    val loggedRows: Int = 0,
    val dtcs: List<DtcEntry> = emptyList(),
    val pendingDtcs: List<DtcEntry> = emptyList(),
    val permanentDtcs: List<DtcEntry> = emptyList(),
    val dtcHistory: List<DtcHistoryEntity> = emptyList(),
    val readiness: ReadinessStatus? = null,
    val freezeFrame: FreezeFrameData? = null,
    val mode05: Mode05Result? = null,
    val mode06Tests: List<MonitorTestResult> = emptyList(),
    val vin: String = "",
    val calId: String = "",
    val diagMessage: String = "",
    val discoveredPids: List<DiscoveredPid> = emptyList(),
    val discoveryStatus: String = "Not scanned yet",
    val rawLogs: List<RawCommEntry> = emptyList(),
    val rpmHistory: List<Pair<Float, Float>> = emptyList(),
    val voltageHistory: List<Pair<Float, Float>> = emptyList(),
    val fuelRateLphHistory: List<Pair<Float, Float>> = emptyList(),
    val fuelKmLHistory: List<Pair<Float, Float>> = emptyList(),
    val currentFuelRateLph: Double = 0.0,
    val fuelCalcMethod: String = "MAF + Speed",
    val estimatedGear: String = "N/Idle",
    val rpmSpeedRatio: Double = 0.0,
    val gearStats: List<GearStats> = emptyList(),
    val gearBenchmarks: List<GearPullBenchmark> = emptyList(),
    val exportMessage: String = "",
    val lastExportUri: Uri? = null,
    val lastExportMime: String = "text/csv",
    val lastExportFile: File? = null,
    val remoteStatus: String = "",
    val remoteUploadUrl: String = "",
    val remoteDownloadUrl: String = "",
    val remoteAuthToken: String = "",
    val aiEndpointUrl: String = "",
    val aiApiKey: String = "",
    val aiModelName: String = "gemini-2.0-flash",
    val aiSourceBadge: String = "OFFLINE",
    val aiApiStatus: String = "Add an API key above for full LLM answers, or use Offline mode.",
    val redactVinOnExport: Boolean = true,
    val keepScreenOn: Boolean = true,
    val useMph: Boolean = false,
    val shiftAlertRpm: Int = 4500,
    val hapticAlerts: Boolean = true,
    val drivingModeTag: String = "IDLE",
    val drivingStyleTip: String = "Ready — tap Start to begin live monitoring.",
    val onboardingShown: Boolean = false,
    val latencyMs: Long = 0L,
    val effectiveHz: Double = 0.0,
    val dropRatePct: Double = 0.0,
    val fuelType: FuelType = FuelType.PETROL,
    val fuelPriceInr: Double = 96.0,
    val instantKmPerL: Double = 0.0,
    val avgKmPerL: Double = 0.0,
    val tripFuelLiters: Double = 0.0,
    val tripCostInr: Double = 0.0,
    val idleFuelLiters: Double = 0.0,
    val idleCostInr: Double = 0.0,
    val monthlyFuelCostInr: Double = 0.0,
    val best0To60S: Double? = null,
    val best0To100S: Double? = null,
    val healthStatus: String = "OK",
    val anomalyAlerts: List<AnomalyAlert> = emptyList(),
    val correlations: List<CorrelationPair> = emptyList(),
    val tripHistory: List<TripRecordEntity> = emptyList(),
    val repairHistory: List<RepairRecordEntity> = emptyList(),
    val aiAnswer: String = "Ask a question about live readings, fuel trims, DTCs, or maintenance.",
    val upgradeRecommendations: List<UpgradeRecommendation> = emptyList()
)

class TelemetryViewModel(app: Application) : AndroidViewModel(app) {
    private val db = AppDatabase.get(app)
    private val dao = db.telemetryDao()
    private val tripDao = db.tripRecordDao()
    private val dtcHistDao = db.dtcHistoryDao()
    private val repairDao = db.repairRecordDao()
    private val prefs = app.getSharedPreferences("obd_prefs", Context.MODE_PRIVATE)
    private val anomalyDetector = AnomalyDetector()
    private val gearEngine = GearBenchmarkEngine()
    private val embeddedApi = EmbeddedApiServer(port = 8000) {
        CloudSyncClient.loadSyncedThresholds(getApplication())
    }

    private val initialFuelType = FuelType.entries.firstOrNull {
        it.name == prefs.getString("fuel_type", FuelType.PETROL.name)
    } ?: FuelType.PETROL
    private val initialFuelPrice = prefs.getFloat("fuel_price_inr", initialFuelType.defaultPriceInr.toFloat()).toDouble()
    private val initialProfile = VehicleProfile(
        make = prefs.getString("veh_make", "").orEmpty(),
        model = prefs.getString("veh_model", "").orEmpty(),
        year = prefs.getString("veh_year", "").orEmpty(),
        fuelTypeName = initialFuelType.name,
        transmission = prefs.getString("veh_trans", "").orEmpty(),
        engineCapacity = prefs.getString("veh_cap", "").orEmpty()
    )

    private val _state = MutableStateFlow(
        TelemetryUiState(
            fuelType = initialFuelType,
            fuelPriceInr = initialFuelPrice,
            vehicleProfile = initialProfile,
            remoteUploadUrl = prefs.getString("remote_upload_url", "").orEmpty(),
            remoteDownloadUrl = prefs.getString("remote_download_url", "").orEmpty(),
            remoteAuthToken = prefs.getString("remote_auth_token", "").orEmpty(),
            aiEndpointUrl = prefs.getString("ai_endpoint_url", "").orEmpty(),
            aiApiKey = prefs.getString("ai_api_key", "").orEmpty(),
            aiModelName = prefs.getString("ai_model_name", "gemini-2.0-flash").orEmpty().ifBlank { "gemini-2.0-flash" },
            redactVinOnExport = prefs.getBoolean("redact_vin", true),
            keepScreenOn = prefs.getBoolean("keep_screen_on", true),
            useMph = prefs.getBoolean("use_mph", false),
            shiftAlertRpm = prefs.getInt("shift_alert_rpm", 4500),
            hapticAlerts = prefs.getBoolean("haptic_alerts", true),
            onboardingShown = prefs.getBoolean("onboarding_shown", false)
        )
    )
    val state: StateFlow<TelemetryUiState> = _state.asStateFlow()

    private var transport: ObdTransport? = null
    private var pollJob: Job? = null
    private var tripId: String = newTripId()
    private var startMs: Long = 0L
    private var lastSampleMs: Long = 0L
    private var activeModeName: String = "simulator"

    private var rpm = 0.0
    private var speed = 0.0
    private var prevSpeed = 0.0
    private var coolant = 0.0
    private var throttle = 0.0
    private var engineLoad = 0.0
    private var brakeEstPct = 0.0
    private var maf = 0.0
    private var directFuelRateLph = 0.0
    private var iat = 0.0
    private var stft = 0.0
    private var ltft = 0.0
    private var voltage = 0.0

    private var totalPolls = 0
    private var droppedPolls = 0
    private var batchDisabledForSession = false

    private var tripDistanceKm = 0.0
    private var tripFuelLiters = 0.0
    private var idleFuelLiters = 0.0
    private var drivingDurationS = 0.0
    private var idleDurationS = 0.0
    private var speedSum = 0.0
    private var rpmSum = 0.0
    private var sampleStatCount = 0
    private var maxSpeedKmh = 0.0
    private var maxRpm = 0.0
    private var maxCoolantC = 0.0

    private var accelArmed = false
    private var accelStartMs = 0L
    private var reached60 = false
    private var best0To60S: Double? = null
    private var best0To100S: Double? = null

    private data class PidStats(
        var min: Double,
        var max: Double,
        var sum: Double,
        var count: Int,
        var lastVal: Double,
        var lastRaw: String,
        var lastEcu: String,
        var lastTs: Long,
        var status: String
    )

    private val discoveredStats = linkedMapOf<String, PidStats>()
    private var supportedPidCodes: Set<String> = emptySet()

    init {
        applySyncedThresholdsFromPrefs()
        refreshHistoryFromDb()
        autoSyncCloudOnOpen()
    }

    fun applySyncedThresholdsFromPrefs() {
        val t = CloudSyncClient.loadSyncedThresholds(getApplication())
        anomalyDetector.applySyncedThresholds(
            coolantOverheatC = t.coolantOverheatC,
            voltageMinV = t.voltageMinV,
            voltageMaxV = t.voltageMaxV,
            fuelTrimMaxPct = t.fuelTrimMaxPct,
            idleRpmStdWarn = t.idleRpmStdWarn
        )
    }

    private fun autoSyncCloudOnOpen() {
        viewModelScope.launch {
            val localUrl = embeddedApi.start()
            val client = CloudSyncClient(getApplication())
            val configured = client.getBaseUrl()
            if (localUrl != null && (configured == CloudSyncClient.DEFAULT_BASE_URL || configured == "http://10.0.2.2:8000")) {
                client.setBaseUrl(localUrl)
            }
            val threshRes = client.fetchThresholds()
            if (threshRes.ok) {
                applySyncedThresholdsFromPrefs()
            }
            val latestTripId = withContext(Dispatchers.IO) {
                tripDao.getRecentTrips().firstOrNull()?.tripId
            }
            val apiTag = if (localUrl != null) "Local API active @ $localUrl" else "Local API fallback"
            val statusMsg = if (threshRes.ok && latestTripId != null) {
                val rows = withContext(Dispatchers.IO) { dao.getTripRows(latestTripId) }
                if (rows.isNotEmpty()) {
                    val syncRes = client.syncTripSummary(rows, _state.value.vehicleProfile.displayName())
                    "$apiTag\n${syncRes.message}"
                } else {
                    "$apiTag\n${threshRes.message}"
                }
            } else {
                "$apiTag\n${threshRes.message}"
            }
            _state.value = _state.value.copy(remoteStatus = statusMsg)
        }
    }

    fun refreshHistoryFromDb() {
        viewModelScope.launch {
            val (trips, dtcHist, repairs) = withContext(Dispatchers.IO) {
                Triple(tripDao.getRecentTrips(), dtcHistDao.getRecent(), repairDao.getRecent())
            }
            val monthAgo = System.currentTimeMillis() - 30L * 24L * 3600L * 1000L
            val monthlySpend = trips.filter { it.startMs >= monthAgo }.sumOf { it.fuelCostInr }
            _state.value = _state.value.copy(
                tripHistory = trips,
                dtcHistory = dtcHist,
                repairHistory = repairs,
                monthlyFuelCostInr = monthlySpend,
                upgradeRecommendations = computeUpgrades()
            )
        }
    }

    fun saveVehicleProfile(make: String, model: String, year: String, transmission: String, capacity: String) {
        prefs.edit()
            .putString("veh_make", make.trim())
            .putString("veh_model", model.trim())
            .putString("veh_year", year.trim())
            .putString("veh_trans", transmission.trim())
            .putString("veh_cap", capacity.trim())
            .apply()
        val updated = _state.value.vehicleProfile.copy(
            make = make.trim(),
            model = model.trim(),
            year = year.trim(),
            transmission = transmission.trim(),
            engineCapacity = capacity.trim()
        )
        _state.value = _state.value.copy(vehicleProfile = updated, upgradeRecommendations = computeUpgrades())
    }

    fun saveRemoteSettings(
        uploadUrl: String,
        downloadUrl: String,
        authToken: String,
        aiUrl: String,
        aiKey: String,
        redactVin: Boolean
    ) {
        prefs.edit()
            .putString("remote_upload_url", uploadUrl.trim())
            .putString("remote_download_url", downloadUrl.trim())
            .putString("remote_auth_token", authToken.trim())
            .putString("ai_endpoint_url", aiUrl.trim())
            .putString("ai_api_key", aiKey.trim())
            .putBoolean("redact_vin", redactVin)
            .apply()
        _state.value = _state.value.copy(
            remoteUploadUrl = uploadUrl.trim(),
            remoteDownloadUrl = downloadUrl.trim(),
            remoteAuthToken = authToken.trim(),
            aiEndpointUrl = aiUrl.trim(),
            aiApiKey = aiKey.trim(),
            redactVinOnExport = redactVin,
            remoteStatus = "Remote & privacy settings saved"
        )
    }

    fun saveAppPreferences(
        keepScreenOn: Boolean,
        useMph: Boolean,
        shiftAlertRpm: Int,
        hapticAlerts: Boolean
    ) {
        val safeShift = shiftAlertRpm.coerceIn(2200, 8000)
        prefs.edit()
            .putBoolean("keep_screen_on", keepScreenOn)
            .putBoolean("use_mph", useMph)
            .putInt("shift_alert_rpm", safeShift)
            .putBoolean("haptic_alerts", hapticAlerts)
            .apply()
        _state.value = _state.value.copy(
            keepScreenOn = keepScreenOn,
            useMph = useMph,
            shiftAlertRpm = safeShift,
            hapticAlerts = hapticAlerts
        )
    }

    fun markOnboardingShown() {
        prefs.edit().putBoolean("onboarding_shown", true).apply()
        _state.value = _state.value.copy(onboardingShown = true)
    }

    fun setSimulatorMode(enabled: Boolean) {
        disconnect()
        _state.value = _state.value.copy(
            simulatorMode = enabled,
            replayMode = false,
            statusText = if (enabled) "Simulator ready" else "Select paired ELM327"
        )
    }

    fun togglePause() {
        val next = !_state.value.paused
        _state.value = _state.value.copy(
            paused = next,
            statusText = if (next) "Paused" else if (_state.value.connected) "Resumed" else "Disconnected"
        )
    }

    fun setFuelType(fuelType: FuelType) {
        prefs.edit().putString("fuel_type", fuelType.name).apply()
        _state.value = _state.value.copy(
            fuelType = fuelType,
            vehicleProfile = _state.value.vehicleProfile.copy(fuelTypeName = fuelType.name),
            upgradeRecommendations = computeUpgrades()
        )
    }

    fun setFuelPriceInr(price: Double) {
        val safe = price.coerceIn(1.0, 500.0)
        prefs.edit().putFloat("fuel_price_inr", safe.toFloat()).apply()
        _state.value = _state.value.copy(
            fuelPriceInr = safe,
            tripCostInr = tripFuelLiters * safe,
            idleCostInr = idleFuelLiters * safe
        )
    }

    fun setReplaySpeed(multiplier: Int) {
        val mult = when {
            multiplier >= 5 -> 5
            multiplier >= 2 -> 2
            else -> 1
        }
        (transport as? ReplayTransport)?.speedMultiplier = mult
        _state.value = _state.value.copy(replaySpeed = mult)
    }

    fun startSession(device: BluetoothDevice? = null) {
        disconnect()
        val useSim = _state.value.simulatorMode
        if (!useSim && device == null) {
            _state.value = _state.value.copy(statusText = "No paired ELM327 selected")
            return
        }
        val activeTransport: ObdTransport = if (useSim) SimTransport() else SppTransport(device!!)
        launchSession(
            activeTransport = activeTransport,
            isReplay = false,
            tag = if (useSim) DataSourceTag.SIMULATED else DataSourceTag.LIVE,
            connectingText = if (useSim) "Connecting Simulator..." else "Connecting SPP...",
            liveText = if (useSim) "Demo Simulator (Auto-Scan)" else "Live: ELM327 SPP"
        )
    }

    fun startReplay(rows: List<ReplayRow>, speedMultiplier: Int = _state.value.replaySpeed) {
        disconnect()
        if (rows.isEmpty()) {
            _state.value = _state.value.copy(statusText = "CSV has no telemetry rows")
            return
        }
        val mult = when {
            speedMultiplier >= 5 -> 5
            speedMultiplier >= 2 -> 2
            else -> 1
        }
        val replayTransport = ReplayTransport(rows, mult)
        launchSession(
            activeTransport = replayTransport,
            isReplay = true,
            tag = DataSourceTag.REPLAY,
            connectingText = "Loading CSV Replay...",
            liveText = "Replay (${mult}x) • ${rows.size} rows"
        )
    }

    private fun launchSession(
        activeTransport: ObdTransport,
        isReplay: Boolean,
        tag: DataSourceTag,
        connectingText: String,
        liveText: String
    ) {
        transport = activeTransport
        activeModeName = activeTransport.modeName
        tripId = newTripId()
        startMs = System.currentTimeMillis()
        lastSampleMs = startMs
        totalPolls = 0
        droppedPolls = 0
        batchDisabledForSession = false
        tripDistanceKm = 0.0
        tripFuelLiters = 0.0
        idleFuelLiters = 0.0
        drivingDurationS = 0.0
        idleDurationS = 0.0
        speedSum = 0.0
        rpmSum = 0.0
        sampleStatCount = 0
        maxSpeedKmh = 0.0
        maxRpm = 0.0
        maxCoolantC = 0.0
        accelArmed = false
        accelStartMs = 0L
        reached60 = false
        best0To60S = null
        best0To100S = null
        discoveredStats.clear()
        supportedPidCodes = emptySet()
        anomalyDetector.reset()
        gearEngine.reset()
        directFuelRateLph = 0.0
        prevSpeed = 0.0

        _state.value = _state.value.copy(
            replayMode = isReplay,
            paused = false,
            activeSourceTag = tag,
            statusText = connectingText,
            rpmHistory = emptyList(),
            voltageHistory = emptyList(),
            fuelRateLphHistory = emptyList(),
            fuelKmLHistory = emptyList(),
            currentFuelRateLph = 0.0,
            estimatedGear = "N/Idle",
            rpmSpeedRatio = 0.0,
            gearStats = emptyList(),
            gearBenchmarks = emptyList(),
            loggedRows = 0,
            exportMessage = "",
            latencyMs = 0L,
            effectiveHz = 0.0,
            dropRatePct = 0.0,
            instantKmPerL = 0.0,
            avgKmPerL = 0.0,
            tripFuelLiters = 0.0,
            tripCostInr = 0.0,
            idleFuelLiters = 0.0,
            idleCostInr = 0.0,
            best0To60S = null,
            best0To100S = null,
            healthStatus = "OK",
            anomalyAlerts = emptyList(),
            correlations = emptyList(),
            discoveredPids = emptyList(),
            discoveryStatus = "Scanning vehicle & PIDs..."
        )

        pollJob = viewModelScope.launch {
            val ok = activeTransport.connect()
            if (!ok) {
                _state.value = _state.value.copy(connected = false, statusText = "Connection failed", activeSourceTag = DataSourceTag.UNAVAILABLE)
                return@launch
            }

            discoverVehicleAndPids(activeTransport, tag)

            _state.value = _state.value.copy(
                connected = true,
                statusText = liveText
            )

            var idx = 0
            while (isActive && activeTransport.isConnected) {
                if (_state.value.paused) {
                    delay(200)
                    continue
                }
                val pollStart = System.currentTimeMillis()
                val useBatch = activeTransport.supportsBatching && !batchDisabledForSession
                val polledPid: String
                val raw: String
                val decodeOk: Boolean
                val errorCode: String

                if (useBatch) {
                    val group = ElmProtocol.BATCH_POLL_GROUPS[idx % ElmProtocol.BATCH_POLL_GROUPS.size]
                    val batchCmd = ElmProtocol.batchPollCommand(group)
                    val batchRaw = activeTransport.sendCommand(batchCmd)
                    val decodedMap = if (ElmProtocol.shouldFallbackToSingle(batchRaw)) {
                        emptyMap()
                    } else {
                        PidDecoder.decodeBatch(batchRaw, group)
                    }
                    if (decodedMap.isEmpty()) {
                        if (batchRaw.contains("?")) batchDisabledForSession = true
                        val singlePid = ElmProtocol.POLL_SCHEDULE[idx % ElmProtocol.POLL_SCHEDULE.size]
                        val singleRaw = activeTransport.sendWithBroadcastFallback(singlePid)
                        val decoded = PidDecoder.decode(singleRaw, singlePid)
                        if (decoded.ok && decoded.value != null) {
                            updateCache(singlePid, decoded.value)
                            recordDiscoveredValue(singlePid, decoded.value, singleRaw, decoded.ecu, "OK")
                        }
                        polledPid = singlePid
                        raw = singleRaw
                        decodeOk = decoded.ok
                        errorCode = decoded.error ?: ""
                    } else {
                        for ((pidKey, res) in decodedMap) {
                            if (res.ok && res.value != null) {
                                updateCache(pidKey, res.value)
                                recordDiscoveredValue(pidKey, res.value, batchRaw, res.ecu, "OK")
                            }
                        }
                        polledPid = group.first()
                        raw = batchRaw
                        decodeOk = true
                        errorCode = ""
                    }
                } else {
                    val singlePid = ElmProtocol.POLL_SCHEDULE[idx % ElmProtocol.POLL_SCHEDULE.size]
                    val singleRaw = activeTransport.sendWithBroadcastFallback(singlePid)
                    val decoded = PidDecoder.decode(singleRaw, singlePid)
                    if (decoded.ok && decoded.value != null) {
                        updateCache(singlePid, decoded.value)
                        recordDiscoveredValue(singlePid, decoded.value, singleRaw, decoded.ecu, "OK")
                    }
                    polledPid = singlePid
                    raw = singleRaw
                    decodeOk = decoded.ok
                    errorCode = decoded.error ?: ""
                }

                val now = System.currentTimeMillis()
                val latency = (now - pollStart).coerceAtLeast(1L)
                totalPolls++
                if (!decodeOk) droppedPolls++
                val elapsedTotalS = ((now - startMs) / 1000.0).coerceAtLeast(0.1)
                val hz = totalPolls / elapsedTotalS
                val dropPct = (droppedPolls * 100.0) / totalPolls.coerceAtLeast(1)

                val dtS = ((now - lastSampleMs) / 1000.0).coerceIn(0.0, 2.0)
                lastSampleMs = now

                val decelKmhPerS = if (dtS > 0.05) (prevSpeed - speed) / dtS else 0.0
                brakeEstPct = if (decelKmhPerS > 0.4) (decelKmhPerS * 6.0).coerceIn(0.0, 100.0) else 0.0
                prevSpeed = speed

                val fuelType = _state.value.fuelType
                val fuelPrice = _state.value.fuelPriceInr
                val (fuelLps, calcMethod) = when {
                    directFuelRateLph > 0.05 -> (directFuelRateLph / 3600.0) to "ECU 015E Direct"
                    maf > 0.0 -> ((maf / fuelType.afr) / fuelType.densityGPerL) to "MAF + Speed (${fuelType.label})"
                    rpm > 400.0 -> {
                        val loadFactor = (engineLoad.coerceIn(8.0, 100.0) / 100.0)
                        val throttleFactor = (throttle.coerceIn(5.0, 100.0) / 100.0)
                        val estLph = (0.35 + (rpm / 1000.0) * (0.65 + 1.8 * (0.6 * loadFactor + 0.4 * throttleFactor))).coerceIn(0.3, 28.0)
                        (estLph / 3600.0) to "RPM+Load+Throttle Est"
                    }
                    else -> 0.0 to "Waiting for data"
                }
                val fuelLph = fuelLps * 3600.0
                val instKmPerL = if (speed > 1.0 && fuelLps > 1e-6) ((speed / 3600.0) / fuelLps).coerceIn(0.0, 60.0) else 0.0
                val dFuel = fuelLps * dtS
                val dDist = (speed / 3600.0) * dtS
                tripFuelLiters += dFuel
                tripDistanceKm += dDist
                if (speed < 0.5 && rpm > 400.0) {
                    idleFuelLiters += dFuel
                    idleDurationS += dtS
                } else if (speed >= 0.5) {
                    drivingDurationS += dtS
                }
                speedSum += speed
                rpmSum += rpm
                sampleStatCount++
                if (speed > maxSpeedKmh) maxSpeedKmh = speed
                if (rpm > maxRpm) maxRpm = rpm
                if (coolant > maxCoolantC) maxCoolantC = coolant
                val avgKmPerL = if (tripFuelLiters > 1e-5) tripDistanceKm / tripFuelLiters else 0.0

                val gearSnap = gearEngine.update(now, dtS, rpm, speed, engineLoad, fuelLph, instKmPerL)
                updateAccelTimers(now)

                val (modeTag, tip) = when {
                    coolant >= 106.0 -> "ALERT" to "High coolant temp — reduce load and inspect cooling."
                    voltage in 1.0..11.5 -> "ALERT" to "Low voltage — check battery/alternator output."
                    brakeEstPct >= 45.0 -> "BRAKE" to "Firm deceleration detected — anticipate stops earlier."
                    throttle >= 68.0 || engineLoad >= 78.0 -> "SPORT" to "High throttle/load — higher fuel burn (${String.format(Locale.US, "%.1f", fuelLph)} L/h)."
                    speed < 1.0 && rpm > 400.0 -> "IDLE" to "Idling — turning off during long halts saves ₹."
                    instKmPerL >= 15.0 -> "ECO" to "Efficient cruising (${String.format(Locale.US, "%.1f", instKmPerL)} km/L)."
                    else -> "NORMAL" to "Balanced driving — monitoring all active PIDs."
                }

                val sample = TelemetrySample(
                    rpm = rpm,
                    speedKmh = speed,
                    coolantC = coolant,
                    throttlePct = throttle,
                    mafGps = maf,
                    stftPct = stft,
                    ltftPct = ltft,
                    voltageV = voltage,
                    timestampMs = now
                )
                val health = anomalyDetector.evaluate(sample)
                val correlations = anomalyDetector.computeCorrelations()

                val elapsedS = ((now - startMs) / 1000.0).toFloat()
                val dtcCodes = _state.value.dtcs.joinToString("|") { it.code }
                val entity = TelemetryEntity(
                    tripId = tripId,
                    timestampMs = now,
                    polledPid = polledPid,
                    rawHex = raw.replace("\r", " "),
                    decodeOk = if (decodeOk) 1 else 0,
                    errorCode = errorCode,
                    rpm = rpm,
                    speedKmh = speed,
                    coolantC = coolant,
                    throttlePct = throttle,
                    mafGps = maf,
                    intakeAirC = iat,
                    stftPct = stft,
                    ltftPct = ltft,
                    voltageV = voltage,
                    activeDtcs = dtcCodes,
                    mode = activeTransport.modeName
                )
                withContext(Dispatchers.IO) { dao.insert(entity) }
                if (sampleStatCount % 20 == 0) persistCurrentTrip(now)
                val count = _state.value.loggedRows + 1

                val rpmHist = (_state.value.rpmHistory + (elapsedS to rpm.toFloat()))
                    .filter { it.first >= elapsedS - 60f }
                val voltHist = (_state.value.voltageHistory + (elapsedS to voltage.toFloat()))
                    .filter { it.first >= elapsedS - 60f }
                val fuelLphHist = (_state.value.fuelRateLphHistory + (elapsedS to fuelLph.toFloat()))
                    .filter { it.first >= elapsedS - 60f }
                val fuelKmLHist = (_state.value.fuelKmLHistory + (elapsedS to instKmPerL.toFloat()))
                    .filter { it.first >= elapsedS - 60f }

                _state.value = _state.value.copy(
                    rpm = rpm,
                    speedKmh = speed,
                    coolantC = coolant,
                    intakeAirC = iat,
                    voltageV = voltage,
                    throttlePct = throttle,
                    engineLoadPct = engineLoad,
                    brakeEstPct = brakeEstPct,
                    totalTrimPct = stft + ltft,
                    loggedRows = count,
                    rpmHistory = rpmHist,
                    voltageHistory = voltHist,
                    fuelRateLphHistory = fuelLphHist,
                    fuelKmLHistory = fuelKmLHist,
                    currentFuelRateLph = fuelLph,
                    fuelCalcMethod = calcMethod,
                    estimatedGear = gearSnap.estimatedGear,
                    rpmSpeedRatio = gearSnap.rpmPerKmhRatio,
                    gearStats = gearSnap.perGearStats,
                    gearBenchmarks = gearSnap.benchmarks,
                    latencyMs = latency,
                    effectiveHz = hz,
                    dropRatePct = dropPct,
                    instantKmPerL = instKmPerL,
                    avgKmPerL = avgKmPerL,
                    tripFuelLiters = tripFuelLiters,
                    tripCostInr = tripFuelLiters * fuelPrice,
                    idleFuelLiters = idleFuelLiters,
                    idleCostInr = idleFuelLiters * fuelPrice,
                    best0To60S = best0To60S,
                    best0To100S = best0To100S,
                    healthStatus = health.status,
                    drivingModeTag = modeTag,
                    drivingStyleTip = tip,
                    anomalyAlerts = health.alerts,
                    correlations = correlations,
                    discoveredPids = buildDiscoveredList(tag),
                    rawLogs = RawCommLog.snapshot(120),
                    upgradeRecommendations = computeUpgrades()
                )
                idx++
            }
        }
    }

    fun rescanPids() {
        val active = transport ?: return
        if (!active.isConnected) return
        viewModelScope.launch {
            discoverVehicleAndPids(active, _state.value.activeSourceTag)
        }
    }

    private suspend fun discoverVehicleAndPids(active: ObdTransport, tag: DataSourceTag) {
        val adapterId = active.sendCommand(ElmProtocol.CMD_ADAPTER_ID)
        val protoDesc = active.sendCommand(ElmProtocol.CMD_PROTOCOL_DESC)
        val protoNum = active.sendCommand(ElmProtocol.CMD_GET_PROTOCOL_NUM)
        val voltsText = active.sendCommand(ElmProtocol.CMD_ADAPTER_VOLTS)

        val vinRaw = active.sendCommand(ElmProtocol.CMD_VIN)
        val calRaw = active.sendCommand(ElmProtocol.CMD_CAL_ID)
        val cvnRaw = active.sendCommand(ElmProtocol.CMD_CVN)
        val ecuNameRaw = active.sendCommand(ElmProtocol.CMD_ECU_NAME)

        val vin = PidDecoder.decodeMode09Ascii(vinRaw, ElmProtocol.CMD_VIN).orEmpty()
        val calId = PidDecoder.decodeMode09Ascii(calRaw, ElmProtocol.CMD_CAL_ID).orEmpty()
        val cvn = PidDecoder.decodeMode09Hex(cvnRaw, ElmProtocol.CMD_CVN).orEmpty()
        val ecuName = PidDecoder.decodeMode09Ascii(ecuNameRaw, ElmProtocol.CMD_ECU_NAME).orEmpty()

        val found = linkedSetOf<String>()
        for (bitmapPid in ElmProtocol.PID_BITMAP_COMMANDS) {
            val raw = active.sendCommand(bitmapPid)
            val parsed = PidCatalog.parseSupportedBitmap(raw, bitmapPid)
            found.addAll(parsed)
            if (!parsed.contains("01%02X".format(bitmapPid.substring(2, 4).toInt(16) + 0x20))) {
                break
            }
        }
        supportedPidCodes = found

        var fuelCodeLabel = ""
        if (found.contains("0151")) {
            val fRaw = active.sendCommand("0151")
            val fRes = PidDecoder.decode(fRaw, "0151")
            if (fRes.ok && fRes.value != null) {
                fuelCodeLabel = PidCatalog.fuelTypeNameFromCode(fRes.value.toInt())
                recordDiscoveredValue("0151", fRes.value, fRaw, fRes.ecu, "OK")
            }
        }

        val probeList = found.filter { PidCatalog.lookup(it) != null }.take(18)
        for (pid in probeList) {
            if (discoveredStats.containsKey(pid)) continue
            val raw = active.sendWithBroadcastFallback(pid)
            val res = PidDecoder.decode(raw, pid)
            if (res.ok && res.value != null) {
                updateCache(pid, res.value)
                recordDiscoveredValue(pid, res.value, raw, res.ecu, "OK")
            }
        }

        val updatedProfile = _state.value.vehicleProfile.copy(
            detectedVin = vin,
            detectedCalId = calId,
            detectedCvn = cvn,
            detectedEcuName = ecuName,
            detectedFuelCode = fuelCodeLabel
        )
        _state.value = _state.value.copy(
            adapterInfo = AdapterInfo(
                adapterId = adapterId.take(40),
                protocolDesc = protoDesc.take(48),
                protocolNum = protoNum.take(8),
                batteryVoltageText = voltsText.take(12),
                supportsCanBatch = active.supportsBatching
            ),
            vehicleProfile = updatedProfile,
            vin = vin.ifEmpty { "Unavailable" },
            calId = calId.ifEmpty { "Unavailable" },
            discoveredPids = buildDiscoveredList(tag),
            discoveryStatus = "Discovered ${found.size} PIDs (${probeList.size} decoded)",
            rawLogs = RawCommLog.snapshot(120)
        )
    }

    private fun recordDiscoveredValue(pid: String, value: Double, raw: String, ecu: String, status: String) {
        val now = System.currentTimeMillis()
        val existing = discoveredStats[pid]
        if (existing == null) {
            discoveredStats[pid] = PidStats(value, value, value, 1, value, raw.replace("\r", " "), ecu, now, status)
        } else {
            if (value < existing.min) existing.min = value
            if (value > existing.max) existing.max = value
            existing.sum += value
            existing.count += 1
            existing.lastVal = value
            existing.lastRaw = raw.replace("\r", " ")
            if (ecu.isNotEmpty()) existing.lastEcu = ecu
            existing.lastTs = now
            existing.status = status
        }
    }

    private fun buildDiscoveredList(tag: DataSourceTag): List<DiscoveredPid> {
        val keys = (discoveredStats.keys + supportedPidCodes + PidCatalog.specs.keys.take(12)).distinct()
        return keys.mapNotNull { pid ->
            val spec = PidCatalog.lookup(pid)
            val stat = discoveredStats[pid]
            val isSupported = supportedPidCodes.contains(pid) || stat != null
            if (spec == null && stat == null) return@mapNotNull null
            DiscoveredPid(
                pid = pid,
                name = spec?.name ?: "PID $pid",
                description = spec?.description ?: "Supported vehicle PID",
                category = spec?.category?.label ?: "Other Modules",
                unit = spec?.unit.orEmpty(),
                rawHex = stat?.lastRaw.orEmpty(),
                value = stat?.lastVal,
                minVal = stat?.min,
                maxVal = stat?.max,
                avgVal = stat?.let { if (it.count > 0) it.sum / it.count else null },
                ecu = stat?.lastEcu.orEmpty(),
                timestampMs = stat?.lastTs ?: 0L,
                status = stat?.status ?: if (isSupported) "SUPPORTED" else "UNAVAILABLE",
                supported = isSupported,
                source = if (stat != null) tag else DataSourceTag.UNAVAILABLE
            )
        }
    }

    private fun updateAccelTimers(nowMs: Long) {
        if (speed < 1.0) {
            accelArmed = true
            accelStartMs = 0L
            reached60 = false
            return
        }
        if (accelArmed && accelStartMs == 0L && speed >= 2.0) {
            accelStartMs = nowMs
        }
        if (accelArmed && accelStartMs > 0L) {
            val dt = (nowMs - accelStartMs) / 1000.0
            if (!reached60 && speed >= 60.0) {
                reached60 = true
                if (best0To60S == null || dt < best0To60S!!) best0To60S = dt
            }
            if (speed >= 100.0) {
                if (best0To100S == null || dt < best0To100S!!) best0To100S = dt
                accelArmed = false
                accelStartMs = 0L
            }
        }
    }

    fun readDtcs() {
        val active = transport ?: return
        if (!active.isConnected) return
        viewModelScope.launch {
            val confirmedRaw = active.sendWithHeaders(ElmProtocol.CMD_DTC_CONFIRMED)
            val pendingRaw = active.sendWithHeaders(ElmProtocol.CMD_DTC_PENDING)
            val permanentRaw = active.sendWithHeaders(ElmProtocol.CMD_DTC_PERMANENT)
            val confirmed = DtcDecoder.decodeMode03(confirmedRaw)
            val pending = DtcDecoder.decodeMode07(pendingRaw)
            val permanent = DtcDecoder.decodeMode0A(permanentRaw)

            val allFound = confirmed + pending + permanent
            if (allFound.isNotEmpty()) {
                val now = System.currentTimeMillis()
                val historyRows = allFound.map { d ->
                    val info = DtcCatalog.lookup(d.code)
                    DtcHistoryEntity(
                        timestampMs = now,
                        code = d.code,
                        status = d.status,
                        severity = info.severity,
                        ecu = d.ecu,
                        title = info.title,
                        sourceMode = active.modeName
                    )
                }
                withContext(Dispatchers.IO) { dtcHistDao.insertAll(historyRows) }
            }

            val readinessRaw = active.sendCommand(ElmProtocol.CMD_MONITOR_STATUS)
            val readiness = PidDecoder.decodeMode0101(readinessRaw)

            val ffDtcRaw = active.sendCommand(ElmProtocol.CMD_FREEZE_FRAME_DTC)
            val ffRpmRaw = active.sendCommand(ElmProtocol.CMD_FREEZE_FRAME_RPM)
            val ffCoolantRaw = active.sendCommand(ElmProtocol.CMD_FREEZE_FRAME_COOLANT)
            val ffSpeedRaw = active.sendCommand(ElmProtocol.CMD_FREEZE_FRAME_SPEED)
            val freezeFrame = FreezeFrameData(
                dtcCode = PidDecoder.decodeFreezeFrameDtc(ffDtcRaw),
                rpm = PidDecoder.decodeMode02(ffRpmRaw, "020C").value,
                coolantC = PidDecoder.decodeMode02(ffCoolantRaw, "0205").value,
                speedKmh = PidDecoder.decodeMode02(ffSpeedRaw, "020D").value,
                raw = ffDtcRaw
            )

            _state.value = _state.value.copy(
                dtcs = confirmed,
                pendingDtcs = pending,
                permanentDtcs = permanent,
                readiness = readiness,
                freezeFrame = freezeFrame,
                diagMessage = "Modes 0101/02/03/07/0A updated (history saved)",
                rawLogs = RawCommLog.snapshot(120)
            )
            refreshHistoryFromDb()
        }
    }

    fun clearDtcs() {
        val active = transport ?: return
        if (!active.isConnected) return
        viewModelScope.launch {
            active.sendCommand(ElmProtocol.CMD_CLEAR_DTC)
            _state.value = _state.value.copy(
                dtcs = emptyList(),
                pendingDtcs = emptyList(),
                permanentDtcs = emptyList(),
                freezeFrame = null,
                diagMessage = "Mode 04 clear command sent (prior scan preserved in History)",
                rawLogs = RawCommLog.snapshot(120)
            )
        }
    }

    fun readExtendedInfo() {
        val active = transport ?: return
        if (!active.isConnected) return
        viewModelScope.launch {
            val vinRaw = active.sendCommand(ElmProtocol.CMD_VIN)
            val calRaw = active.sendCommand(ElmProtocol.CMD_CAL_ID)
            val m05Raw = active.sendCommand(ElmProtocol.CMD_MODE05_O2)
            val m06Raw = active.sendCommand(ElmProtocol.CMD_OBD_MONITOR_TEST)
            val vin = PidDecoder.decodeMode09Ascii(vinRaw, ElmProtocol.CMD_VIN) ?: "Unavailable"
            val calId = PidDecoder.decodeMode09Ascii(calRaw, ElmProtocol.CMD_CAL_ID) ?: "Unavailable"
            val m05 = PidDecoder.decodeMode05(m05Raw)
            val tests = PidDecoder.decodeMode06(m06Raw)
            _state.value = _state.value.copy(
                vin = vin,
                calId = calId,
                mode05 = m05,
                mode06Tests = tests,
                diagMessage = "Modes 05 / 06 / 09 updated",
                rawLogs = RawCommLog.snapshot(120)
            )
        }
    }

    fun exportCsv() {
        val id = tripId
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                val rows = dao.getTripRows(id)
                CsvExporter.exportTripWithDownloads(getApplication(), id, rows)
            }
            _state.value = _state.value.copy(
                exportMessage = "Saved: ${outcome.publicLocation}",
                lastExportUri = outcome.shareUri,
                lastExportMime = "text/csv",
                lastExportFile = outcome.file
            )
        }
    }

    fun exportJsonReport() {
        val id = tripId
        val s = _state.value
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                val rows = dao.getTripRows(id)
                CsvExporter.exportSessionJson(
                    getApplication(),
                    id,
                    s.vehicleProfile,
                    s.adapterInfo,
                    s.discoveredPids,
                    s.dtcs + s.pendingDtcs + s.permanentDtcs,
                    rows,
                    s.redactVinOnExport
                )
            }
            _state.value = _state.value.copy(
                exportMessage = "Saved JSON: ${outcome.publicLocation}",
                lastExportUri = outcome.shareUri,
                lastExportMime = "application/json",
                lastExportFile = outcome.file
            )
        }
    }

    fun exportRawLogFile() {
        val id = tripId
        val s = _state.value
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                CsvExporter.exportRawLog(getApplication(), id, s.redactVinOnExport, s.vehicleProfile.detectedVin)
            }
            _state.value = _state.value.copy(
                exportMessage = "Saved Raw Log: ${outcome.publicLocation}",
                lastExportUri = outcome.shareUri,
                lastExportMime = "text/plain",
                lastExportFile = outcome.file
            )
        }
    }

    fun uploadLatestCsv(overrideUrl: String? = null, usePutRaw: Boolean = false) {
        val id = tripId
        val url = (overrideUrl ?: _state.value.remoteUploadUrl).trim()
        val token = _state.value.remoteAuthToken
        viewModelScope.launch {
            _state.value = _state.value.copy(remoteStatus = "Preparing CSV & uploading...")
            val file = withContext(Dispatchers.IO) {
                val existing = _state.value.lastExportFile?.takeIf { it.exists() && it.name.endsWith(".csv") }
                existing ?: CsvExporter.exportTrip(getApplication(), id, dao.getTripRows(id))
            }
            val result = RemoteSyncManager.uploadFile(url, file, "text/csv", token, usePutRaw)
            _state.value = _state.value.copy(remoteStatus = result.message)
        }
    }

    fun downloadRemoteCsv(overrideUrl: String? = null, autoReplay: Boolean = false) {
        val url = (overrideUrl ?: _state.value.remoteDownloadUrl).trim()
        val token = _state.value.remoteAuthToken
        viewModelScope.launch {
            _state.value = _state.value.copy(remoteStatus = "Downloading CSV...")
            val result = RemoteSyncManager.downloadCsv(getApplication(), url, token)
            _state.value = _state.value.copy(
                remoteStatus = result.message,
                lastExportFile = result.downloadedFile ?: _state.value.lastExportFile
            )
            if (autoReplay && result.ok && result.replayRows.isNotEmpty()) {
                startReplay(result.replayRows, _state.value.replaySpeed)
            }
        }
    }

    fun saveAiProviderConfig(endpointUrl: String, apiKey: String, modelName: String) {
        val url = endpointUrl.trim()
        val key = apiKey.trim()
        val model = modelName.trim().ifBlank { "gemini-2.0-flash" }
        prefs.edit()
            .putString("ai_endpoint_url", url)
            .putString("ai_api_key", key)
            .putString("ai_model_name", model)
            .apply()
        val ready = url.isNotBlank() && key.isNotBlank()
        _state.value = _state.value.copy(
            aiEndpointUrl = url,
            aiApiKey = key,
            aiModelName = model,
            aiApiStatus = if (ready) "Saved ($model). Tap Test API or Ask AI." else "Saved URL/model. Paste your API key to enable Live AI."
        )
    }

    fun testAiApi() {
        val s = _state.value
        if (s.aiEndpointUrl.isBlank()) {
            _state.value = s.copy(aiApiStatus = "Choose a provider preset (Gemini/Groq/OpenAI/OpenRouter) first.")
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(aiSourceBadge = "TESTING...", aiApiStatus = "Calling ${s.aiModelName}...")
            val res = RemoteSyncManager.askRemoteAiWithStatus(
                s.aiEndpointUrl,
                s.aiApiKey,
                s.aiModelName,
                "Reply with exactly: OK",
                "Connection check"
            )
            _state.value = _state.value.copy(
                aiSourceBadge = if (res.answer != null) "LIVE AI READY" else "API ERROR",
                aiApiStatus = res.statusMessage
            )
        }
    }

    private fun buildAiContext(): AiContext {
        val s = _state.value
        val pullsText = s.gearBenchmarks.filter { it.bestTimeS != null }.joinToString(", ") {
            "${it.label}=${String.format(Locale.US, "%.2fs", it.bestTimeS)}"
        }
        val readinessText = s.readiness?.let {
            "MIL=${if (it.milOn) "ON" else "OFF"}, DTCs=${it.dtcCount}, Incomplete=${it.incompleteMonitors.joinToString("/").ifBlank { "None" }}"
        }.orEmpty()
        val corrText = s.correlations.joinToString(", ") { pair ->
            val rStr = pair.r?.let { String.format(Locale.US, "%+.2f", it) } ?: "--"
            "${pair.label}=$rStr"
        }
        return AiContext(
            profile = s.vehicleProfile,
            rpm = s.rpm,
            speedKmh = s.speedKmh,
            coolantC = s.coolantC,
            voltageV = s.voltageV,
            totalTrimPct = s.totalTrimPct,
            avgKmPerL = s.avgKmPerL,
            idleCostInr = s.idleCostInr,
            supportedPidCount = supportedPidCodes.size,
            dtcs = s.dtcs + s.pendingDtcs + s.permanentDtcs,
            freezeFrame = s.freezeFrame,
            alerts = s.anomalyAlerts,
            recentRepairs = s.repairHistory,
            throttlePct = s.throttlePct,
            engineLoadPct = s.engineLoadPct,
            brakeEstPct = s.brakeEstPct,
            fuelRateLph = s.currentFuelRateLph,
            estimatedGear = s.estimatedGear,
            best0To60S = s.best0To60S,
            best0To100S = s.best0To100S,
            gearPullSummary = pullsText,
            readinessSummary = readinessText,
            correlationsSummary = corrText
        )
    }

    fun askAi(question: String) {
        val q = question.trim()
        if (q.isEmpty()) return
        val s = _state.value
        val ctx = buildAiContext()
        viewModelScope.launch {
            if (s.aiEndpointUrl.isNotBlank() && s.aiApiKey.isNotBlank()) {
                _state.value = _state.value.copy(aiSourceBadge = "THINKING...", aiApiStatus = "Asking ${s.aiModelName}...")
                val res = RemoteSyncManager.askRemoteAiWithStatus(
                    s.aiEndpointUrl,
                    s.aiApiKey,
                    s.aiModelName,
                    AiMechanic.buildSystemContext(ctx),
                    q
                )
                if (res.answer != null) {
                    _state.value = _state.value.copy(
                        aiAnswer = res.answer,
                        aiSourceBadge = "LIVE AI API",
                        aiApiStatus = res.statusMessage
                    )
                    return@launch
                }
                _state.value = _state.value.copy(
                    aiAnswer = AiMechanic.answerOffline(q, ctx),
                    aiSourceBadge = "OFFLINE FALLBACK",
                    aiApiStatus = res.statusMessage
                )
            } else {
                _state.value = _state.value.copy(
                    aiAnswer = AiMechanic.answerOffline(q, ctx),
                    aiSourceBadge = "OFFLINE",
                    aiApiStatus = "Offline mode — add an API key above for full LLM answers."
                )
            }
        }
    }

    fun askAiFullCarReport() {
        val s = _state.value
        val ctx = buildAiContext()
        val fullPrompt = "Give me a complete, honest report of EVERYTHING currently going on with my car based on the live telemetry, DTCs, readiness, gear benchmarks, and fuel economy, followed by a clear prioritized checklist of what needs to be done (Critical fixes -> Maintenance -> Safe Tuning/Performance improvements)."
        viewModelScope.launch {
            if (s.aiEndpointUrl.isNotBlank() && s.aiApiKey.isNotBlank()) {
                _state.value = _state.value.copy(aiSourceBadge = "THINKING...", aiApiStatus = "Generating live AI full car report...")
                val res = RemoteSyncManager.askRemoteAiWithStatus(
                    s.aiEndpointUrl,
                    s.aiApiKey,
                    s.aiModelName,
                    AiMechanic.buildSystemContext(ctx),
                    fullPrompt
                )
                if (res.answer != null) {
                    _state.value = _state.value.copy(
                        aiAnswer = res.answer,
                        aiSourceBadge = "LIVE AI API",
                        aiApiStatus = res.statusMessage
                    )
                    return@launch
                }
                _state.value = _state.value.copy(
                    aiAnswer = AiMechanic.generateFullCarReport(ctx),
                    aiSourceBadge = "OFFLINE FALLBACK",
                    aiApiStatus = res.statusMessage
                )
            } else {
                _state.value = _state.value.copy(
                    aiAnswer = AiMechanic.generateFullCarReport(ctx),
                    aiSourceBadge = "OFFLINE REPORT",
                    aiApiStatus = "Generated offline from live car data. Add an API key above for full LLM prose."
                )
            }
        }
    }

    fun addRepairRecord(recordType: String, title: String, costInr: Double, notes: String) {
        if (title.isBlank()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                repairDao.insert(
                    RepairRecordEntity(
                        timestampMs = System.currentTimeMillis(),
                        recordType = recordType,
                        title = title.trim(),
                        costInr = costInr.coerceAtLeast(0.0),
                        notes = notes.trim()
                    )
                )
            }
            refreshHistoryFromDb()
        }
    }

    fun updateTripRecord(tripId: String, distanceKm: Double, costInr: Double, notes: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                tripDao.updateTrip(tripId, distanceKm.coerceAtLeast(0.0), costInr.coerceAtLeast(0.0), notes.trim())
            }
            refreshHistoryFromDb()
        }
    }

    fun deleteTripRecord(tripId: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { tripDao.deleteTrip(tripId) }
            refreshHistoryFromDb()
        }
    }

    fun clearRawLogs() {
        RawCommLog.clear()
        _state.value = _state.value.copy(rawLogs = emptyList())
    }

    fun disconnect() {
        val now = System.currentTimeMillis()
        if (sampleStatCount > 0) {
            viewModelScope.launch(Dispatchers.IO) { persistCurrentTripSync(now) }
        }
        pollJob?.cancel()
        pollJob = null
        val active = transport
        transport = null
        if (active != null) {
            viewModelScope.launch { active.disconnect() }
        }
        _state.value = _state.value.copy(connected = false, paused = false, statusText = "Disconnected")
    }

    private suspend fun persistCurrentTrip(nowMs: Long) {
        withContext(Dispatchers.IO) { persistCurrentTripSync(nowMs) }
    }

    private suspend fun persistCurrentTripSync(nowMs: Long) {
        if (sampleStatCount <= 0) return
        val avgSpd = speedSum / sampleStatCount
        val avgRpm = rpmSum / sampleStatCount
        val avgKmL = if (tripFuelLiters > 1e-5) tripDistanceKm / tripFuelLiters else 0.0
        val fuelPrice = _state.value.fuelPriceInr
        val cost = tripFuelLiters * fuelPrice
        val costPerKm = if (tripDistanceKm > 0.05) cost / tripDistanceKm else 0.0
        tripDao.upsert(
            TripRecordEntity(
                tripId = tripId,
                startMs = startMs,
                endMs = nowMs,
                durationS = ((nowMs - startMs) / 1000.0).coerceAtLeast(1.0),
                drivingDurationS = drivingDurationS,
                idleDurationS = idleDurationS,
                distanceKm = tripDistanceKm,
                avgSpeedKmh = avgSpd,
                maxSpeedKmh = maxSpeedKmh,
                avgRpm = avgRpm,
                maxRpm = maxRpm,
                maxCoolantC = maxCoolantC,
                fuelUsedL = tripFuelLiters,
                idleFuelL = idleFuelLiters,
                avgKmPerL = avgKmL,
                fuelCostInr = cost,
                costPerKmInr = costPerKm,
                fuelType = _state.value.fuelType.label,
                fuelPriceInr = fuelPrice,
                mode = activeModeName
            )
        )
    }

    private fun computeUpgrades(): List<UpgradeRecommendation> =
        UpgradeAdvisor.recommend(
            fuelType = _state.value.fuelType.label,
            totalTrimPct = stft + ltft,
            coolantC = coolant,
            voltageV = voltage,
            intakeAirC = iat,
            idleWasteInr = idleFuelLiters * _state.value.fuelPriceInr
        )

    fun resetGearBenchmarks() {
        gearEngine.reset()
        _state.value = _state.value.copy(
            gearStats = emptyList(),
            gearBenchmarks = emptyList(),
            estimatedGear = "N/Idle",
            rpmSpeedRatio = 0.0
        )
    }

    private fun updateCache(pid: String, value: Double) {
        when (pid) {
            "0104" -> engineLoad = value
            "0105" -> coolant = value
            "0106" -> stft = value
            "0107" -> ltft = value
            "010C" -> rpm = value
            "010D" -> speed = value
            "010F" -> iat = value
            "0110" -> maf = value
            "0111" -> throttle = value
            "0142" -> voltage = value
            "0143" -> if (engineLoad == 0.0) engineLoad = value
            "015E" -> directFuelRateLph = value
        }
    }

    private fun newTripId(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    override fun onCleared() {
        super.onCleared()
        disconnect()
        embeddedApi.stop()
    }
}
