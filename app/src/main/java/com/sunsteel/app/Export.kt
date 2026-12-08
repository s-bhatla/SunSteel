package com.sunsteel.app

import java.io.OutputStream
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writes the full history as a zip: `sunsteel.json`, a complete backup in the app's storage format (custom
 * exercises and their photos included), plus `sets.csv`, `cardio.csv`, `daily.csv` and `metrics.csv` for spreadsheets.
 * Dates and times are local; numbers use a dot decimal separator. Closes [output].
 */
internal fun writeArchive(state: State, activityNames: Map<String, String>, output: OutputStream) {
    val names = state.exerciseClasses.associate { it.id to it.name }
    val time = SimpleDateFormat("HH:mm", Locale.ROOT)
    fun clockOf(at: Long) = time.format(Date(at))

    val sets = state.workouts.flatMap { workout ->
        workout.exercises.flatMap { exercise -> exercise.sets.map { Triple(workout, exercise, it) } }
    }.sortedBy { it.third.loggedAt }.map { (workout, exercise, set) ->
        listOf(
            dayKey(set.loggedAt), clockOf(set.loggedAt), workout.name, names[exercise.exerciseId] ?: exercise.exerciseId,
            plain(set.weightKg), set.reps?.toString(), set.seconds?.let(::plain), set.isWarmup.toString(), set.dirtyLastRep.toString(),
        )
    }
    val cardio = state.cardio.sortedBy { it.at }.map { session ->
        listOf(
            dayKey(session.at), clockOf(session.at), activityNames[session.activity] ?: session.activity,
            session.distanceKm?.let(::plain), plain(session.durationSeconds),
            session.paceSecondsPerKm?.let { plain(Math.round(it * 10) / 10.0) }, session.effort?.toString(),
        )
    }
    val daily = state.days.sortedBy { it.day }.map { log ->
        listOf(log.day, log.weightKg?.let(::plain), log.shakes.toString())
    }
    val metrics = state.folders.flatMap { folder ->
        folder.metrics.flatMap { metric -> metric.entries.map { listOf(folder.name, metric.name, metric.unit, it.day, plain(it.value)) } }
    }

    ZipOutputStream(output.buffered()).use { zip ->
        fun entry(name: String, text: String) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(text.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        entry("sunsteel.json", stateToJson(state).toString(2))
        entry("sets.csv", csv(listOf("date", "time", "workout", "exercise", "weight_kg", "reps", "seconds", "easy_set", "lost_form"), sets))
        entry("cardio.csv", csv(listOf("date", "time", "activity", "distance_km", "duration_seconds", "pace_seconds_per_km", "effort"), cardio))
        entry("daily.csv", csv(listOf("date", "weight_kg", "protein_shakes"), daily))
        entry("metrics.csv", csv(listOf("folder", "metric", "unit", "date", "value"), metrics))
    }
}

private fun plain(value: Double): String = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()

/** RFC 4180: fields with commas, quotes or line breaks are quoted; empty for null. */
private fun csv(header: List<String>, rows: List<List<String?>>): String = buildString {
    (listOf(header) + rows).forEach { row ->
        row.joinTo(this, ",") { field ->
            val value = field.orEmpty()
            if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + value.replace("\"", "\"\"") + "\"" else value
        }
        append("\r\n")
    }
}
