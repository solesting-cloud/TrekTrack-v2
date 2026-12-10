package com.trektrack.gps

import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import android.graphics.drawable.GradientDrawable
import androidx.appcompat.widget.AppCompatButton
import java.util.Locale

class CoachFragment : Fragment() {

    private lateinit var tvCoachGoalHeader: TextView
    private lateinit var btnCoachInjury: Button
    private lateinit var btnOpenCoachConfig: Button
    private lateinit var tvWeeklyCoachProgress: TextView
    private lateinit var progressWeeklyKcal: ProgressBar
    private lateinit var tvRecoveryStatus: TextView
    private lateinit var btnAdvanceCycleWeek: Button
    private lateinit var coachSessionsContainer: LinearLayout

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_coach, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        tvCoachGoalHeader = view.findViewById(R.id.tvCoachGoalHeader)
        btnCoachInjury = view.findViewById(R.id.btnCoachInjury)
        btnOpenCoachConfig = view.findViewById(R.id.btnOpenCoachConfig)
        tvWeeklyCoachProgress = view.findViewById(R.id.tvWeeklyCoachProgress)
        progressWeeklyKcal = view.findViewById(R.id.progressWeeklyKcal)
        tvRecoveryStatus = view.findViewById(R.id.tvRecoveryStatus)
        btnAdvanceCycleWeek = view.findViewById(R.id.btnAdvanceCycleWeek)
        coachSessionsContainer = view.findViewById(R.id.coachSessionsContainer)

        btnOpenCoachConfig.setOnClickListener { showCoachConfigDialog() }
        btnCoachInjury.setOnClickListener { showDiscomfortDialog() }

        btnAdvanceCycleWeek.setOnClickListener {
            val nextWeek = CoachEngine.getNextCycleWeek(TrackingRepository.coachCycleWeek)
            TrackingRepository.coachDiscomfortMode = 0
            TrackingRepository.generateCoachPlan(
                context = requireContext(),
                goalIdx = TrackingRepository.coachGoalIndex,
                daysIdx = TrackingRepository.coachDaysIndex,
                hoursIdx = TrackingRepository.coachWeeklyHoursIndex,
                terrainIdx = TrackingRepository.coachTerrainIndex,
                cycleWeek = nextWeek,
                kcalTarget = TrackingRepository.weeklyKcalTarget
            )
            refreshCoachView()
            Toast.makeText(
                requireContext(),
                "Generata ${CoachEngine.getCycleName(nextWeek)} del mesociclo!",
                Toast.LENGTH_LONG
            ).show()
        }

        refreshCoachView()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun showDiscomfortDialog() {
        val ctx = requireContext()
        val options = arrayOf(
            "🟢 Nessun fastidio (Piano normale)",
            "🟡 Affaticamento muscolare (Riduci intensità -35%)",
            "🔴 Fastidio ginocchio / articolare (Solo pianura blanda max 40')"
        )
        AlertDialog.Builder(ctx)
            .setTitle("🩹 Stato Fisico & Adattamento in Corsa")
            .setSingleChoiceItems(options, TrackingRepository.coachDiscomfortMode) { dialog, which ->
                TrackingRepository.setDiscomfortModeAndRecalculate(ctx, which)
                refreshCoachView()
                dialog.dismiss()
                val msg = when (which) {
                    2 -> "Sedute rimanenti ricalcolate in scarico articolare protettivo."
                    1 -> "Sedute rimanenti alleggerite per recupero muscolare."
                    else -> "Condizione ottimale: sedute ripristinate al piano regolare."
                }
                Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Chiudi", null)
            .show()
    }

    private fun showCoachConfigDialog() {
        val ctx = requireContext()
        val p1 = TrackingRepository.profile1
        val maxHr = p1.estimatedMaxHr()
        val z2Low = (maxHr * 0.60).toInt()
        val z2High = (maxHr * 0.72).toInt()
        val bmr = p1.calculateBMR().toInt()

        val goals = listOf(
            "🔥 Dimagrimento / Brucia-Grassi (Zona 2)",
            "❤️ Resistenza Aerobica & Fiato",
            "⛰️ Forza & Potenza in Salita (VAM)",
            "🎯 Misto Variato (Cardio + Salita + Ritmo)"
        )
        val days = listOf("2 uscite / sett.", "3 uscite / sett.", "4 uscite / sett.", "5 uscite / sett.")
        val weeklyTimes = listOf("2h 00m a settimana", "3h 00m a settimana", "4h 30m a settimana", "6h 00m a settimana")
        val terrains = listOf("Pianura / Lungomare", "Misto Collinare", "Salita / Montagna")
        val cycles = listOf(
            "Settimana 1: Base Aerobica",
            "Settimana 2: Carico Progressivo (+8%)",
            "Settimana 3: Picco Allenante (+15%)",
            "Settimana 4: Scarico Rigenerante (-25%)"
        )

        val scrollWrapper = ScrollView(ctx)
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(6))
        }
        scrollWrapper.addView(container)

