package nl.vrijbaan.car

import android.text.SpannableString
import android.text.Spanned
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIconSpan
import androidx.car.app.model.Distance
import androidx.car.app.model.DistanceSpan
import androidx.car.app.model.ForegroundCarColorSpan
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.vrijbaan.driving.DrivingService
import nl.vrijbaan.driving.DrivingSession
import nl.vrijbaan.driving.DrivingState

/**
 * Het enige scherm in de auto: wat er vóór je ligt, als lijst. Leest [DrivingSession], die
 * [DrivingService] op de telefoon bijhoudt; het scherm rekent zelf niets uit.
 *
 * Het aantal rijen en de kop van elke rij blijven altijd gelijk (zie [CarRow]), zodat elke update
 * voor Android Auto een verversing is en geen nieuw scherm.
 */
class AheadScreen(carContext: CarContext, private val notRiding: () -> NotRiding?) : Screen(carContext) {

    private var state: DrivingState = DrivingSession.state.value
    private var loaded = false

    /** Rijen onder "Hier": zoveel als de auto tijdens het rijden toont, met een maximum. */
    private val slots: Int = run {
        val limit = runCatching {
            carContext.getCarService(ConstraintManager::class.java)
                .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        }.getOrDefault(6)
        (minOf(limit, MAX_ROWS) - 1).coerceAtLeast(1)
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            private var job: Job? = null

            override fun onStart(owner: LifecycleOwner) {
                job = lifecycleScope.launch {
                    DrivingSession.state.collect { next ->
                        state = next
                        loaded = true
                        invalidate()
                        // De auto hoeft niet vaker dan eens per seconde te tekenen.
                        delay(1_000)
                    }
                }
            }

            override fun onStop(owner: LifecycleOwner) {
                job?.cancel()
            }
        })
    }

    override fun onGetTemplate(): Template {
        val builder = ListTemplate.Builder()
            .setTitle(TITLE)
            .setHeaderAction(Action.APP_ICON)
            .setActionStrip(
                ActionStrip.Builder()
                    .addAction(
                        Action.Builder()
                            .setTitle("Markeer")
                            .setOnClickListener(::mark)
                            .build(),
                    )
                    .build(),
            )
        if (!loaded) return builder.setLoading(true).build()

        val model = carScreenModel(state, slots, notRiding())
        val list = ItemList.Builder()
        list.addItem(
            Row.Builder()
                .setTitle("Hier")
                .apply { model.here.take(2).forEach { addText(it) } }
                .build(),
        )
        model.rows.forEach { list.addItem(row(it)) }
        return builder.setSingleList(list.build()).build()
    }

    private fun row(row: CarRow): Row {
        // De kop is altijd hetzelfde ene teken; de afstand of "HIER" staat er als span overheen.
        val title = SpannableString(PLACEHOLDER)
        when {
            row.distanceKm == null -> Unit
            row.distanceKm <= 0.05 -> title.setSpan(CarIconSpan.create(LaneIcons.here, CarIconSpan.ALIGN_CENTER), 0, 1, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
            else -> title.setSpan(DistanceSpan.create(distance(row.distanceKm)), 0, 1, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
        }
        val builder = Row.Builder().setTitle(title)
        if (row.text.isNotEmpty()) {
            val text = SpannableString(row.text)
            color(row.tone)?.let { text.setSpan(ForegroundCarColorSpan.create(it), 0, row.lead.length, Spanned.SPAN_INCLUSIVE_EXCLUSIVE) }
            builder.addText(text)
        }
        val second = secondLine(row)
        if (second != null) builder.addText(second)
        return builder.build()
    }

    /** Borden als pictogrammen, met eventueel de toelichting erachter. */
    private fun secondLine(row: CarRow): CharSequence? {
        if (row.lanes.isEmpty()) return row.detail
        val icons = row.lanes.joinToString(" ") { PLACEHOLDER }
        val text = SpannableString(icons + (row.detail?.let { "  $it" } ?: ""))
        row.lanes.forEachIndexed { index, lane ->
            text.setSpan(CarIconSpan.create(LaneIcons.icon(lane), CarIconSpan.ALIGN_CENTER), index * 2, index * 2 + 1, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
        }
        return text
    }

    private fun mark() {
        val sent = runCatching { DrivingService.mark(carContext) }.isSuccess
        CarToast.makeText(carContext, if (sent) "Gemarkeerd" else "Markeren lukte niet", CarToast.LENGTH_SHORT).show()
    }

    private companion object {
        const val TITLE = "Vrijbaan"
        const val PLACEHOLDER = "\u00A0"
        const val MAX_ROWS = 6

        fun distance(km: Double): Distance =
            if (km < 1.0) {
                Distance.create(((km * 1000 / 50).toInt() * 50).toDouble(), Distance.UNIT_METERS)
            } else {
                Distance.create(km, Distance.UNIT_KILOMETERS_P1)
            }

        fun color(tone: Tone): CarColor? = when (tone) {
            Tone.JAM -> CarColor.RED
            Tone.SLOW -> CarColor.YELLOW
            Tone.FREE -> CarColor.GREEN
            Tone.NONE -> null
        }
    }
}
