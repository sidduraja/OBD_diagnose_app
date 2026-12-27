package com.obd.diagnostics.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.obd.diagnostics.MainActivity
import com.obd.diagnostics.R
import com.obd.diagnostics.data.AppDatabase
import com.obd.diagnostics.data.CloudSyncClient
import com.obd.diagnostics.databinding.FragmentMoreBinding
import com.obd.diagnostics.obd.AiMechanic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MoreFragment : Fragment() {
    private var _binding: FragmentMoreBinding? = null
    private val binding get() = _binding!!
    private val dateFmt = SimpleDateFormat("dd MMM", Locale.US)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentMoreBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val host = requireActivity() as MainActivity
        val vm = host.vm
        val s0 = vm.state.value

        binding.etSyncUploadUrl.setText(s0.remoteUploadUrl)
        binding.etSyncDownloadUrl.setText(s0.remoteDownloadUrl)
        binding.etSetMake.setText(s0.vehicleProfile.make)
        binding.etSetModel.setText(s0.vehicleProfile.model)
        binding.etSetYear.setText(s0.vehicleProfile.year)
        binding.etSetTrans.setText(s0.vehicleProfile.transmission)
        binding.etSetCap.setText(s0.vehicleProfile.engineCapacity)
        binding.etSetToken.setText(s0.remoteAuthToken)
        binding.etSetAiUrl.setText(s0.aiEndpointUrl)
        binding.etSetAiKey.setText(s0.aiApiKey)
        binding.etAiPanelUrl.setText(s0.aiEndpointUrl)
        binding.etAiPanelModel.setText(s0.aiModelName)
        binding.etAiPanelKey.setText(s0.aiApiKey)
        binding.switchRedactVin.isChecked = s0.redactVinOnExport

        val idleBg = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#1E242E"))
        val lightText = ContextCompat.getColor(requireContext(), R.color.text_primary)
        listOf(binding.btnPresetGemini, binding.btnPresetGroq, binding.btnPresetOpenAi, binding.btnPresetOpenRouter, binding.btnSaveAiApi, binding.btnTestAiApi).forEach { b ->
            b.backgroundTintList = idleBg
            b.setTextColor(lightText)
        }
        binding.btnPresetGemini.setOnClickListener {
            binding.etAiPanelUrl.setText("https://generativelanguage.googleapis.com/v1beta/openai/chat/completions")
            binding.etAiPanelModel.setText("gemini-2.0-flash")
        }
        binding.btnPresetGroq.setOnClickListener {
            binding.etAiPanelUrl.setText("https://api.groq.com/openai/v1/chat/completions")
            binding.etAiPanelModel.setText("llama-3.3-70b-versatile")
        }
        binding.btnPresetOpenAi.setOnClickListener {
            binding.etAiPanelUrl.setText("https://api.openai.com/v1/chat/completions")
            binding.etAiPanelModel.setText("gpt-4o-mini")
        }
        binding.btnPresetOpenRouter.setOnClickListener {
            binding.etAiPanelUrl.setText("https://openrouter.ai/api/v1/chat/completions")
            binding.etAiPanelModel.setText("meta-llama/llama-3.3-70b-instruct:free")
        }
        binding.btnSaveAiApi.setOnClickListener {
            val url = binding.etAiPanelUrl.text.toString()
            val key = binding.etAiPanelKey.text.toString()
            val model = binding.etAiPanelModel.text.toString()
            binding.etSetAiUrl.setText(url)
            binding.etSetAiKey.setText(key)
            vm.saveAiProviderConfig(url, key, model)
        }
        binding.btnTestAiApi.setOnClickListener {
            val url = binding.etAiPanelUrl.text.toString()
            val key = binding.etAiPanelKey.text.toString()
            val model = binding.etAiPanelModel.text.toString()
            vm.saveAiProviderConfig(url, key, model)
            vm.testAiApi()
        }
        binding.btnAskAiFullReport.setOnClickListener { vm.askAiFullCarReport() }
        binding.switchKeepScreenOn.isChecked = s0.keepScreenOn
        binding.switchUseMph.isChecked = s0.useMph
        binding.switchHapticAlerts.isChecked = s0.hapticAlerts
        binding.etSetShiftRpm.setText(s0.shiftAlertRpm.toString())

        val trackTint = ContextCompat.getColorStateList(requireContext(), R.color.switch_track_tint)
        val thumbTint = ContextCompat.getColorStateList(requireContext(), R.color.text_primary)
        listOf(binding.switchRedactVin, binding.switchKeepScreenOn, binding.switchUseMph, binding.switchHapticAlerts).forEach { sw ->
            sw.trackTintList = trackTint
            sw.thumbTintList = thumbTint
        }

        val quickContainer = binding.aiQuickPrompts
        quickContainer.removeAllViews()
        for (prompt in AiMechanic.quickPrompts.take(4)) {
            val btn = Button(requireContext()).apply {
                text = prompt
                textSize = 11f
                isAllCaps = false
                setOnClickListener {
                    binding.etAiQuestion.setText(prompt)
                    vm.askAi(prompt)
                }
            }
            quickContainer.addView(btn)
        }

        binding.btnModeAi.setOnClickListener { showPanel(0) }
        binding.btnModeUpgrades.setOnClickListener { showPanel(1) }
        binding.btnModeRepairs.setOnClickListener { showPanel(2) }
        binding.btnModeSync.setOnClickListener { showPanel(3) }
        binding.btnModeSettings.setOnClickListener { showPanel(4) }

        binding.btnAskAi.setOnClickListener { vm.askAi(binding.etAiQuestion.text.toString()) }

        binding.btnAddRepair.setOnClickListener {
            val title = binding.etRepairTitle.text.toString()
            val cost = binding.etRepairCost.text.toString().toDoubleOrNull() ?: 0.0
            val notes = binding.etRepairNotes.text.toString()
            vm.addRepairRecord("Service", title, cost, notes)
            binding.etRepairTitle.setText("")
            binding.etRepairCost.setText("")
            binding.etRepairNotes.setText("")
        }

        binding.btnSyncSaveCsv.setOnClickListener { vm.exportCsv() }
        binding.btnSyncSaveJson.setOnClickListener { vm.exportJsonReport() }
        binding.btnSyncSaveRaw.setOnClickListener { vm.exportRawLogFile() }
        binding.btnSyncShare.setOnClickListener {
            val cur = vm.state.value
            host.shareExportUri(cur.lastExportUri, cur.lastExportMime, "OBD Export")
        }
        binding.btnSyncUploadPost.setOnClickListener {
            val url = binding.etSyncUploadUrl.text.toString()
            vm.saveRemoteSettings(
                url,
                binding.etSyncDownloadUrl.text.toString(),
                binding.etSetToken.text.toString(),
                binding.etSetAiUrl.text.toString(),
                binding.etSetAiKey.text.toString(),
                binding.switchRedactVin.isChecked
            )
            vm.uploadLatestCsv(url, usePutRaw = false)
        }
        binding.btnSyncUploadPut.setOnClickListener {
            val url = binding.etSyncUploadUrl.text.toString()
            vm.saveRemoteSettings(
                url,
                binding.etSyncDownloadUrl.text.toString(),
                binding.etSetToken.text.toString(),
                binding.etSetAiUrl.text.toString(),
                binding.etSetAiKey.text.toString(),
                binding.switchRedactVin.isChecked
            )
            vm.uploadLatestCsv(url, usePutRaw = true)
        }
        binding.btnSyncDownload.setOnClickListener {
            val url = binding.etSyncDownloadUrl.text.toString()
            vm.saveRemoteSettings(
                binding.etSyncUploadUrl.text.toString(),
                url,
                binding.etSetToken.text.toString(),
                binding.etSetAiUrl.text.toString(),
                binding.etSetAiKey.text.toString(),
                binding.switchRedactVin.isChecked
            )
            vm.downloadRemoteCsv(url, autoReplay = false)
        }
        binding.btnSyncDownloadReplay.setOnClickListener {
            val url = binding.etSyncDownloadUrl.text.toString()
            vm.downloadRemoteCsv(url, autoReplay = true)
        }

        binding.btnSaveVehicle.setOnClickListener {
            vm.saveVehicleProfile(
                binding.etSetMake.text.toString(),
                binding.etSetModel.text.toString(),
                binding.etSetYear.text.toString(),
                binding.etSetTrans.text.toString(),
                binding.etSetCap.text.toString()
            )
            binding.tvSettingsStatus.text = "Vehicle profile saved."
        }
        binding.btnSaveRemote.setOnClickListener {
            vm.saveRemoteSettings(
                binding.etSyncUploadUrl.text.toString(),
                binding.etSyncDownloadUrl.text.toString(),
                binding.etSetToken.text.toString(),
                binding.etSetAiUrl.text.toString(),
                binding.etSetAiKey.text.toString(),
                binding.switchRedactVin.isChecked
            )
            binding.tvSettingsStatus.text = "Sync, AI & privacy settings saved."
        }
        binding.btnSavePrefs.setOnClickListener {
            val shiftRpm = binding.etSetShiftRpm.text.toString().toIntOrNull() ?: 4500
            vm.saveAppPreferences(
                keepScreenOn = binding.switchKeepScreenOn.isChecked,
                useMph = binding.switchUseMph.isChecked,
                shiftAlertRpm = shiftRpm,
                hapticAlerts = binding.switchHapticAlerts.isChecked
            )
            binding.tvSettingsStatus.text = "Cockpit preferences saved (Shift: ${shiftRpm.coerceIn(2200, 8000)} RPM)."
        }

        val cloudClient = CloudSyncClient(requireContext())
        binding.etCloudApiUrl.setText(cloudClient.getBaseUrl())
        binding.btnCloudSyncMl.setOnClickListener {
            cloudClient.setBaseUrl(binding.etCloudApiUrl.text.toString())
            binding.tvCloudSyncStatus.text = "Syncing trip to ML API..."
            viewLifecycleOwner.lifecycleScope.launch {
                val tripId = vm.state.value.tripHistory.firstOrNull()?.tripId
                val rows = if (tripId != null) {
                    withContext(Dispatchers.IO) {
                        AppDatabase.get(requireContext()).telemetryDao().getTripRows(tripId)
                    }
                } else {
                    emptyList()
                }
                val result = cloudClient.syncTripSummary(rows, vm.state.value.vehicleProfile.displayName())
                binding.tvCloudSyncStatus.text = result.message
            }
        }
        binding.btnCloudRefreshThresholds.setOnClickListener {
            cloudClient.setBaseUrl(binding.etCloudApiUrl.text.toString())
            binding.tvCloudSyncStatus.text = "Refreshing thresholds..."
            viewLifecycleOwner.lifecycleScope.launch {
                val result = cloudClient.fetchThresholds()
                if (result.ok) vm.applySyncedThresholdsFromPrefs()
                binding.tvCloudSyncStatus.text = result.message
            }
        }

        showPanel(0)

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.state.collect { s ->
                    binding.tvAiAnswer.text = s.aiAnswer
                    binding.tvAiSourceBadge.text = s.aiSourceBadge
                    val badgeColor = when {
                        s.aiSourceBadge.contains("LIVE") -> R.color.status_ok
                        s.aiSourceBadge.contains("THINK") || s.aiSourceBadge.contains("TEST") -> R.color.status_warn
                        s.aiSourceBadge.contains("ERROR") || s.aiSourceBadge.contains("FALLBACK") -> R.color.status_critical
                        else -> R.color.accent_blue
                    }
                    binding.tvAiSourceBadge.setTextColor(ContextCompat.getColor(requireContext(), badgeColor))
                    binding.tvAiApiStatus.text = s.aiApiStatus
                    binding.tvUpgradeBody.text = s.upgradeRecommendations.joinToString("\n\n") { rec ->
                        "[${rec.category}] ${rec.title}\n" +
                            "Cost: ${rec.costEstimateInr} | Diff: ${rec.difficulty}\n" +
                            "Compat: ${rec.compatibility}\n" +
                            "Benefits: ${rec.benefits}\n" +
                            "Trade-offs: ${rec.drawbacks}\n" +
                            "Compare PIDs: ${rec.comparePids}"
                    }
                    binding.tvRepairList.text = if (s.repairHistory.isEmpty()) {
                        "No repair or modification records yet."
                    } else {
                        s.repairHistory.joinToString("\n\n") { r ->
                            "${dateFmt.format(Date(r.timestampMs))} • ${r.title} (₹%.0f)\n%s".format(
                                Locale.US, r.costInr, r.notes.ifBlank { "No notes" }
                            )
                        }
                    }
                    binding.tvSyncStatus.text = listOf(s.exportMessage, s.remoteStatus)
                        .filter { it.isNotBlank() }
                        .joinToString("\n")
                        .ifBlank { "Files save to Downloads/ObdDiagnostics/." }
                }
            }
        }
    }

    private fun showPanel(index: Int) {
        val panels = listOf(binding.panelAi, binding.panelUpgrades, binding.panelRepairs, binding.panelSync, binding.panelSettings)
        val buttons = listOf(binding.btnModeAi, binding.btnModeUpgrades, binding.btnModeRepairs, binding.btnModeSync, binding.btnModeSettings)
        val activeBg = android.content.res.ColorStateList.valueOf(
            ContextCompat.getColor(requireContext(), R.color.accent_blue)
        )
        val idleBg = android.content.res.ColorStateList.valueOf(
            android.graphics.Color.parseColor("#1E242E")
        )
        val darkText = ContextCompat.getColor(requireContext(), R.color.bg_dark)
        val lightText = ContextCompat.getColor(requireContext(), R.color.text_primary)
        for (i in panels.indices) {
            panels[i].visibility = if (i == index) View.VISIBLE else View.GONE
            buttons[i].backgroundTintList = if (i == index) activeBg else idleBg
            buttons[i].setTextColor(if (i == index) darkText else lightText)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
