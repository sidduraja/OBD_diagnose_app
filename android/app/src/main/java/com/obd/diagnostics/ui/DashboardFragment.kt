package com.obd.diagnostics.ui

import android.animation.ObjectAnimator
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.github.mikephil.charting.charts.LineChart
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.data.LineData
import com.github.mikephil.charting.data.LineDataSet
import com.obd.diagnostics.MainActivity
import com.obd.diagnostics.R
import com.obd.diagnostics.databinding.FragmentDashboardBinding
import com.obd.diagnostics.vm.FuelType
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

class DashboardFragment : Fragment() {
    private var _binding: FragmentDashboardBinding? = null
    private val binding get() = _binding!!
    private var showKmLChart = false
    private var pulseAnim: ObjectAnimator? = null
    private var lastHealthStatus = "OK"

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentDashboardBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val host = requireActivity() as MainActivity
        val vm = host.vm

        setupGauges(vm.state.value.useMph)
        setupChart(binding.fuelUsageChart)
        setupChart(binding.rpmChart)
        setupChart(binding.voltageChart)

        val pressViews = listOf(
            binding.btnConnect, binding.btnPause, binding.btnReplayCsv,
            binding.btnExport, binding.btnShareExport, binding.btnUploadCsv,
            binding.btnFuelType, binding.btnSavePrice, binding.btnResetPeaks
        )
        pressViews.forEach { AnimExt.attachPressScale(it) }

        binding.etFuelPrice.setText(String.format(Locale.US, "%.0f", vm.state.value.fuelPriceInr))

        binding.switchSim.setOnCheckedChangeListener { _, checked -> vm.setSimulatorMode(checked) }
        binding.btnPause.setOnClickListener { vm.togglePause() }
        binding.btnConnect.setOnClickListener {
            if (vm.state.value.connected) {
                vm.disconnect()
            } else if (vm.state.value.simulatorMode) {
                vm.startSession()
            } else {
                host.requestLiveConnect()
            }
        }
        binding.btnResetPeaks.setOnClickListener {
            binding.gaugeSpeed.resetPeak()
            binding.gaugeRpm.resetPeak()
            binding.gaugeThrottle.resetPeak()
            binding.gaugeBrake.resetPeak()
            binding.gaugeLoad.resetPeak()
        }
        binding.btnReplayCsv.setOnClickListener { host.requestCsvReplay() }
        binding.btnSpeed1x.setOnClickListener { vm.setReplaySpeed(1) }
        binding.btnSpeed2x.setOnClickListener { vm.setReplaySpeed(2) }
        binding.btnSpeed5x.setOnClickListener { vm.setReplaySpeed(5) }
        binding.btnFuelGraphLph.setOnClickListener { showKmLChart = false }
        binding.btnFuelGraphKmL.setOnClickListener { showKmLChart = true }

        binding.btnFuelType.setOnClickListener {
            val all = FuelType.entries
            val next = all[(all.indexOf(vm.state.value.fuelType) + 1) % all.size]
            vm.setFuelType(next)
            binding.etFuelPrice.setText(String.format(Locale.US, "%.0f", next.defaultPriceInr))
            vm.setFuelPriceInr(next.defaultPriceInr)
        }
        binding.btnSavePrice.setOnClickListener {
            val parsed = binding.etFuelPrice.text.toString().trim().toDoubleOrNull()
            if (parsed != null) vm.setFuelPriceInr(parsed)
        }
        binding.btnExport.setOnClickListener { vm.exportCsv() }
        binding.btnShareExport.setOnClickListener {
            val s = vm.state.value
            host.shareExportUri(s.lastExportUri, s.lastExportMime, "OBD Trip Report")
        }
        binding.btnUploadCsv.setOnClickListener {
            if (vm.state.value.remoteUploadUrl.isBlank()) {
                binding.tvExportMsg.text = "Set Upload URL in More → Settings first."
            } else {
                vm.uploadLatestCsv()
            }
        }

