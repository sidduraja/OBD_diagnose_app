package com.obd.diagnostics.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.switchmaterial.SwitchMaterial
import com.obd.diagnostics.MainActivity
import com.obd.diagnostics.R
import com.obd.diagnostics.bt.SimFaultBus
import com.obd.diagnostics.databinding.FragmentDtcBinding
import com.obd.diagnostics.obd.DtcCatalog
import com.obd.diagnostics.obd.DtcEntry
import kotlinx.coroutines.launch
import java.util.Locale

class DtcFragment : Fragment() {
    private var _binding: FragmentDtcBinding? = null
    private val binding get() = _binding!!
    private val faultSwitches = mutableListOf<SwitchMaterial>()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentDtcBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val vm = (requireActivity() as MainActivity).vm
        val ctx = requireContext()

        faultSwitches.clear()
        binding.faultSwitchContainer.removeAllViews()
        val trackTint = ContextCompat.getColorStateList(ctx, R.color.switch_track_tint)
        val thumbTint = ContextCompat.getColorStateList(ctx, R.color.text_primary)
        for (info in DtcCatalog.allInjectable()) {
            val toggle = SwitchMaterial(ctx).apply {
                text = "${info.code} — ${info.title}"
                setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                this.trackTintList = trackTint
                this.thumbTintList = thumbTint
                textSize = 12f
                isChecked = SimFaultBus.isEnabled(info.code)
                setPadding(0, 6, 0, 6)
                setOnCheckedChangeListener { _, checked ->
                    SimFaultBus.setEnabled(info.code, checked)
                }
            }
            faultSwitches.add(toggle)
            binding.faultSwitchContainer.addView(toggle)
        }

        binding.btnClearFaults.setOnClickListener {
            SimFaultBus.clearAll()
            for (toggle in faultSwitches) {
                toggle.isChecked = false
            }
        }
        binding.btnReadDtc.setOnClickListener { vm.readDtcs() }
        binding.btnReadInfo.setOnClickListener { vm.readExtendedInfo() }
        binding.btnClearDtc04.setOnClickListener {
            AlertDialog.Builder(ctx)
                .setTitle("Confirm Mode 04 Clear")
                .setMessage(
                    "Clearing DTCs (Mode 04) erases stored trouble codes, resets OBD-II readiness monitors to incomplete, and clears freeze-frame data. Prior scan results are already saved in DTC History. Proceed only when safe."
                )
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear DTCs") { _, _ -> vm.clearDtcs() }
                .show()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.state.collect { s ->
                    binding.tvDiagStatus.text = "${s.diagMessage} • History: ${s.dtcHistory.size} saved"

                    val readinessText = buildString {
                        val r = s.readiness
                        if (r != null) {
                            append("MIL: ${if (r.milOn) "ON" else "OFF"} • DTC Count: ${r.dtcCount}\n")
                            val inc = if (r.incompleteMonitors.isEmpty()) "All ready" else r.incompleteMonitors.joinToString(", ")
                            append("Incomplete Monitors: $inc")
                        } else {
                            append("Readiness: Tap Read DTCs")
                        }
                        val ff = s.freezeFrame
                        if (ff != null && (ff.dtcCode != null || ff.rpm != null || ff.coolantC != null)) {
                            append("\n\nFreeze Frame:")
                            append(" DTC ${ff.dtcCode ?: "--"}")
                            ff.rpm?.let { append(" • %.0f RPM".format(Locale.US, it)) }
                            ff.coolantC?.let { append(" • %.0f°C".format(Locale.US, it)) }
                            ff.speedKmh?.let { append(" • %.0f km/h".format(Locale.US, it)) }
                        }
                    }
                    binding.tvReadinessSummary.text = readinessText

                    val allDtcs = s.dtcs + s.pendingDtcs + s.permanentDtcs
                    binding.tvDtcList.text = if (allDtcs.isEmpty()) {
                        "No stored Mode 03 / 07 / 0A DTCs."
                    } else {
                        allDtcs.joinToString("\n\n") { formatDtc(it) }
                    }

                    val infoText = buildString {
                        append("VIN: ${s.vin.ifEmpty { "--" }}\n")
                        append("Cal ID: ${s.calId.ifEmpty { "--" }}\n")
                        if (s.vehicleProfile.detectedCvn.isNotBlank()) {
                            append("CVN: ${s.vehicleProfile.detectedCvn}\n")
                        }
                        if (s.vehicleProfile.detectedEcuName.isNotBlank()) {
                            append("ECU: ${s.vehicleProfile.detectedEcuName}\n")
                        }
                        s.mode05?.let { append("\nMode 05: ${it.summary}") }
                        if (s.mode06Tests.isNotEmpty()) {
                            append("\n\nMode 06 Tests:")
                            for (t in s.mode06Tests) {
                                val badge = if (t.passed) "PASS" else "FAIL"
                                append("\n${t.cid} / ${t.tid}: ${t.valueHex} [$badge]")
                            }
                        }
                        append("\n\nMode 08: Disabled by default (actuator tests require explicit workshop safety authorization).")
                    }
                    binding.tvVehicleInfo.text = infoText

                    binding.tvCorrelationPanel.text = if (s.correlations.isEmpty()) {
                        "Collecting trip samples for Pearson r correlation..."
                    } else {
                        s.correlations.joinToString("\n") { pair ->
                            val rStr = pair.r?.let { String.format(Locale.US, "r = %+.2f", it) } ?: "r = --"
                            "${pair.label}: $rStr"
                        }
                    }
                }
            }
        }
    }

    private fun formatDtc(d: DtcEntry): String {
        val info = DtcCatalog.lookup(d.code)
        val ecuTag = if (d.ecu.isNotEmpty()) " (${d.ecu})" else ""
        return "${info.code} [${d.status.uppercase()} • ${info.severity}]$ecuTag — ${info.title}\nLikely causes: ${info.likelyCauses}"
    }

    override fun onDestroyView() {
        super.onDestroyView()
        faultSwitches.clear()
        _binding = null
    }
}
