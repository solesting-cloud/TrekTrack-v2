package com.trektrack.gps

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import java.util.Calendar
import java.util.Locale

class HistoryFragment : Fragment() {

    private lateinit var btnStatWeek: MaterialButton
    private lateinit var btnStatMonth: MaterialButton
    private lateinit var btnStatYear: MaterialButton
    private lateinit var btnStatAll: MaterialButton

    private lateinit var tvKpiDist: TextView
    private lateinit var tvKpiTrendBadge: TextView
    private lateinit var tvKpiDistSub: TextView
    private lateinit var tvKpiGain: TextView
    private lateinit var tvKpiGainSub: TextView
    private lateinit var tvKpiTime: TextView
    private lateinit var tvKpiPaceSub: TextView
    private lateinit var tvKpiCal: TextView
    private lateinit var tvKpiStepsSub: TextView

    private lateinit var tvBarChartTitle: TextView
    private lateinit var tvBarChartSubtitle: TextView
    private lateinit var barChartHolder: FrameLayout
    private lateinit var tvRecordsSummary: TextView
    private lateinit var historyContainer: LinearLayout

    private var historyPeriodIndex = 0 // 0=Settimana, 1=Mese, 2=Anno, 3=Tutto

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_history, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        btnStatWeek = view.findViewById(R.id.btnStatWeek)
        btnStatMonth = view.findViewById(R.id.btnStatMonth)
        btnStatYear = view.findViewById(R.id.btnStatYear)
        btnStatAll = view.findViewById(R.id.btnStatAll)

        tvKpiDist = view.findViewById(R.id.tvKpiDist)
        tvKpiTrendBadge = view.findViewById(R.id.tvKpiTrendBadge)
        tvKpiDistSub = view.findViewById(R.id.tvKpiDistSub)
        tvKpiGain = view.findViewById(R.id.tvKpiGain)
        tvKpiGainSub = view.findViewById(R.id.tvKpiGainSub)
        tvKpiTime = view.findViewById(R.id.tvKpiTime)
        tvKpiPaceSub = view.findViewById(R.id.tvKpiPaceSub)
        tvKpiCal = view.findViewById(R.id.tvKpiCal)
        tvKpiStepsSub = view.findViewById(R.id.tvKpiStepsSub)

        tvBarChartTitle = view.findViewById(R.id.tvBarChartTitle)
        tvBarChartSubtitle = view.findViewById(R.id.tvBarChartSubtitle)
        barChartHolder = view.findViewById(R.id.barChartHolder)
        tvRecordsSummary = view.findViewById(R.id.tvRecordsSummary)
        historyContainer = view.findViewById(R.id.historyContainer)

        btnStatWeek.setOnClickListener { selectPeriod(0) }
        btnStatMonth.setOnClickListener { selectPeriod(1) }
        btnStatYear.setOnClickListener { selectPeriod(2) }
        btnStatAll.setOnClickListener { selectPeriod(3) }

