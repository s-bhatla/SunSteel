package com.sunsteel.app

data class Progress(
    val metric: String,
    val unit: String,
    val series: List<Series>,
    val best: List<Record> = emptyList(),
)

/**
 * One plotted line. [order] lists the exercises performed earlier in the workout, oldest first, leaving out stretches;
 * an empty list means the exercise opened the workout, and null means order does not apply (cardio, stretches).
 */
data class Series(
    val id: String,
    val exercise: String,
    val order: List<String>?,
    val dimension: String,
    val points: List<Point>,
    val exerciseId: String? = null,
    val metric: String? = null,
    val unit: String? = null,
)

/** [sets] counts the qualifying sets from the workout and day that this point summarizes. [logDay] is a body weight entry's day. */
data class Point(
    val at: Long,
    val value: Double,
    val rawValue: Double,
    val weightKg: Double? = null,
    val reps: Int? = null,
    val seconds: Double? = null,
    val workoutId: String? = null,
    val cardioId: String? = null,
    val distanceKm: Double? = null,
    val durationSeconds: Double? = null,
    val effort: Int? = null,
    val sets: Int = 1,
    val logDay: String? = null,
)

data class Record(
    val weightKg: Double,
    val reps: Int?,
    val seconds: Double?,
    val at: Long,
    val workoutId: String,
    val contextId: String,
    val order: List<String>?,
)

/** One exercise's work sets within a single workout on a single calendar day, under one order context. */
private data class Session(
    val contextId: String,
    val order: List<String>?,
    val workoutId: String,
    val day: String,
    val sets: MutableList<SetEntry> = mutableListOf(),
)

/** Identifies an order context; shared with the UI so the logging screen can match records. */
internal fun contextId(prior: List<String>) = if (prior.isEmpty()) "first" else prior.joinToString("+", prefix = "after:")

/** Local calendar day, "yyyy-MM-dd". A workout can be revisited on later days; order context resets each day. */
internal fun dayKey(at: Long): String {
    val calendar = java.util.Calendar.getInstance().apply { timeInMillis = at }
    return String.format(java.util.Locale.ROOT, "%04d-%02d-%02d", calendar.get(java.util.Calendar.YEAR),
        calendar.get(java.util.Calendar.MONTH) + 1, calendar.get(java.util.Calendar.DAY_OF_MONTH))
}

/** Noon on a "yyyy-MM-dd" day key, local time; where a day-level entry sits on a time axis. */
internal fun dayNoon(day: String): Long {
    val (year, month, date) = day.split('-').map { it.toInt() }
    return java.util.Calendar.getInstance().apply {
        clear()
        set(year, month - 1, date, 12, 0)
    }.timeInMillis
}

/** Stretches never count as earlier exercises, and a stretch's own sets share one context whatever came before. */
private fun sessionsFor(state: State, exerciseId: String): List<Session> {
    val names = state.exerciseClasses.associate { it.id to it.name }
    val stretches = state.exerciseClasses.filter { it.stretch }.mapTo(mutableSetOf()) { it.id }
    val stretch = exerciseId in stretches
    return state.workouts.flatMap { workout ->
        val timeline = workout.exercises.flatMap { exercise -> exercise.sets.map { exercise to it } }
            .sortedBy { (_, set) -> set.loggedAt }
        timeline.groupBy { (_, set) -> dayKey(set.loggedAt) }.flatMap { (day, entries) ->
            val earlier = linkedMapOf<String, String>()
            val sessions = linkedMapOf<String, Session>()
            for ((exercise, set) in entries) {
                if (set.isWarmup) continue
                if (exercise.exerciseId == exerciseId && !set.dirtyLastRep) {
                    val prior = if (stretch) emptyList() else earlier.filterKeys { it != exercise.id }.values.toList()
                    val id = contextId(prior)
                    val session = sessions.getOrPut(id) { Session(id, prior.map { names[it] ?: it }.takeUnless { stretch }, workout.id, day) }
                    session.sets.add(set)
                }
                if (exercise.exerciseId !in stretches) earlier[exercise.id] = exercise.exerciseId
            }
            sessions.values
        }
    }
}

private val Record.output: Double get() = seconds ?: reps?.toDouble() ?: 0.0

private fun recordSets(sessions: List<Session>): List<Record> {
    val byContext = linkedMapOf<String, MutableList<Record>>()
    for (session in sessions) {
        val records = byContext.getOrPut(session.contextId) { mutableListOf() }
        for (set in session.sets) {
            val record = Record(set.weightKg, set.reps, set.seconds, set.loggedAt, session.workoutId, session.contextId, session.order)
            if (records.any { it.weightKg >= record.weightKg && it.output >= record.output }) continue
            records.removeAll { it.weightKg <= record.weightKg && it.output <= record.output }
            records.add(record)
        }
    }
    return byContext.values.flatten().sortedWith(
        compareByDescending<Record> { it.weightKg }.thenByDescending { it.output }.thenByDescending { it.at },
    )
}

private data class SeriesBuilder(
    val id: String,
    val order: List<String>?,
    val dimension: String,
    val points: MutableMap<String, Point> = linkedMapOf(),
    val counts: MutableMap<String, Int> = mutableMapOf(),
)

/** Highest rep count the 1RM estimate uses; the Mayhew equation was built on sets up to about 15 reps. */
internal const val MAX_ESTIMATE_REPS = 15

/**
 * Mayhew et al. (1992): 1RM = 100 × weight ÷ (52.2 + 41.9 × e^(−0.055 × reps)). Its curve flattens at higher reps instead
 * of climbing in a straight line like Epley, so 12–15 rep sets are not overestimated. A single rep is its own weight.
 */
