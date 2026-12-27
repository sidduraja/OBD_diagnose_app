package com.obd.diagnostics.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.obd.diagnostics.MainActivity
import com.obd.diagnostics.R
import com.obd.diagnostics.bt.RawCommLog
import com.obd.diagnostics.databinding.FragmentExplorerBinding
import com.obd.diagnostics.obd.DiscoveredPid
import com.obd.diagnostics.vm.TelemetryUiState
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

class ExplorerFragment : Fragment() {
    private var _binding: FragmentExplorerBinding? = null
    private val binding get() = _binding!!
    private var showingRaw = false
    private var query = ""
    private var selectedCategory = "All"
    private val categories = listOf("All", "Engine", "Fuel", "Intake", "Exhaust", "Electrical", "Driving")
    private val categoryButtons = mutableListOf<Pair<String, Button>>()

    private data class MeterSpec(
        val key: String,
        val code: String,
        val title: String,
        val category: String,
        val sourceTag: String,
        val valueText: String,
        val progressPct: Int,
        val colorRes: Int,
        val detail: String
    )

    private data class MeterRowViews(
        val card: LinearLayout,
        val title: TextView,
        val tag: TextView,
        val value: TextView,
        val bar: ProgressBar,
        val detail: TextView
    )

    private val meterViewCache = linkedMapOf<String, MeterRowViews>()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentExplorerBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val vm = (requireActivity() as MainActivity).vm

        setupMiniGauges()
        setupCategoryChips(vm)

        val idleBg = ColorStateList.valueOf(Color.parseColor("#1E242E"))
        val lightText = ContextCompat.getColor(requireContext(), R.color.text_primary)
        binding.btnExplorerAction.backgroundTintList = idleBg
        binding.btnExplorerAction.setTextColor(lightText)
        binding.btnExportExplorer.backgroundTintList = idleBg
        binding.btnExportExplorer.setTextColor(lightText)
        AnimExt.attachPressScale(binding.btnExplorerAction)
        AnimExt.attachPressScale(binding.btnExportExplorer)