        container.addView(TextView(ctx).apply {
            text = "👤 Dati dal tuo Profilo (${p1.name}):\n" +
                   "${p1.age} anni • ${p1.weightKg.toInt()} kg (+${p1.packKg.toInt()}kg zaino) • BMR $bmr kcal/g\n" +
                   "FC Max stimata: $maxHr bpm • Zona 2: $z2Low–$z2High bpm"
            textSize = 11f
            setTextColor(ContextCompat.getColor(ctx, R.color.accent_blue))
            setBackgroundResource(R.drawable.bg_input)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        })

        fun addLabel(txt: String) {
            container.addView(TextView(ctx).apply {
                text = txt
                textSize = 12f
                setPadding(0, dp(8), 0, dp(2))
            })
        }

        addLabel("Obiettivo allenamento:")
        val spGoal = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, goals)
            setSelection(TrackingRepository.coachGoalIndex.coerceIn(0, 3))
        }
        container.addView(spGoal)

        addLabel("Tempo totale disponibile a settimana:")
        val spHours = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, weeklyTimes)
            setSelection(TrackingRepository.coachWeeklyHoursIndex.coerceIn(0, 3))
        }
        container.addView(spHours)

        addLabel("Ripartizione uscite settimanali:")
        val spDays = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, days)
            setSelection(TrackingRepository.coachDaysIndex.coerceIn(0, 3))
        }
        container.addView(spDays)

        addLabel("Terreno prevalente:")
        val spTerrain = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, terrains)
            setSelection(TrackingRepository.coachTerrainIndex.coerceIn(0, 2))
        }
        container.addView(spTerrain)

        addLabel("Fase progressione (Mesociclo 4 settimane):")
        val spCycle = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, cycles)
            setSelection((TrackingRepository.coachCycleWeek - 1).coerceIn(0, 3))
        }
        container.addView(spCycle)

        addLabel("Target calorie settimanali (kcal):")
        val etKcal = EditText(ctx).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(TrackingRepository.weeklyKcalTarget.toString())
        }
        container.addView(etKcal)

        AlertDialog.Builder(ctx)
            .setTitle("🎯 Configura Piano Coach")
            .setView(scrollWrapper)
            .setPositiveButton("Genera Piano") { _, _ ->
                val kcalTarget = etKcal.text.toString().toIntOrNull() ?: 1800
                TrackingRepository.generateCoachPlan(
                    context = ctx,
                    goalIdx = spGoal.selectedItemPosition,
                    daysIdx = spDays.selectedItemPosition,
                    hoursIdx = spHours.selectedItemPosition,
                    terrainIdx = spTerrain.selectedItemPosition,
                    cycleWeek = spCycle.selectedItemPosition + 1,
                    kcalTarget = kcalTarget
                )
                refreshCoachView()
                Toast.makeText(ctx, "Piano Coach aggiornato sui tuoi parametri!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    fun refreshCoachView() {
        if (!isAdded || view == null) return
        val ctx = requireContext()
        val host = activity as? MainActivity

        val goalNames = listOf("Dimagrimento", "Resistenza", "Forza/Salita", "Misto Variato")
        val currentGoalName = goalNames.getOrElse(TrackingRepository.coachGoalIndex) { "Piano" }
        val cycleTag = CoachEngine.getCycleName(TrackingRepository.coachCycleWeek)
        tvCoachGoalHeader.text = "📅 $currentGoalName ($cycleTag)"

        if (TrackingRepository.coachDiscomfortMode > 0) {
            btnCoachInjury.text = "🩹 Adattato!"
            btnCoachInjury.setTextColor(ContextCompat.getColor(ctx, R.color.down_red))
        } else {
            btnCoachInjury.text = "🩹 Fastidio"
            btnCoachInjury.setTextColor(ContextCompat.getColor(ctx, R.color.cal_amber))
        }

        val sevenDaysAgoMs = System.currentTimeMillis() - (7L * 24L * 3600L * 1000L)
        val recentWorkouts = TrackingRepository.getHistory().filter { it.id >= sevenDaysAgoMs }
        val weekKm = recentWorkouts.sumOf { it.distanceKm }
        val weekKcal = recentWorkouts.sumOf { it.p1Kcal }
        val weekMin = recentWorkouts.sumOf { (if (it.movingSeconds > 0) it.movingSeconds else it.durationSeconds) / 60 }

        val targetKcal = TrackingRepository.weeklyKcalTarget
        val remainingKcal = (targetKcal - weekKcal).coerceAtLeast(0)
        val pctKcal = ((weekKcal.toDouble() / targetKcal.coerceAtLeast(1)) * 100.0).toInt().coerceIn(0, 100)

        tvWeeklyCoachProgress.text = String.format(
            Locale.ITALY,
            "7gg: %.1f km (%d min) • Kcal: %d / %d (%d%%) • Mancano %d",
            weekKm, weekMin, weekKcal, targetKcal, pctKcal, remainingKcal
        )
        progressWeeklyKcal.progress = pctKcal

        val (fatigueLevel, fatigueMsg) = TrackingRepository.getJointFatigueLevel()
        tvRecoveryStatus.text = fatigueMsg
        tvRecoveryStatus.setTextColor(
            ContextCompat.getColor(
                ctx,
                when (fatigueLevel) {
                    2 -> R.color.down_red
                    1 -> R.color.cal_amber
                    else -> R.color.up_green
                }
            )
        )

        if (TrackingRepository.areAllCoachSessionsCompleted()) {
            val nextWeek = CoachEngine.getNextCycleWeek(TrackingRepository.coachCycleWeek)
            btnAdvanceCycleWeek.visibility = View.VISIBLE
            btnAdvanceCycleWeek.text = "🎉 Settimana finita! Genera ${CoachEngine.getCycleName(nextWeek)}"
        } else {
            btnAdvanceCycleWeek.visibility = View.GONE
        }

        coachSessionsContainer.removeAllViews()
        val sessions = TrackingRepository.coachSessions
        val compactMode = sessions.size >= 4

        for ((index, session) in sessions.withIndex()) {
            val statusColorRes = when (session.status) {
                1 -> R.color.up_green
                2 -> R.color.down_red
                else -> if (session.isRecoverySession) R.color.cal_amber else R.color.primary
            }

            // Card orizzontale: banda laterale colorata + contenuto
            val outerCard = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundResource(R.drawable.bg_card)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                ).apply { bottomMargin = dp(6) }
                gravity = Gravity.CENTER_VERTICAL
            }

            val stripe = View(ctx).apply {
                setBackgroundColor(ContextCompat.getColor(ctx, statusColorRes))
                layoutParams = LinearLayout.LayoutParams(dp(5), LinearLayout.LayoutParams.MATCH_PARENT).apply {
                    setMargins(dp(4), dp(8), dp(2), dp(8))
                }
            }

            val cardBody = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val topRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val dateLabelText = session.dayTitle.ifEmpty {
                CoachEngine.formatCalendarDayLabel(session.dateTimestampMs)
            }

            val dateBadge = TextView(ctx).apply {
                text = "📅 $dateLabelText"
                setBackgroundResource(R.drawable.bg_pill_dark)
                setTextColor(ContextCompat.getColor(ctx, R.color.accent_blue))
                setTypeface(null, Typeface.BOLD)
                textSize = 10.5f
                setPadding(dp(7), dp(2), dp(7), dp(2))
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
            }

            val titleTv = TextView(ctx).apply {
                text = session.sessionTitle
                setTextColor(ContextCompat.getColor(ctx, R.color.text_white))
                setTypeface(null, Typeface.BOLD)
                textSize = if (compactMode) 11.5f else 12.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val statusText = when (session.status) {
                1 -> "✅ FATTA"
                2 -> "⏭️ SALTATA"
                else -> if (session.isRecoverySession) "🔄 ADATTATA" else "DA FARE"
            }

            val statusTv = TextView(ctx).apply {
                text = statusText
                setTextColor(ContextCompat.getColor(ctx, statusColorRes))
                setTypeface(null, Typeface.BOLD)
                textSize = 10f
                maxLines = 1
                setPadding(dp(4), 0, 0, 0)
            }

            topRow.addView(dateBadge)
            topRow.addView(titleTv)
            topRow.addView(statusTv)

            val targets = TextView(ctx).apply {
                text = String.format(
                    Locale.ITALY,
                    "⏱️ %d' • ⚡ %.1f km/h • ⛰️ D+ %dm • 🔥 ~%d kcal",
                    session.targetMinutes, session.targetSpeedKmh, session.targetGainM, session.targetKcal
                )
                setTextColor(ContextCompat.getColor(ctx, R.color.primary))
                textSize = 11f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(3), 0, dp(2))
            }

            val phasesTv = TextView(ctx).apply {
                text = session.phasesSummary
                setTextColor(ContextCompat.getColor(ctx, R.color.text_muted))
                textSize = 10f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                visibility = if (compactMode) View.GONE else View.VISIBLE
            }

            val btnRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(5), 0, 0)
            }

            fun makeActionBtn(label: String, bgColorRes: Int, txtColorRes: Int, weight: Float): AppCompatButton {
                return AppCompatButton(ctx).apply {
                    text = label
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(9).toFloat()
                        setColor(ContextCompat.getColor(ctx, bgColorRes))
                    }
                    setTextColor(ContextCompat.getColor(ctx, txtColorRes))
                    setTypeface(null, Typeface.BOLD)
                    textSize = 11f
                    maxLines = 1
                    isAllCaps = false
                    setPadding(dp(4), 0, dp(4), 0)
                    minHeight = 0
                    minimumHeight = 0
                    layoutParams = LinearLayout.LayoutParams(0, dp(32), weight).apply {
                        marginEnd = dp(5)
                    }
                }
            }

            val btnStartSession = makeActionBtn("▶ Avvia", R.color.primary, R.color.on_primary, 1.05f).apply {
                setOnClickListener {
                    TrackingRepository.activeCoachSession = session
                    host?.navigateToTab(R.id.nav_tracker)
                    if (!TrackingRepository.stats.value.isTracking) {
                        host?.requestPermissionsAndStartTracking()
                    } else {
                        host?.launchTrackingService(LocationTrackingService.ACTION_COACH_STATUS)
                    }
                }
            }

            val btnDone = makeActionBtn(
                if (session.status == 1) "↩ Riapri" else "✓ Fatta",
                R.color.surface_light,
                R.color.up_green,
                0.95f
            ).apply {
                setOnClickListener {
                    TrackingRepository.markCoachSessionDone(ctx, index)
                    refreshCoachView()
                }
            }

            val isSkipped = (session.status == 2)
            val btnSkip = makeActionBtn(
                if (isSkipped) "↩ Annulla" else "⏭️ Salta",
                R.color.surface_light,
                if (isSkipped) R.color.down_red else R.color.cal_amber,
                1.0f
            ).apply {
                (layoutParams as LinearLayout.LayoutParams).marginEnd = 0
                setOnClickListener {
                    val (_, feedbackMsg) = TrackingRepository.toggleCoachSessionSkipped(ctx, index)
                    refreshCoachView()
                    if (feedbackMsg.isNotEmpty()) {
                        Toast.makeText(ctx, feedbackMsg, Toast.LENGTH_LONG).show()
                    }
                }
            }

            btnRow.addView(btnStartSession)
            btnRow.addView(btnDone)
            btnRow.addView(btnSkip)

            cardBody.addView(topRow)
            cardBody.addView(targets)
            cardBody.addView(phasesTv)
            cardBody.addView(btnRow)

            outerCard.addView(stripe)
            outerCard.addView(cardBody)
            coachSessionsContainer.addView(outerCard)
        }
    }
}