internal fun estimatedMax(weightKg: Double, reps: Int) =
    if (reps == 1) weightKg else 100 * weightKg / (52.2 + 41.9 * kotlin.math.exp(-0.055 * reps))

internal fun exerciseHistory(state: State, exercise: ExerciseClass, requestedMetric: String? = null): Progress {
    val sessions = sessionsFor(state, exercise.id)
    val allSets = sessions.flatMap { it.sets }
    val weighted = allSets.any { it.weightKg > 0 }
    val hasLowRepSet = allSets.any { it.weightKg > 0 && it.reps != null && it.reps <= MAX_ESTIMATE_REPS }
    val metric = when {
        exercise.type == "timed" -> "duration"
        requestedMetric in listOf("reps", "load-at-reps", "estimated-max") -> checkNotNull(requestedMetric)
        !weighted -> "reps"
        hasLowRepSet -> "estimated-max"
        else -> "reps"
    }
    val unit = when (metric) {
        "duration" -> "sec"
        "reps" -> "reps"
        else -> "kg"
    }
    val groups = linkedMapOf<String, SeriesBuilder>()
    for (session in sessions) {
        for (set in session.sets) {
            val reps = set.reps
            val weight = set.weightKg
            val (value, dimension) = when (metric) {
                "duration" -> (set.seconds ?: continue) to if (weighted) "${decimal(weight)} kg" else ""
                "reps" -> (reps ?: continue).toDouble() to if (weighted) "${decimal(weight)} kg" else ""
                "load-at-reps" -> weight to quantity(reps ?: continue, "rep")
                else -> {
                    if (weight <= 0 || reps == null || reps > MAX_ESTIMATE_REPS) continue
                    estimatedMax(weight, reps) to ""
                }
            }
            val id = listOf(exercise.id, session.contextId, dimension).joinToString(":")
            val group = groups.getOrPut(id) { SeriesBuilder(id, session.order, dimension) }
            val visit = "${session.workoutId}/${session.day}"
            group.counts.merge(visit, 1, Int::plus)
            val point = Point(set.loggedAt, value, value, weight, reps, set.seconds, workoutId = session.workoutId)
            val prior = group.points[visit]
            if (prior == null || value > prior.value || value == prior.value && point.at > prior.at) {
                group.points[visit] = point
            }
        }
    }
    val series = groups.values.map { group ->
        val points = group.points.map { (visit, point) -> point.copy(sets = group.counts[visit] ?: 1) }
        Series(group.id, exercise.name, group.order, group.dimension, points.sortedBy { it.at }, exercise.id, metric, unit)
    }
    return Progress(metric, unit, series, recordSets(sessions))
}

internal fun workoutHistory(state: State, workout: Workout): Progress {
    val ids = workout.exercises.mapTo(mutableSetOf()) { it.exerciseId }
    val series = state.exerciseClasses.filter { it.id in ids }.flatMap { exercise ->
        exerciseHistory(state, exercise).series.mapNotNull { group ->
            val baseline = group.points.first().value
            group.takeIf { baseline > 0 && group.points.size > 1 }?.copy(points = group.points.map { point ->
                point.copy(value = point.value / baseline * 100)
            })
        }
    }
    return Progress("indexed", "index", series)
}

internal fun cardioHistory(state: State, activity: String, requestedMetric: String): Progress {
    val metric = requestedMetric.takeIf { it in listOf("distance", "time", "pace", "effort") } ?: "pace"
    val unit = when (metric) {
        "distance" -> "km"
        "time" -> "sec"
        "effort" -> "/10"
        else -> "min/km"
    }
    val points = state.cardio.filter { it.activity == activity }.mapNotNull { entry ->
        val rawValue = when (metric) {
            "distance" -> entry.distanceKm
            "time" -> entry.durationSeconds
            "effort" -> entry.effort?.toDouble()
            else -> entry.paceSecondsPerKm
        } ?: return@mapNotNull null
        Point(
            entry.at, if (metric == "pace") rawValue / 60 else rawValue, rawValue, cardioId = entry.id,
            distanceKm = entry.distanceKm, durationSeconds = entry.durationSeconds, effort = entry.effort,
        )
    }.sortedBy { it.at }
    val series = if (points.isEmpty()) emptyList() else listOf(
        Series(activity, activity.replace('-', ' '), null, "", points, metric = metric, unit = unit),
    )
    return Progress(metric, unit, series)
}

/** Body weight, one point per logged day. */
internal fun weightHistory(state: State): Progress {
    val points = state.days.mapNotNull { log ->
        log.weightKg?.let { Point(dayNoon(log.day), it, it, weightKg = it, logDay = log.day) }
    }.sortedBy { it.at }
    val series = if (points.isEmpty()) emptyList() else listOf(
        Series("weight", "Body weight", null, "", points, metric = "weight", unit = "kg"),
    )
    return Progress("weight", "kg", series)
}

/** Metric kind for a user-defined health metric; its [Progress.unit] is the user's free-text unit. */
internal const val METRIC = "metric"

/** A health metric, one point per logged day. */
internal fun metricHistory(metric: Metric): Progress {
    val points = metric.entries.map { Point(dayNoon(it.day), it.value, it.value, logDay = it.day) }
    val series = if (points.isEmpty()) emptyList() else listOf(
        Series(metric.id, metric.name, null, "", points, metric = METRIC, unit = metric.unit),
    )
    return Progress(METRIC, metric.unit, series)
}