        binding.btnTabPids.setOnClickListener {
            showingRaw = false
            updateTabStyle()
            render(vm.state.value)
        }
        binding.btnTabRaw.setOnClickListener {
            showingRaw = true
            updateTabStyle()
            render(vm.state.value)
        }
        binding.btnExplorerAction.setOnClickListener {
            if (showingRaw) {
                vm.clearRawLogs()
            } else {
                vm.rescanPids()
            }
        }
        binding.btnExportExplorer.setOnClickListener {
            if (showingRaw) {
                vm.exportRawLogFile()
            } else {
                vm.exportJsonReport()
            }
        }
        binding.etExplorerFilter.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                query = s?.toString().orEmpty()
                render(vm.state.value)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        updateTabStyle()

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.state.collect { s -> render(s) }
            }
        }
    }

    private fun setupMiniGauges() {
        binding.exGaugeLoad.configure("LOAD", "%", 0f, 100f, "%.0f", Color.parseColor("#22C55E"), warnAt = 0.55f, critAt = 0.80f, showPeak = false)
        binding.exGaugeThrottle.configure("THR", "%", 0f, 100f, "%.0f", Color.parseColor("#38BDF8"), warnAt = 0.45f, critAt = 0.78f, showPeak = false)
        binding.exGaugeBrake.configure("BRK", "%", 0f, 100f, "%.0f", Color.parseColor("#9CA3AF"), warnAt = 0.18f, critAt = 0.55f, showPeak = false, badge = "EST")
        binding.exGaugeRpm.configure("RPM", "", 0f, 7000f, "%.0f", Color.parseColor("#22C55E"), warnAt = 0.50f, critAt = 0.78f, showPeak = false)
    }

    private fun setupCategoryChips(vm: com.obd.diagnostics.vm.TelemetryViewModel) {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        binding.categoryChipsContainer.removeAllViews()
        categoryButtons.clear()

        for (cat in categories) {
            val btn = Button(ctx).apply {
                text = cat
                textSize = 11f
                isAllCaps = false
                setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (32 * density).toInt()
                ).apply { rightMargin = (6 * density).toInt() }
                setOnClickListener {
                    selectedCategory = cat
                    styleCategoryChips()
                    render(vm.state.value)
                }
            }
            categoryButtons.add(cat to btn)
            binding.categoryChipsContainer.addView(btn)
        }
        styleCategoryChips()
    }

    private fun styleCategoryChips() {
        val activeBg = ColorStateList.valueOf(ContextCompat.getColor(requireContext(), R.color.accent_blue))
        val idleBg = ColorStateList.valueOf(Color.parseColor("#1E242E"))
        val darkText = ContextCompat.getColor(requireContext(), R.color.bg_dark)
        val lightText = ContextCompat.getColor(requireContext(), R.color.text_primary)
        for ((cat, btn) in categoryButtons) {
            val selected = cat == selectedCategory
            btn.backgroundTintList = if (selected) activeBg else idleBg
            btn.setTextColor(if (selected) darkText else lightText)
        }
    }

    private fun updateTabStyle() {
        val activeBg = ColorStateList.valueOf(ContextCompat.getColor(requireContext(), R.color.accent_blue))
        val idleBg = ColorStateList.valueOf(Color.parseColor("#1E242E"))
        val darkText = ContextCompat.getColor(requireContext(), R.color.bg_dark)
        val lightText = ContextCompat.getColor(requireContext(), R.color.text_primary)

        binding.btnTabPids.backgroundTintList = if (!showingRaw) activeBg else idleBg
        binding.btnTabPids.setTextColor(if (!showingRaw) darkText else lightText)
        binding.btnTabRaw.backgroundTintList = if (showingRaw) activeBg else idleBg
        binding.btnTabRaw.setTextColor(if (showingRaw) darkText else lightText)

        binding.btnExplorerAction.text = if (showingRaw) "Clear" else "Rescan"
        binding.btnExportExplorer.text = if (showingRaw) "Save Log" else "Save JSON"
        binding.scrollCategories.visibility = if (!showingRaw) View.VISIBLE else View.GONE
        binding.scrollMeters.visibility = if (!showingRaw) View.VISIBLE else View.GONE
        binding.scrollRaw.visibility = if (showingRaw) View.VISIBLE else View.GONE
    }

    private fun render(s: TelemetryUiState) {
        if (!showingRaw) {
            binding.exGaugeLoad.setValue(s.engineLoadPct.toFloat())
            binding.exGaugeThrottle.setValue(s.throttlePct.toFloat())
            binding.exGaugeBrake.setValue(s.brakeEstPct.toFloat())
            binding.exGaugeRpm.setValue(s.rpm.toFloat())

            val q = query.trim().lowercase()
            val meters = buildPriorityMeters(s) + s.discoveredPids.map { toMeter(it) }
            val filtered = meters.filter { m ->
                val matchCat = selectedCategory == "All" || m.category.contains(selectedCategory, ignoreCase = true)
                val matchQ = q.isEmpty() ||
                    m.code.lowercase().contains(q) ||
                    m.title.lowercase().contains(q) ||
                    m.detail.lowercase().contains(q)
                matchCat && matchQ
            }
            binding.tvExplorerSummary.text = "${s.discoveryStatus} • ${filtered.size} meters"
            updateMeterCardsInPlace(filtered)
        } else {
            val filtered = RawCommLog.filter(query)
            val redactTag = if (s.redactVinOnExport) "VIN redacted on export" else "VIN included on export"
            binding.tvExplorerSummary.text = "${filtered.size} entries • $redactTag"
            if (filtered.isEmpty()) {
                binding.tvExplorerBody.text = "No raw TX/RX frames matching filter."
            } else {
                val sb = SpannableStringBuilder()
                val okColor = ContextCompat.getColor(requireContext(), R.color.status_ok)
                val errColor = ContextCompat.getColor(requireContext(), R.color.status_critical)
                val blueColor = ContextCompat.getColor(requireContext(), R.color.accent_blue)
                val mutedColor = ContextCompat.getColor(requireContext(), R.color.text_muted)

                for (e in filtered.take(100)) {
                    val headerStart = sb.length
                    val header = "[${e.source}] [${e.status}] ${e.latencyMs}ms\n"
                    sb.append(header)
                    val color = when {
                        e.status == "ERROR" -> errColor
                        e.source == "ADAPTER" -> blueColor
                        else -> okColor
                    }
                    sb.setSpan(ForegroundColorSpan(color), headerStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

                    val bodyStart = sb.length
                    sb.append("TX: ${e.command}\nRX: ${e.response.take(110)}\n\n")
                    sb.setSpan(ForegroundColorSpan(mutedColor), bodyStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                binding.tvExplorerBody.text = sb
            }
        }
    }

    private fun buildPriorityMeters(s: TelemetryUiState): List<MeterSpec> {
        val tag = s.activeSourceTag.label
        val loadPct = s.engineLoadPct.coerceIn(0.0, 100.0)
        val loadColor = when {
            loadPct >= 80.0 -> R.color.status_critical
            loadPct >= 55.0 -> R.color.status_warn
            else -> R.color.status_ok
        }

        val thrPct = s.throttlePct.coerceIn(0.0, 100.0)
        val thrColor = when {
            thrPct >= 75.0 -> R.color.status_critical
            thrPct >= 40.0 -> R.color.status_warn
            else -> R.color.accent_blue
        }

        val brkPct = s.brakeEstPct.coerceIn(0.0, 100.0)
        val brkColor = when {
            brkPct >= 55.0 -> R.color.status_critical
            brkPct >= 15.0 -> R.color.status_warn
            else -> R.color.text_muted
        }

        val rpmPct = ((s.rpm / 7000.0) * 100.0).coerceIn(0.0, 100.0)
        val rpmColor = when {
            s.rpm >= 5000.0 -> R.color.status_critical
            s.rpm >= 3000.0 -> R.color.status_warn
            else -> R.color.status_ok
        }

        val spdVal = if (s.useMph) s.speedKmh * 0.621371 else s.speedKmh
        val spdMax = if (s.useMph) 120.0 else 180.0
        val spdUnit = if (s.useMph) "mph" else "km/h"
        val spdPct = ((spdVal / spdMax) * 100.0).coerceIn(0.0, 100.0)
        val spdColor = when {
            spdPct >= 70.0 -> R.color.status_critical
            spdPct >= 45.0 -> R.color.status_warn
            else -> R.color.accent_blue
        }

        val coolPct = ((s.coolantC / 130.0) * 100.0).coerceIn(0.0, 100.0)
        val coolColor = when {
            s.coolantC >= 106.0 -> R.color.status_critical
            s.coolantC >= 98.0 -> R.color.status_warn
            s.coolantC in 1.0..65.0 -> R.color.accent_blue
            else -> R.color.status_ok
        }

        val voltPct = (((s.voltageV - 9.0) / 7.0) * 100.0).coerceIn(0.0, 100.0)
        val voltColor = when {
            s.voltageV <= 0.5 -> R.color.text_muted
            s.voltageV < 11.5 -> R.color.status_critical
            s.voltageV < 12.3 || s.voltageV > 14.9 -> R.color.status_warn
            else -> R.color.status_ok
        }

        val trimAbs = abs(s.totalTrimPct)
        val trimPct = (((s.totalTrimPct + 35.0) / 70.0) * 100.0).coerceIn(0.0, 100.0)
        val trimColor = when {
            trimAbs >= 20.0 -> R.color.status_critical
            trimAbs >= 10.0 -> R.color.status_warn
            else -> R.color.status_ok
        }

        return listOf(
            MeterSpec("p_load", "0104", "Engine Load", "Engine", tag, String.format(Locale.US, "%.1f%%", s.engineLoadPct), loadPct.toInt(), loadColor, "Primary • Calculated ECU load"),
            MeterSpec("p_thr", "0111", "Throttle Position", "Intake", tag, String.format(Locale.US, "%.1f%%", s.throttlePct), thrPct.toInt(), thrColor, "Primary • Accelerator/TPS opening"),
            MeterSpec("p_brk", "CALC", "Brakes (Est. Decel)", "Driving", "CALC", String.format(Locale.US, "%.0f%%", s.brakeEstPct), brkPct.toInt(), brkColor, "Derived from Δspeed; real ABS pressure needs UDS module"),
            MeterSpec("p_rpm", "010C", "Engine RPM", "Engine", tag, String.format(Locale.US, "%.0f RPM", s.rpm), rpmPct.toInt(), rpmColor, "Primary • Scale 0–7000 RPM"),
            MeterSpec("p_spd", "010D", "Vehicle Speed", "Driving", tag, String.format(Locale.US, "%.0f %s", spdVal, spdUnit), spdPct.toInt(), spdColor, "Primary • Scale 0–${spdMax.toInt()} $spdUnit"),
            MeterSpec("p_cool", "0105", "Coolant Temp", "Engine", tag, String.format(Locale.US, "%.1f°C", s.coolantC), coolPct.toInt(), coolColor, "Primary • Normal 65–98°C"),
            MeterSpec("p_volt", "0142", "System Voltage", "Electrical", tag, String.format(Locale.US, "%.2f V", s.voltageV), voltPct.toInt(), voltColor, "Primary • Healthy 12.3–14.9 V"),
            MeterSpec("p_trim", "TRIM", "Total Fuel Trim", "Fuel", "CALC", String.format(Locale.US, "%+.1f%%", s.totalTrimPct), trimPct.toInt(), trimColor, "STFT + LTFT • Target ±10%")
        )
    }

    private fun toMeter(p: DiscoveredPid): MeterSpec {
        val v = p.value
        val (pct, colorRes) = if (v == null) {
            0 to R.color.text_muted
        } else {
            when (p.pid) {
                "0104", "0111", "0143", "0145", "0149", "014A", "014C", "012C", "012E" -> {
                    val c = when {
                        v >= 80.0 -> R.color.status_critical
                        v >= 55.0 -> R.color.status_warn
                        else -> R.color.status_ok
                    }
                    v.coerceIn(0.0, 100.0).toInt() to c
                }
                "012F" -> {
                    val c = when {
                        v <= 15.0 -> R.color.status_critical
                        v <= 30.0 -> R.color.status_warn
                        else -> R.color.status_ok
                    }
                    v.coerceIn(0.0, 100.0).toInt() to c
                }
                "0105", "015C" -> {
                    val c = when {
                        v >= 106.0 -> R.color.status_critical
                        v >= 98.0 -> R.color.status_warn
                        v < 60.0 -> R.color.accent_blue
                        else -> R.color.status_ok
                    }
                    ((v / 130.0) * 100.0).coerceIn(0.0, 100.0).toInt() to c
                }
                "010F", "0146" -> {
                    val c = if (v >= 55.0) R.color.status_warn else R.color.accent_blue
                    (((v + 10.0) / 90.0) * 100.0).coerceIn(0.0, 100.0).toInt() to c
                }
                "0106", "0107", "0108", "0109" -> {
                    val c = when {
                        abs(v) >= 20.0 -> R.color.status_critical
                        abs(v) >= 10.0 -> R.color.status_warn
                        else -> R.color.status_ok
                    }
                    (((v + 35.0) / 70.0) * 100.0).coerceIn(0.0, 100.0).toInt() to c
                }
                "010C" -> {
                    val c = when {
                        v >= 5000.0 -> R.color.status_critical
                        v >= 3000.0 -> R.color.status_warn
                        else -> R.color.status_ok
                    }
                    ((v / 7000.0) * 100.0).coerceIn(0.0, 100.0).toInt() to c
                }
                "010D" -> ((v / 180.0) * 100.0).coerceIn(0.0, 100.0).toInt() to R.color.accent_blue
                "0110" -> ((v / 60.0) * 100.0).coerceIn(0.0, 100.0).toInt() to R.color.accent_blue
                "010B", "0133" -> ((v / 120.0) * 100.0).coerceIn(0.0, 100.0).toInt() to R.color.accent_blue
                "010E" -> (((v + 10.0) / 60.0) * 100.0).coerceIn(0.0, 100.0).toInt() to R.color.status_ok
                "0114", "0115", "0116", "0117" -> ((v / 1.0) * 100.0).coerceIn(0.0, 100.0).toInt() to R.color.status_ok
                "0142" -> {
                    val c = when {
                        v < 11.5 -> R.color.status_critical
                        v < 12.3 || v > 14.9 -> R.color.status_warn
                        else -> R.color.status_ok
                    }
                    (((v - 9.0) / 7.0) * 100.0).coerceIn(0.0, 100.0).toInt() to c
                }
                else -> 50 to R.color.accent_blue
            }
        }

        val valueText = v?.let { String.format(Locale.US, "%.2f %s", it, p.unit).trim() } ?: "N/A"
        val range = if (p.minVal != null && p.maxVal != null && p.avgVal != null) {
            String.format(Locale.US, "min %.1f | max %.1f | avg %.1f", p.minVal, p.maxVal, p.avgVal)
        } else {
            p.status
        }
        val ecuPart = if (p.ecu.isNotEmpty()) " • ECU:${p.ecu}" else ""
        val rawPart = if (p.rawHex.isNotEmpty()) " • Raw:${p.rawHex.take(16)}" else ""
        return MeterSpec("d_${p.pid}", p.pid, p.name, p.category, p.source.label, valueText, pct, colorRes, "$range$ecuPart$rawPart")
    }

    private fun updateMeterCardsInPlace(meters: List<MeterSpec>) {
        val ctx = requireContext()
        val container = binding.meterContainer
        val mutedColor = ContextCompat.getColor(ctx, R.color.text_muted)
        val blueColor = ContextCompat.getColor(ctx, R.color.accent_blue)
        val density = resources.displayMetrics.density
        val activeKeys = meters.map { it.key }.toSet()
        for ((k, holder) in meterViewCache) {
            holder.card.visibility = if (k in activeKeys) View.VISIBLE else View.GONE
        }

        for (m in meters) {
            val accentColor = ContextCompat.getColor(ctx, m.colorRes)
            val holder = meterViewCache.getOrPut(m.key) {
                val card = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundResource(R.drawable.bg_card)
                    setPadding((10 * density).toInt(), (8 * density).toInt(), (10 * density).toInt(), (8 * density).toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (6 * density).toInt() }
                }

                val topRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val titleView = TextView(ctx).apply {
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val tagView = TextView(ctx).apply {
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding((6 * density).toInt(), 0, (8 * density).toInt(), 0)
                }
                val valView = TextView(ctx).apply {
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                }
                topRow.addView(titleView)
                topRow.addView(tagView)
                topRow.addView(valView)

                val bar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    progressDrawable = ContextCompat.getDrawable(ctx, R.drawable.meter_bar)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        (7 * density).toInt()
                    ).apply {
                        topMargin = (5 * density).toInt()
                        bottomMargin = (4 * density).toInt()
                    }
                }
                val detailView = TextView(ctx).apply {
                    setTextColor(mutedColor)
                    textSize = 10f
                }

                card.addView(topRow)
                card.addView(bar)
                card.addView(detailView)
                container.addView(card)
                MeterRowViews(card, titleView, tagView, valView, bar, detailView)
            }

            holder.card.visibility = View.VISIBLE
            holder.title.text = "${m.code}  ${m.title}"
            holder.title.setTextColor(accentColor)
            holder.tag.text = m.sourceTag
            holder.tag.setTextColor(if (m.sourceTag == "N/A") mutedColor else blueColor)
            holder.value.text = m.valueText
            holder.value.setTextColor(accentColor)
            holder.bar.progressTintList = ColorStateList.valueOf(accentColor)
            AnimExt.animateProgress(holder.bar, m.progressPct)
            holder.detail.text = m.detail
        }
    }

    override fun onDestroyView() {
        meterViewCache.clear()
        categoryButtons.clear()
        super.onDestroyView()
        _binding = null
    }
}