        val idleBtnBg = ColorStateList.valueOf(Color.parseColor("#1E242E"))
        val lightText = ContextCompat.getColor(requireContext(), R.color.text_primary)
        val activeBg = ColorStateList.valueOf(ContextCompat.getColor(requireContext(), R.color.accent_blue))
        val darkText = ContextCompat.getColor(requireContext(), R.color.bg_dark)

        listOf(binding.btnPause, binding.btnReplayCsv, binding.btnFuelType, binding.btnSavePrice, binding.btnResetPeaks, binding.btnShareExport, binding.btnUploadCsv).forEach { btn ->
            btn.backgroundTintList = idleBtnBg
            btn.setTextColor(lightText)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.state.collect { s ->
                    val ctx = requireContext()
                    val spdDisplay = if (s.useMph) s.speedKmh * 0.621371 else s.speedKmh
                    val spdUnit = if (s.useMph) "mph" else "km/h"
                    val spdMax = if (s.useMph) 120f else 180f

                    binding.gaugeSpeed.configure(
                        label = "SPEED",
                        unit = spdUnit,
                        minVal = 0f,
                        maxVal = spdMax,
                        format = "%.0f",
                        normalColor = Color.parseColor("#38BDF8"),
                        warnAt = 0.55f,
                        critAt = 0.78f,
                        badge = s.activeSourceTag.label
                    )
                    binding.gaugeSpeed.setValue(spdDisplay.toFloat())
                    binding.gaugeRpm.setBadge(s.activeSourceTag.label)
                    binding.gaugeRpm.setValue(s.rpm.toFloat())
                    binding.gaugeThrottle.setValue(s.throttlePct.toFloat())
                    binding.gaugeBrake.setValue(s.brakeEstPct.toFloat())
                    binding.gaugeLoad.setValue(s.engineLoadPct.toFloat())
                    binding.shiftLightBar.setRpm(s.rpm.toFloat(), s.shiftAlertRpm.toFloat())

                    binding.tvVehicleHeader.text = s.vehicleProfile.displayName()
                    binding.tvSourceBadge.text = s.activeSourceTag.label
                    binding.tvGearPill.text = s.estimatedGear
                    binding.tvDrivingMode.text = s.drivingModeTag
                    val modeColorRes = when (s.drivingModeTag) {
                        "ALERT", "BRAKE" -> R.color.status_critical
                        "SPORT" -> R.color.status_warn
                        "ECO" -> R.color.status_ok
                        else -> R.color.text_muted
                    }
                    binding.tvDrivingMode.setTextColor(ContextCompat.getColor(ctx, modeColorRes))
                    binding.tvDrivingTip.text = s.drivingStyleTip

                    binding.tvStatus.text = "${s.statusText} • ${s.loggedRows} rows • ${s.adapterInfo.protocolDesc.ifBlank { "No link" }}"
                    binding.tvLinkHealth.text = String.format(
                        Locale.US,
                        "Latency: %d ms • %.1f Hz • Drops: %.1f%%",
                        s.latencyMs, s.effectiveHz, s.dropRatePct
                    )

                    if (s.connected && !s.paused) {
                        binding.viewStatusDot.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.status_ok))
                        if (pulseAnim == null) pulseAnim = AnimExt.startPulse(binding.viewStatusDot)
                    } else if (s.paused) {
                        AnimExt.stopPulse(binding.viewStatusDot, pulseAnim)
                        pulseAnim = null
                        binding.viewStatusDot.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.status_warn))
                    } else {
                        AnimExt.stopPulse(binding.viewStatusDot, pulseAnim)
                        pulseAnim = null
                        binding.viewStatusDot.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.text_muted))
                    }

                    binding.btnConnect.text = if (s.connected) "Stop" else "Start"
                    binding.btnConnect.backgroundTintList = if (s.connected) {
                        ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.status_critical))
                    } else activeBg
                    binding.btnConnect.setTextColor(if (s.connected) lightText else darkText)
                    binding.btnPause.text = if (s.paused) "Resume" else "Pause"

                    val coolColor = when {
                        s.coolantC >= 106.0 -> R.color.status_critical
                        s.coolantC >= 98.0 -> R.color.status_warn
                        s.coolantC in 1.0..65.0 -> R.color.accent_blue
                        else -> R.color.status_ok
                    }
                    binding.tvCoolant.text = String.format(Locale.US, "%.1f°C", s.coolantC)
                    binding.tvCoolant.setTextColor(ContextCompat.getColor(ctx, coolColor))

                    val voltColor = when {
                        s.voltageV <= 0.5 -> R.color.text_primary
                        s.voltageV < 11.5 -> R.color.status_critical
                        s.voltageV < 12.3 || s.voltageV > 14.9 -> R.color.status_warn
                        else -> R.color.status_ok
                    }
                    binding.tvVoltage.text = String.format(Locale.US, "%.2fV", s.voltageV)
                    binding.tvVoltage.setTextColor(ContextCompat.getColor(ctx, voltColor))

                    val trimColor = when {
                        abs(s.totalTrimPct) >= 20.0 -> R.color.status_critical
                        abs(s.totalTrimPct) >= 10.0 -> R.color.status_warn
                        else -> R.color.status_ok
                    }
                    binding.tvTrim.text = String.format(Locale.US, "%+.1f%%", s.totalTrimPct)
                    binding.tvTrim.setTextColor(ContextCompat.getColor(ctx, trimColor))

                    binding.tvInstKmL.text = String.format(Locale.US, "%.1f", s.instantKmPerL)
                    binding.tvFuelRateTile.text = String.format(Locale.US, "%.2f", s.currentFuelRateLph)
                    binding.tvTripCostTile.text = String.format(Locale.US, "₹%.2f", s.tripCostInr)

                    binding.tvExportMsg.text = listOf(s.exportMessage, s.remoteStatus)
                        .filter { it.isNotBlank() }
                        .joinToString("\n")

                    binding.btnFuelType.text = s.fuelType.label
                    binding.tvEconomicsSummary.text = String.format(
                        Locale.US,
                        "Avg: %.1f km/L • Trip: %.2f L (₹%.2f)\nIdling Waste: %.3f L (₹%.2f)",
                        s.avgKmPerL, s.tripFuelLiters, s.tripCostInr, s.idleFuelLiters, s.idleCostInr
                    )
                    val t60 = s.best0To60S?.let { String.format(Locale.US, "%.2f s", it) } ?: "-- s"
                    val t100 = s.best0To100S?.let { String.format(Locale.US, "%.2f s", it) } ?: "-- s"
                    binding.tvPerfTimers.text = "0–60: $t60 • 0–100: $t100 • Est Gear: ${s.estimatedGear}"
                    binding.tvFuelMethod.text = String.format(
                        Locale.US,
                        "Fuel Calc: %s • Live: %.2f L/h",
                        s.fuelCalcMethod,
                        s.currentFuelRateLph
                    )

                    if (s.hapticAlerts && s.healthStatus == "CRITICAL" && lastHealthStatus != "CRITICAL") {
                        binding.root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    }
                    lastHealthStatus = s.healthStatus

                    val badgeColor = when (s.healthStatus) {
                        "CRITICAL" -> R.color.status_critical
                        "WARN" -> R.color.status_warn
                        else -> R.color.status_ok
                    }
                    binding.tvHealthBadge.text = s.healthStatus
                    binding.tvHealthBadge.setTextColor(ContextCompat.getColor(ctx, badgeColor))
                    binding.tvAnomalyFeed.text = if (s.anomalyAlerts.isEmpty()) {
                        "All monitored sensors within normal thresholds."
                    } else {
                        s.anomalyAlerts.joinToString("\n") { a ->
                            "[${a.severity}] ${a.ruleName}: ${a.reason}"
                        }
                    }

                    val speedBtns = listOf(1 to binding.btnSpeed1x, 2 to binding.btnSpeed2x, 5 to binding.btnSpeed5x)
                    for ((mult, btn) in speedBtns) {
                        val selected = s.replaySpeed == mult
                        btn.backgroundTintList = if (selected) activeBg else idleBtnBg
                        btn.setTextColor(if (selected) darkText else lightText)
                    }

                    binding.btnFuelGraphLph.backgroundTintList = if (!showKmLChart) activeBg else idleBtnBg
                    binding.btnFuelGraphLph.setTextColor(if (!showKmLChart) darkText else lightText)
                    binding.btnFuelGraphKmL.backgroundTintList = if (showKmLChart) activeBg else idleBtnBg
                    binding.btnFuelGraphKmL.setTextColor(if (showKmLChart) darkText else lightText)

                    if (showKmLChart) {
                        updateChart(binding.fuelUsageChart, s.fuelKmLHistory, "Efficiency (km/L)", Color.parseColor("#22C55E"))
                    } else {
                        updateChart(binding.fuelUsageChart, s.fuelRateLphHistory, "Fuel Rate (L/h)", Color.parseColor("#F59E0B"))
                    }
                    updateChart(binding.rpmChart, s.rpmHistory, "RPM", Color.parseColor("#38BDF8"))
                    updateChart(binding.voltageChart, s.voltageHistory, "Voltage (V)", Color.parseColor("#22C55E"))
                }
            }
        }
    }

    private fun setupGauges(useMph: Boolean) {
        binding.gaugeSpeed.configure(
            label = "SPEED",
            unit = if (useMph) "mph" else "km/h",
            minVal = 0f,
            maxVal = if (useMph) 120f else 180f,
            format = "%.0f",
            normalColor = Color.parseColor("#38BDF8"),
            warnAt = 0.55f,
            critAt = 0.78f
        )
        binding.gaugeRpm.configure(
            label = "RPM",
            unit = "r/min",
            minVal = 0f,
            maxVal = 7000f,
            format = "%.0f",
            normalColor = Color.parseColor("#22C55E"),
            warnAt = 0.50f,
            critAt = 0.78f
        )
        binding.gaugeThrottle.configure(
            label = "THROTTLE",
            unit = "%",
            minVal = 0f,
            maxVal = 100f,
            format = "%.0f",
            normalColor = Color.parseColor("#38BDF8"),
            warnAt = 0.45f,
            critAt = 0.78f
        )
        binding.gaugeBrake.configure(
            label = "BRAKES",
            unit = "%",
            minVal = 0f,
            maxVal = 100f,
            format = "%.0f",
            normalColor = Color.parseColor("#9CA3AF"),
            warnAt = 0.18f,
            critAt = 0.55f,
            badge = "CALC"
        )
        binding.gaugeLoad.configure(
            label = "LOAD",
            unit = "%",
            minVal = 0f,
            maxVal = 100f,
            format = "%.0f",
            normalColor = Color.parseColor("#22C55E"),
            warnAt = 0.55f,
            critAt = 0.80f
        )
    }

    private fun setupChart(chart: LineChart) {
        chart.description.isEnabled = false
        chart.setDrawGridBackground(false)
        chart.legend.textColor = Color.parseColor("#E5E7EB")
        chart.xAxis.textColor = Color.parseColor("#9CA3AF")
        chart.xAxis.gridColor = Color.parseColor("#1E242E")
        chart.axisLeft.textColor = Color.parseColor("#9CA3AF")
        chart.axisLeft.gridColor = Color.parseColor("#1E242E")
        chart.axisRight.isEnabled = false
        chart.setNoDataTextColor(Color.parseColor("#6B7280"))
    }

    private fun updateChart(chart: LineChart, points: List<Pair<Float, Float>>, label: String, color: Int) {
        if (points.isEmpty()) return
        val entries = points.map { Entry(it.first, it.second) }
        val dataSet = LineDataSet(entries, label).apply {
            this.color = color
            lineWidth = 2f
            setDrawCircles(false)
            setDrawValues(false)
            mode = LineDataSet.Mode.CUBIC_BEZIER
            cubicIntensity = 0.14f
        }
        chart.data = LineData(dataSet)
        chart.invalidate()
    }

    override fun onDestroyView() {
        AnimExt.stopPulse(binding.viewStatusDot, pulseAnim)
        pulseAnim = null
        super.onDestroyView()
        _binding = null
    }
}