        selectPeriod(historyPeriodIndex)
    }

    fun refreshHistoryView() {
        if (!isAdded || view == null) return
        selectPeriod(historyPeriodIndex)
    }

    private fun selectPeriod(periodIdx: Int) {
        historyPeriodIndex = periodIdx
        val ctx = requireContext()
        val btns = listOf(btnStatWeek, btnStatMonth, btnStatYear, btnStatAll)
        btns.forEachIndexed { idx, b ->
            if (idx == periodIdx) {
                b.backgroundTintList = ContextCompat.getColorStateList(ctx, R.color.primary)
                b.setTextColor(ContextCompat.getColor(ctx, R.color.on_primary))
            } else {
                b.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                b.setTextColor(ContextCompat.getColor(ctx, R.color.text_muted))
            }
        }
        renderHistory()
    }

    private fun getPeriodBounds(periodIdx: Int): Pair<Long, Long> {
        val cal = Calendar.getInstance()
        return when (periodIdx) {
            0 -> {
                cal.firstDayOfWeek = Calendar.MONDAY
                cal.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
                cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
                val startCur = cal.timeInMillis
                Pair(startCur, startCur - (7L * 24L * 3600L * 1000L))
            }
            1 -> {
                cal.set(Calendar.DAY_OF_MONTH, 1)
                cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
                val startCur = cal.timeInMillis
                cal.add(Calendar.MONTH, -1)
                Pair(startCur, cal.timeInMillis)
            }
            2 -> {
                cal.set(Calendar.DAY_OF_YEAR, 1)
                cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
                val startCur = cal.timeInMillis
                cal.add(Calendar.YEAR, -1)
                Pair(startCur, cal.timeInMillis)
            }
            else -> Pair(0L, 0L)
        }
    }

    private fun renderBarChart(list: List<WorkoutRecord>) {
        val ctx = requireContext()
        barChartHolder.removeAllViews()
        val cal = Calendar.getInstance()

        when (historyPeriodIndex) {
            0 -> {
                tvBarChartTitle.text = "📊 CHILOMETRI PER GIORNO"
                tvBarChartSubtitle.text = "Distribuzione giornaliera questa settimana"
                val labels = listOf("Lun", "Mar", "Mer", "Gio", "Ven", "Sab", "Dom")
                val vals = DoubleArray(7)
                for (w in list) {
                    cal.timeInMillis = w.id
                    val idx = when (cal.get(Calendar.DAY_OF_WEEK)) {
                        Calendar.MONDAY -> 0
                        Calendar.TUESDAY -> 1
                        Calendar.WEDNESDAY -> 2
                        Calendar.THURSDAY -> 3
                        Calendar.FRIDAY -> 4
                        Calendar.SATURDAY -> 5
                        else -> 6
                    }
                    vals[idx] += w.distanceKm
                }
                barChartHolder.addView(PeriodBarChartView(ctx, labels, vals.toList()))
            }
            1 -> {
                tvBarChartTitle.text = "📊 CHILOMETRI PER SETTIMANA"
                tvBarChartSubtitle.text = "Volume settimanale nel mese corrente"
                val labels = listOf("Sett.1", "Sett.2", "Sett.3", "Sett.4", "Sett.5")
                val vals = DoubleArray(5)
                for (w in list) {
                    cal.timeInMillis = w.id
                    val day = cal.get(Calendar.DAY_OF_MONTH)
                    val bucket = ((day - 1) / 7).coerceIn(0, 4)
                    vals[bucket] += w.distanceKm
                }
                barChartHolder.addView(PeriodBarChartView(ctx, labels, vals.toList()))
            }
            2 -> {
                tvBarChartTitle.text = "📊 CHILOMETRI PER MESE"
                tvBarChartSubtitle.text = "Andamento mensile nell'anno corrente"
                val labels = listOf("G", "F", "M", "A", "M", "G", "L", "A", "S", "O", "N", "D")
                val vals = DoubleArray(12)
                for (w in list) {
                    cal.timeInMillis = w.id
                    val mIdx = cal.get(Calendar.MONTH).coerceIn(0, 11)
                    vals[mIdx] += w.distanceKm
                }
                barChartHolder.addView(PeriodBarChartView(ctx, labels, vals.toList()))
            }
            else -> {
                tvBarChartTitle.text = "📊 ULTIMI 6 MESI (KM)"
                tvBarChartSubtitle.text = "Trend complessivo delle tue uscite"
                val monthNames = arrayOf("Gen", "Feb", "Mar", "Apr", "Mag", "Giu", "Lug", "Ago", "Set", "Ott", "Nov", "Dic")
                val nowCal = Calendar.getInstance()
                val keys = mutableListOf<Pair<Int, Int>>()
                val labels = mutableListOf<String>()
                for (offset in 5 downTo 0) {
                    val c = (nowCal.clone() as Calendar).apply { add(Calendar.MONTH, -offset) }
                    keys.add(Pair(c.get(Calendar.YEAR), c.get(Calendar.MONTH)))
                    labels.add(monthNames[c.get(Calendar.MONTH)])
                }
                val vals = DoubleArray(6)
                for (w in list) {
                    cal.timeInMillis = w.id
                    val k = Pair(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH))
                    val idx = keys.indexOf(k)
                    if (idx >= 0) vals[idx] += w.distanceKm
                }
                barChartHolder.addView(PeriodBarChartView(ctx, labels, vals.toList()))
            }
        }
    }

    private fun renderHistory() {
        val ctx = requireContext()
        val host = activity as? MainActivity
        historyContainer.removeAllViews()

        val allList = TrackingRepository.getHistory()
        val (startCur, startPrev) = getPeriodBounds(historyPeriodIndex)
        val list = if (historyPeriodIndex == 3) allList else allList.filter { it.id >= startCur }
        val prevList = if (historyPeriodIndex == 3) emptyList() else allList.filter { it.id in startPrev until startCur }

        val totKm = list.sumOf { it.distanceKm }
        val totGain = list.sumOf { it.gainMeters }
        val totSteps = list.sumOf { it.steps }
        val totCal1 = list.sumOf { it.p1Kcal }
        val totSec = list.sumOf { if (it.movingSeconds > 0) it.movingSeconds else it.durationSeconds }
        val totHours = totSec / 3600
        val totMins = (totSec % 3600) / 60

        tvKpiDist.text = String.format(Locale.ITALY, "%.1f km", totKm)
        tvKpiDistSub.text = if (list.isNotEmpty()) {
            String.format(Locale.ITALY, "%d uscite • %.1f km/u", list.size, totKm / list.size)
        } else "0 uscite"

        // Badge Trend vs periodo precedente
        if (historyPeriodIndex in 0..2 && prevList.isNotEmpty()) {
            val prevKm = prevList.sumOf { it.distanceKm }
            if (prevKm > 0.1) {
                val deltaPct = (((totKm - prevKm) / prevKm) * 100.0).toInt()
                val sign = if (deltaPct >= 0) "+" else ""
                val arrow = if (deltaPct >= 0) "↗" else "↘"
                tvKpiTrendBadge.visibility = View.VISIBLE
                tvKpiTrendBadge.text = "$sign$deltaPct% $arrow"
                tvKpiTrendBadge.setTextColor(
                    ContextCompat.getColor(ctx, if (deltaPct >= 0) R.color.up_green else R.color.down_red)
                )
            } else {
                tvKpiTrendBadge.visibility = View.GONE
            }
        } else {
            tvKpiTrendBadge.visibility = View.GONE
        }

        tvKpiGain.text = "$totGain m"
        tvKpiGainSub.text = if (list.isNotEmpty()) "Media: ${totGain / list.size} m" else "Media: 0 m"

        tvKpiTime.text = String.format("%02dh %02dm", totHours, totMins)
        val weightedSpeedKmh = if (totSec > 0) totKm / (totSec / 3600.0) else 0.0
        tvKpiPaceSub.text = "Passo: ${formatPace(weightedSpeedKmh)}"

        tvKpiCal.text = "$totCal1 kcal"
        tvKpiStepsSub.text = "$totSteps passi"

        renderBarChart(list)

        if (list.isNotEmpty()) {
            val maxDist = list.maxOf { it.distanceKm }
            val maxGain = list.maxOf { it.gainMeters }
            val maxCal = list.maxOf { it.p1Kcal }
            tvRecordsSummary.visibility = View.VISIBLE
            tvRecordsSummary.text = String.format(
                Locale.ITALY,
                "🏆 RECORD DEL PERIODO:  Dist. max: %.2f km  •  D+ max: %d m  •  Kcal max: %d",
                maxDist, maxGain, maxCal
            )
        } else {
            tvRecordsSummary.visibility = View.GONE
        }

        if (list.isEmpty()) {
            val emptyTv = TextView(ctx).apply {
                text = if (allList.isEmpty()) {
                    "Nessuna camminata salvata.\nAl termine di un'uscita premi '💾 Salva'."
                } else {
                    "Nessuna camminata registrata in questo periodo.\nProva a selezionare 'Mese', 'Anno' o 'Tutto'."
                }
                setTextColor(ContextCompat.getColor(ctx, R.color.text_muted))
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                setPadding(0, 48, 0, 0)
            }
            historyContainer.addView(emptyTv)
            return
        }

        val inflater = LayoutInflater.from(ctx)
        for (item in list) {
            val card = inflater.inflate(R.layout.item_workout_history, historyContainer, false)
            card.findViewById<TextView>(R.id.tvHistDate).text = "📅 ${item.dateLabel}"
            card.findViewById<TextView>(R.id.tvHistMain).text = String.format(
                Locale.ITALY,
                "%.2f km  •  D+ %d m / D- %d m  •  %d passi",
                item.distanceKm, item.gainMeters, item.lossMeters, item.steps
            )

            val activeSec = if (item.movingSeconds > 0) item.movingSeconds else item.durationSeconds
            val h = activeSec / 3600
            val m = (activeSec % 3600) / 60
            val avgKmh = if (activeSec > 0) item.distanceKm / (activeSec / 3600.0) else 0.0
            val calText = if (item.coupleEnabled) {
                "${item.p1Name}: ${item.p1Kcal} kcal | ${item.p2Name}: ${item.p2Kcal} kcal"
            } else {
                "${item.p1Name}: ${item.p1Kcal} kcal"
            }
            card.findViewById<TextView>(R.id.tvHistSub).text = String.format(
                Locale.ITALY,
                "⏱️ %02dh %02dm (%.1f km/h)  •  🔥 %s",
                h, m, avgKmh, calText
            )

            val chartLayout = card.findViewById<LinearLayout>(R.id.layoutElevationChart)
            val chartHolder = card.findViewById<FrameLayout>(R.id.chartHolder)
            val tvRange = card.findViewById<TextView>(R.id.tvChartRange)
            if (item.altitudeProfile.size >= 2) {
                chartLayout.visibility = View.VISIBLE
                val minEle = item.altitudeProfile.min().toInt()
                val maxEle = item.altitudeProfile.max().toInt()
                tvRange.text = "⛰️ Profilo Altimetrico: Min ${minEle}m  →  Max ${maxEle}m (Δ ${maxEle - minEle}m)"
                chartHolder.removeAllViews()
                chartHolder.addView(ElevationChartView(ctx, item.altitudeProfile))
            } else {
                chartLayout.visibility = View.GONE
            }

            card.findViewById<Button>(R.id.btnOpenMaps).setOnClickListener {
                GpxManager.openWorkoutInGoogleMaps(ctx, item)
            }

            val btnGpx = card.findViewById<Button>(R.id.btnShareGpx)
            if (item.gpxFileName != null || item.routeCoords.isNotEmpty()) {
                btnGpx.visibility = View.VISIBLE
                btnGpx.setOnClickListener { host?.openWorkoutOnCaiMap(item) }
                btnGpx.setOnLongClickListener {
                    if (item.gpxFileName != null) {
                        GpxManager.shareGpxFile(ctx, item.gpxFileName)
                    } else {
                        Toast.makeText(ctx, "Nessun file GPX esportabile.", Toast.LENGTH_SHORT).show()
                    }
                    true
                }
            } else {
                btnGpx.visibility = View.GONE
            }

            card.findViewById<Button>(R.id.btnDeleteHist).setOnClickListener {
                TrackingRepository.deleteWorkout(ctx, item.id)
                renderHistory()
            }

            historyContainer.addView(card)
        }
    }

    private fun formatPace(speedKmh: Double): String {
        if (speedKmh < 0.4) return "--'--\"/km"
        val secPerKm = (3600.0 / speedKmh).toInt()
        return String.format("%d'%02d\"/km", secPerKm / 60, secPerKm % 60)
    }
}
