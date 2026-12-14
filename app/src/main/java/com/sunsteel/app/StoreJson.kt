package com.sunsteel.app

import org.json.JSONArray
import org.json.JSONObject

private const val SCHEMA_VERSION = 1

internal fun JSONArray.objects() = List(length()) { index -> getJSONObject(index) }
internal fun JSONArray.strings() = List(length()) { index -> getString(index) }

internal fun JSONObject.toExerciseClass() = ExerciseClass(
    getString("id"), getString("name"), optString("notes", ""),
    optJSONArray("images")?.strings().orEmpty(), getJSONArray("muscles").strings(), getString("type"),
    optBoolean("stretch"),
)

internal fun stateFromJson(json: JSONObject): State {
    require(json.getInt("version") == SCHEMA_VERSION) { "Unsupported SunSteel storage version." }
    return State(
        json.getJSONArray("exerciseClasses").objects().map { it.toExerciseClass() },
        json.getJSONArray("workouts").objects().map { it.toWorkout() },
        json.getJSONArray("cardio").objects().map { it.toCardio() },
        json.optJSONArray("days")?.objects()?.map { it.toDayLog() }.orEmpty(),
        json.optJSONArray("folders")?.objects()?.map { it.toFolder() }.orEmpty(),
    )
}

internal fun stateToJson(state: State): JSONObject = JSONObject().apply {
    put("version", SCHEMA_VERSION)
    put("exerciseClasses", JSONArray(state.exerciseClasses.map { it.toJson() }))
    put("workouts", JSONArray(state.workouts.map { it.toJson() }))
    put("cardio", JSONArray(state.cardio.map { it.toJson() }))
    put("days", JSONArray(state.days.map { it.toJson() }))
    put("folders", JSONArray(state.folders.map { it.toJson() }))
}

private fun JSONObject.toWorkout() = Workout(
    getString("id"), getString("name"), getLong("createdAt"), longOrNull("startAt"), longOrNull("endAt"),
    getJSONArray("exercises").objects().map { it.toExercise() },
)

private fun JSONObject.toExercise() = Exercise(
    getString("id"), getString("exerciseId"), longOrNull("loggedAt"),
    getJSONArray("sets").objects().map { it.toSet() },
)

private fun JSONObject.toSet() = SetEntry(
    getString("id"), getLong("loggedAt"), getDouble("weightKg"), intOrNull("reps"),
    doubleOrNull("seconds"), optBoolean("dirtyLastRep"), optBoolean("isWarmup"),
)

private fun JSONObject.toCardio(): Cardio {
    val distance = doubleOrNull("distanceKm")
    val duration = getDouble("durationSeconds")
    return Cardio(
        getString("id"), getString("activity"), distance, duration, distance?.let { duration / it },
        getLong("at"), intOrNull("effort"),
    )
}

private fun JSONObject.toDayLog() = DayLog(getString("day"), doubleOrNull("weightKg"), optInt("shakes", 0))

private fun JSONObject.toFolder() = MetricFolder(
    getString("id"), getString("name"),
    getJSONArray("metrics").objects().map { metric ->
        Metric(
            metric.getString("id"), metric.getString("name"), metric.optString("unit", ""),
            metric.getJSONArray("entries").objects().map { MetricEntry(it.getString("day"), it.getDouble("value")) },
        )
    },
)

private fun ExerciseClass.toJson() = JSONObject().apply {
    put("id", id)
    put("name", name)
    put("notes", notes)
    put("images", JSONArray(images))
    put("muscles", JSONArray(muscles))
    put("type", type)
    put("stretch", stretch)
}

private fun Workout.toJson() = JSONObject().apply {
    put("id", id)
    put("name", name)
    put("createdAt", createdAt)
    put("startAt", startAt ?: JSONObject.NULL)
    put("endAt", endAt ?: JSONObject.NULL)
    put("exercises", JSONArray(exercises.map { it.toJson() }))
}

private fun Exercise.toJson() = JSONObject().apply {
    put("id", id)
    put("exerciseId", exerciseId)
    put("loggedAt", loggedAt ?: JSONObject.NULL)
    put("sets", JSONArray(sets.map { it.toJson() }))
}

private fun SetEntry.toJson() = JSONObject().apply {
    put("id", id)
    put("loggedAt", loggedAt)
    put("weightKg", weightKg)
    put("reps", reps ?: JSONObject.NULL)
    put("seconds", seconds ?: JSONObject.NULL)
    put("dirtyLastRep", dirtyLastRep)
    put("isWarmup", isWarmup)
}

private fun Cardio.toJson() = JSONObject().apply {
    put("id", id)
    put("activity", activity)
    put("distanceKm", distanceKm ?: JSONObject.NULL)
    put("durationSeconds", durationSeconds)
    put("paceSecondsPerKm", paceSecondsPerKm ?: JSONObject.NULL)
    put("at", at)
    put("effort", effort ?: JSONObject.NULL)
}

private fun DayLog.toJson() = JSONObject().apply {
    put("day", day)
    put("weightKg", weightKg ?: JSONObject.NULL)
    put("shakes", shakes)
}

private fun MetricFolder.toJson() = JSONObject().apply {
    put("id", id)
    put("name", name)
    put("metrics", JSONArray(metrics.map { metric ->
        JSONObject().apply {
            put("id", metric.id)
            put("name", metric.name)
            put("unit", metric.unit)
            put("entries", JSONArray(metric.entries.map { JSONObject().put("day", it.day).put("value", it.value) }))
        }
    }))
}

private fun JSONObject.intOrNull(key: String) = if (isNull(key)) null else getInt(key)
private fun JSONObject.longOrNull(key: String) = if (isNull(key)) null else getLong(key)
private fun JSONObject.doubleOrNull(key: String) = if (isNull(key)) null else getDouble(key)
