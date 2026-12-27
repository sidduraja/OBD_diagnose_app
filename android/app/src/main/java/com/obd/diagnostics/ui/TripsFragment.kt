package com.obd.diagnostics.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.obd.diagnostics.MainActivity
import com.obd.diagnostics.R
import com.obd.diagnostics.data.TripRecordEntity
import com.obd.diagnostics.databinding.FragmentTripsBinding
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TripsFragment : Fragment() {
    private var _binding: FragmentTripsBinding? = null
    private val binding get() = _binding!!
    private val dateFmt = SimpleDateFormat("dd MMM HH:mm", Locale.US)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentTripsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val vm = (requireActivity() as MainActivity).vm
        binding.btnRefreshTrips.setOnClickListener { vm.refreshHistoryFromDb() }
        binding.btnResetGearBench.setOnClickListener { vm.resetGearBenchmarks() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.state.collect { s ->
                    val ratioTxt = if (s.rpmSpeedRatio > 0.1) {
                        String.format(Locale.US, " (%.1f)", s.rpmSpeedRatio)
                    } else ""
                    binding.tvCurrentGear.text = "${s.estimatedGear}$ratioTxt"

                    binding.tvGearPulls.text = if (s.gearBenchmarks.isEmpty()) {
                        "Start driving or Demo Sim to arm in-gear pull benchmarks."
                    } else {
                        s.gearBenchmarks.joinToString("\n") { p ->
                            val best = p.bestTimeS?.let { String.format(Locale.US, "%.2fs", it) } ?: "--"
                            val last = p.lastTimeS?.let { String.format(Locale.US, "%.2fs", it) } ?: "--"
                            val fuel = if (p.fuelUsedMl > 0.0) String.format(Locale.US, "%.1fmL", p.fuelUsedMl) else "--"
                            "${p.label} [${p.status}]\n  Best: $best | Last: $last | Peak: %.0f | Fuel: $fuel".format(Locale.US, p.peakRpm)
                        }
                    }

                    val activeStats = s.gearStats.filter { it.samples > 0 }
                    binding.tvGearStats.text = if (activeStats.isEmpty()) {
                        "Per-gear RPM / Load / L/h / km/L stats will populate while moving."
                    } else {
                        activeStats.joinToString("\n") { g ->
                            String.format(
                                Locale.US,
                                "G%d (%d): RPM %.0f-%.0f | %.0f%% Load | %.1f L/h | %.1f km/L",
                                g.gear, g.samples, g.minRpm, g.maxRpm, g.avgLoadPct, g.avgFuelLph, g.avgKmPerL
                            )
                        }
                    }

                    binding.tvMonthlySpend.text = String.format(
                        Locale.US,
                        "Last 30 days: ₹%.2f • %d trips",
                        s.monthlyFuelCostInr,
                        s.tripHistory.size
                    )
                    renderTrips(s.tripHistory)
                }
            }
        }
    }

    private fun renderTrips(trips: List<TripRecordEntity>) {
        val ctx = requireContext()
        val container = binding.tripListContainer
        container.removeAllViews()

        if (trips.isEmpty()) {
            val empty = TextView(ctx).apply {
                text = "No trips recorded yet. Start a session in Overview to log automatically."
                setTextColor(ContextCompat.getColor(ctx, R.color.text_muted))
                textSize = 13f
                setPadding(16, 16, 16, 16)
                setBackgroundResource(R.drawable.bg_card)
            }
            container.addView(empty)
            return
        }

        val vm = (requireActivity() as MainActivity).vm
        for (trip in trips) {
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                setPadding(24, 18, 24, 18)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 16 }
            }

            val title = TextView(ctx).apply {
                text = "${dateFmt.format(Date(trip.startMs))} • ${trip.mode.uppercase()} • ${trip.fuelType}"
                setTextColor(ContextCompat.getColor(ctx, R.color.accent_blue))
                textSize = 12f
            }
            val body = TextView(ctx).apply {
                text = String.format(
                    Locale.US,
                    "Dist: %.2f km | Avg: %.1f km/h (Max %.0f)\nFuel: %.2f L | Avg: %.1f km/L | Cost: ₹%.2f (₹%.2f/km)\nDrive: %.0fs | Idle: %.0fs | Max RPM: %.0f | Max Cool: %.0f°C%s",
                    trip.distanceKm, trip.avgSpeedKmh, trip.maxSpeedKmh,
                    trip.fuelUsedL, trip.avgKmPerL, trip.fuelCostInr, trip.costPerKmInr,
                    trip.drivingDurationS, trip.idleDurationS, trip.maxRpm, trip.maxCoolantC,
                    if (trip.notes.isNotBlank()) "\nNote: ${trip.notes}" else ""
                )
                setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                textSize = 12f
                setPadding(0, 8, 0, 8)
            }
            val actions = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            val btnEdit = Button(ctx).apply {
                text = "Edit"
                textSize = 11f
                setOnClickListener { showEditDialog(trip, vm) }
            }
            val btnDelete = Button(ctx).apply {
                text = "Delete"
                textSize = 11f
                setTextColor(ContextCompat.getColor(ctx, R.color.status_critical))
                setOnClickListener { vm.deleteTripRecord(trip.tripId) }
            }
            actions.addView(btnEdit)
            actions.addView(btnDelete)

            card.addView(title)
            card.addView(body)
            card.addView(actions)
            container.addView(card)
        }
    }

    private fun showEditDialog(trip: TripRecordEntity, vm: com.obd.diagnostics.vm.TelemetryViewModel) {
        val ctx = requireContext()
        val form = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 12)
        }
        val etDist = EditText(ctx).apply {
            hint = "Distance (km)"
            setText(String.format(Locale.US, "%.2f", trip.distanceKm))
        }
        val etCost = EditText(ctx).apply {
            hint = "Fuel Cost (₹)"
            setText(String.format(Locale.US, "%.2f", trip.fuelCostInr))
        }
        val etNote = EditText(ctx).apply {
            hint = "Notes"
            setText(trip.notes)
        }
        form.addView(etDist)
        form.addView(etCost)
        form.addView(etNote)

        AlertDialog.Builder(ctx)
            .setTitle("Edit Trip ${trip.tripId}")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val d = etDist.text.toString().toDoubleOrNull() ?: trip.distanceKm
                val c = etCost.text.toString().toDoubleOrNull() ?: trip.fuelCostInr
                vm.updateTripRecord(trip.tripId, d, c, etNote.text.toString())
            }
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
