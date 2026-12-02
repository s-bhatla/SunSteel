package com.sunsteel.app

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

data class Muscle(val id: String, val name: String)
data class Routine(val id: String, val name: String, val exerciseIds: List<String>)
data class ExerciseClass(
    val id: String,
    val name: String,
    val notes: String,
    val images: List<String>,
    val muscles: List<String>,
    val type: String,
)
data class SetEntry(
    val id: String,
    val loggedAt: Long,
    val weightKg: Double,
    val reps: Int?,
    val seconds: Double?,
    val dirtyLastRep: Boolean,
    val isWarmup: Boolean,
)
data class Exercise(
    val id: String,
    val exerciseId: String,
    val loggedAt: Long?,
    val sets: List<SetEntry>,
)
data class Workout(
    val id: String,
    val name: String,
    val createdAt: Long,
    val startAt: Long?,
    val endAt: Long?,
    val exercises: List<Exercise>,
)
data class Cardio(
    val id: String,
    val activity: String,
    val distanceKm: Double?,
    val durationSeconds: Double,
    val paceSecondsPerKm: Double?,
    val at: Long,
    val effort: Int?,
)

/** One calendar day ("yyyy-MM-dd") of body tracking: the day's body weight and protein shakes taken. */
data class DayLog(
    val day: String,
    val weightKg: Double?,
    val shakes: Int,
)

internal data class State(
    val exerciseClasses: List<ExerciseClass>,
    val workouts: List<Workout>,
    val cardio: List<Cardio>,
    val days: List<DayLog> = emptyList(),
)

class Store(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "store.json"))
    private val seed = context.assets.open("exercises.json").bufferedReader().use { input ->
        JSONArray(input.readText()).objects().map { it.toExerciseClass() }
    }
    val routines: List<Routine> = context.assets.open("routines.json").bufferedReader().use { input ->
        JSONArray(input.readText()).objects().map { item ->
            val name = item.getString("name")
            Routine(item.optString("id", slug(name)), name, item.getJSONArray("exerciseIds").strings())
        }
    }
    val muscles: List<Muscle> = listOf(
        Muscle("chest", "Chest"), Muscle("front-delts", "Front deltoids"),
        Muscle("side-delts", "Side deltoids"), Muscle("rear-delts", "Rear deltoids"),
        Muscle("triceps", "Triceps"), Muscle("biceps", "Biceps"), Muscle("forearms", "Forearms"),
        Muscle("lats", "Lats"), Muscle("upper-back", "Upper back"), Muscle("traps", "Traps"),
        Muscle("lower-back", "Lower back"), Muscle("abs", "Abs"), Muscle("obliques", "Obliques"),
        Muscle("glutes", "Glutes"), Muscle("quads", "Quadriceps"), Muscle("hamstrings", "Hamstrings"),
        Muscle("calves", "Calves"), Muscle("adductors", "Adductors"), Muscle("abductors", "Abductors"),
        Muscle("hip-flexors", "Hip flexors"), Muscle("neck", "Neck"),
    )

    private var state = synchronized(storageLock) {
        val stored = read()
        val existingIds = stored?.exerciseClasses?.mapTo(mutableSetOf()) { it.id }.orEmpty()
        val missing = seed.filterNot { it.id in existingIds }
        // Seeded exercises saved before form photos and notes shipped get them, without touching anything the user wrote.
        val seedById = seed.associateBy { it.id }
        val filled = stored?.exerciseClasses?.map { item ->
            val origin = seedById[item.id] ?: return@map item
            item.copy(
                images = item.images.ifEmpty { origin.images },
                notes = item.notes.ifBlank { origin.notes },
            )
        }
        val merged = stored?.copy(exerciseClasses = filled.orEmpty() + missing)
            ?: State(seed, emptyList(), emptyList())
        val prefs = context.getSharedPreferences("store", Context.MODE_PRIVATE)
        val seeded = if (prefs.getBoolean(FIRST_RUN_DONE, false)) merged
            else FirstRun.apply(merged, routines, System.currentTimeMillis(), ::newId)
        val placed = if (prefs.getBoolean(STRETCHES_PLACED, false)) seeded else FirstRun.placeStretches(seeded, routines)
        // The stored list is now the custom workout order, newest first; earlier installs kept it oldest first.
        val initial = if (prefs.getBoolean(WORKOUTS_ORDERED, false)) placed
            else placed.copy(workouts = placed.workouts.sortedByDescending { it.createdAt })
        if (stored == null || initial != stored) write(initial)
        prefs.edit().putBoolean(FIRST_RUN_DONE, true).putBoolean(STRETCHES_PLACED, true).putBoolean(WORKOUTS_ORDERED, true).apply()
        initial
    }

    val exerciseClasses get() = state.exerciseClasses
    val workouts get() = state.workouts
    val cardio get() = state.cardio
    val days get() = state.days

    private fun read(): State? {
        val stream = try {
            file.openRead()
        } catch (error: FileNotFoundException) {
            if (file.baseFile.exists()) throw error
            return null
        }
        return stream.bufferedReader().use { input -> stateFromJson(JSONObject(input.readText())) }
    }

    private fun write(updated: State) {
        val bytes = stateToJson(updated).toString().toByteArray(Charsets.UTF_8)
        val output = file.startWrite()
        try {
            output.write(bytes)
            output.fd.sync()
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    private fun <T> change(update: (State) -> Pair<State, T>): T = synchronized(storageLock) {
        val (next, result) = update(read() ?: state)
        write(next)
        state = next
        result
    }

    fun createWorkout(name: String? = null, routineId: String? = null): Workout = change { current ->
        val routine = routineId?.let { id -> routines.find { it.id == id } ?: errorFor("Routine") }
        val result = Workout(
            newId(), text(name ?: routine?.name ?: "Workout", "Workout name"), System.currentTimeMillis(),
            null, null, routine?.exerciseIds.orEmpty().map(::emptyExercise),
        )
        current.copy(workouts = listOf(result) + current.workouts) to result
    }

    fun renameWorkout(id: String, name: String) =
        updateWorkout(id) { _, workout -> workout.copy(name = text(name, "Workout name")) to Unit }

    fun deleteWorkout(id: String) = change { current ->
        require(current.workouts.any { it.id == id }) { "Workout not found." }
        current.copy(workouts = current.workouts.filterNot { it.id == id }) to Unit
    }

    /** Saves the custom workout order; [ids] must name every workout exactly once. */
    fun reorderWorkouts(ids: List<String>) = change { current ->
        val byId = current.workouts.associateBy { it.id }
        require(ids.size == byId.size && ids.toSet() == byId.keys) { "Include every workout exactly once." }
        current.copy(workouts = ids.map { byId.getValue(it) }) to Unit
    }

    fun reorderExercises(workoutId: String, ids: List<String>) =
        updateWorkout(workoutId) { _, workout ->
            val byId = workout.exercises.associateBy { it.id }
            require(ids.size == byId.size && ids.toSet() == byId.keys) {
                "Include every exercise exactly once."
            }
            workout.copy(exercises = ids.map { byId.getValue(it) }) to Unit
        }

    fun addExercise(workoutId: String, exerciseId: String): Exercise =
        updateWorkout(workoutId) { current, workout ->
            require(current.exerciseClasses.any { it.id == exerciseId }) { "Exercise not found." }
            val instance = emptyExercise(exerciseId)
            workout.copy(exercises = workout.exercises + instance) to instance
        }

    fun deleteExercise(workoutId: String, instanceId: String) =
        updateWorkout(workoutId) { _, workout ->
            require(workout.exercises.any { it.id == instanceId }) { "Exercise not found." }
            workout.copy(exercises = workout.exercises.filterNot { it.id == instanceId }) to Unit
        }

    fun saveSet(
        workoutId: String,
        instanceId: String,
        weightKg: Double = 0.0,
        reps: Int? = null,
        seconds: Double? = null,
        dirtyLastRep: Boolean = false,
        isWarmup: Boolean = false,
        setId: String? = null,
        loggedAt: Long? = null,
    ): SetEntry = updateExercise(workoutId, instanceId) { current, exercise ->
        val type = current.exerciseClasses.find { it.id == exercise.exerciseId }?.type ?: errorFor("Exercise")
        val old = setId?.let { itemId -> exercise.sets.find { it.id == itemId } ?: errorFor("Set") }
        require(weightKg.isFinite() && weightKg in 0.0..10_000.0) { "Enter a valid weight in kg." }
        if (type == "counted") {
            require(reps != null && reps in 1..10_000) { "Enter a whole number of reps." }
        } else {
            require(seconds != null && seconds.isFinite() && seconds in 0.001..86_400.0) {
                "Enter a duration greater than zero."
            }
        }
        val set = SetEntry(
            old?.id ?: newId(), loggedAt ?: old?.loggedAt ?: System.currentTimeMillis(), weightKg,
            reps.takeIf { type == "counted" }, seconds.takeIf { type == "timed" },
            type == "counted" && dirtyLastRep, isWarmup,
        )
        val sets = if (old == null) exercise.sets + set else exercise.sets.map { if (it.id == old.id) set else it }
        exercise.copy(sets = sets) to set
    }

    fun deleteSet(workoutId: String, instanceId: String, setId: String) =
        updateExercise(workoutId, instanceId) { _, exercise ->
            require(exercise.sets.any { it.id == setId }) { "Set not found." }
            exercise.copy(sets = exercise.sets.filterNot { it.id == setId }) to Unit
        }

    fun saveCardio(
        activity: String,
        distanceKm: Double?,
        durationSeconds: Double,
        effort: Int? = null,
        at: Long? = null,
        id: String? = null,
    ): Cardio = change { current ->
        val old = id?.let { entryId -> current.cardio.find { it.id == entryId } ?: errorFor("Cardio entry") }
        val activityId = slug(text(activity, "Activity", 60))
        require(activityId.isNotEmpty()) { "Use letters or digits in the activity name." }
        if (activityId == "run") require(distanceKm != null) { "Enter the distance for the run." }
        require(distanceKm == null || distanceKm.isFinite() && distanceKm in 0.001..100_000.0) {
            "Enter a valid distance in km."
        }
        require(durationSeconds.isFinite() && durationSeconds in 1.0..604_800.0) {
            "Enter a duration of at least one second."
        }
        require(effort == null || effort in 1..10) { "Effort must be between 1 and 10." }
        val entry = Cardio(
            old?.id ?: newId(), activityId, distanceKm, durationSeconds, distanceKm?.let { durationSeconds / it },
            at ?: old?.at ?: System.currentTimeMillis(), effort,
        )
        val entries = if (old == null) current.cardio + entry else current.cardio.map { if (it.id == id) entry else it }
        current.copy(cardio = entries) to entry
    }

    fun deleteCardio(id: String) = change { current ->
        require(current.cardio.any { it.id == id }) { "Cardio entry not found." }
        current.copy(cardio = current.cardio.filterNot { it.id == id }) to Unit
    }

    /** Adds one protein shake to [day] and returns that day's new count. */
    fun addShake(day: String): Int = change { current ->
        val count = (current.days.find { it.day == day }?.shakes ?: 0) + 1
        require(count <= MAX_SHAKES) { "$MAX_SHAKES shakes is the most one day can hold." }
        putDay(current, day) { it.copy(shakes = count) } to count
    }

    fun setShakes(day: String, count: Int) = change { current ->
        require(count in 0..MAX_SHAKES) { "Shakes must be between 0 and $MAX_SHAKES." }
        putDay(current, day) { it.copy(shakes = count) } to Unit
    }

    /** Records the body weight for [day], replacing any earlier entry for that day. */
    fun saveWeight(day: String, weightKg: Double) = change { current ->
        require(weightKg.isFinite() && weightKg in 1.0..1_000.0) { "Enter a weight between 1 and 1000 kg." }
        putDay(current, day) { it.copy(weightKg = weightKg) } to Unit
    }

    fun deleteWeight(day: String) = change { current ->
        require(current.days.any { it.day == day && it.weightKg != null }) { "Weight entry not found." }
        putDay(current, day) { it.copy(weightKg = null) } to Unit
    }

    /** Writes every record to [output] as a zip; see [writeArchive]. */
    fun exportTo(output: java.io.OutputStream, activityNames: Map<String, String>) =
        writeArchive(synchronized(storageLock) { state }, activityNames, output)

    fun saveExerciseClass(
        name: String,
        type: String,
        muscles: List<String>,
        notes: String = "",
        images: List<String> = emptyList(),
        id: String? = null,
    ): ExerciseClass = change { current ->
        val cleanedName = text(name, "Exercise name")
        val exerciseId = id ?: slug(cleanedName).take(80).trimEnd('-')
        require(exerciseId.matches(Regex("^[a-z0-9][a-z0-9_-]{0,79}$"))) {
            "Choose an exercise name containing letters or digits."
        }
        val old = current.exerciseClasses.find { it.id == exerciseId }
        require(id != null || old == null) { "An exercise with that name already exists." }
        require(type == "counted" || type == "timed") { "Choose counted or timed." }
        val allowedMuscles = this.muscles.mapTo(mutableSetOf()) { it.id }
        require(muscles.all { it in allowedMuscles }) { "Select muscles from the list." }
        require(notes.length <= 20_000) { "Notes are too long." }
        require(images.size <= 12 && images.all(::validImage)) { "Choose a local JPEG, PNG, or WebP image." }
        require(old == null || old.type == type || current.workouts.none { workout ->
            workout.exercises.any { it.exerciseId == exerciseId && it.sets.isNotEmpty() }
        }) { "Create a separate exercise to change type once sets have been logged." }
        val entry = ExerciseClass(exerciseId, cleanedName, notes, images.toList(), muscles.distinct(), type)
        val catalog = if (old == null) current.exerciseClasses + entry
            else current.exerciseClasses.map { if (it.id == exerciseId) entry else it }
        current.copy(exerciseClasses = catalog) to entry
    }

    fun exerciseProgress(id: String, metric: String? = null): Progress =
        exerciseHistory(state, exerciseClasses.find { it.id == id } ?: errorFor("Exercise"), metric)

    fun workoutProgress(id: String): Progress =
        workoutHistory(state, workouts.find { it.id == id } ?: errorFor("Workout"))

    fun cardioProgress(activity: String, metric: String = "pace"): Progress =
        cardioHistory(state, slug(activity), metric)

    fun weightProgress(): Progress = weightHistory(state)

    /** Applies [update] to one day's log; a day with no weight and no shakes is dropped. */
    private fun putDay(current: State, day: String, update: (DayLog) -> DayLog): State {
        require(day.matches(Regex("^\\d{4}-\\d{2}-\\d{2}$"))) { "Choose a valid day." }
        val updated = update(current.days.find { it.day == day } ?: DayLog(day, null, 0))
        val others = current.days.filterNot { it.day == day }
        val days = if (updated.weightKg == null && updated.shakes == 0) others else others + updated
        return current.copy(days = days.sortedBy { it.day })
    }

    private fun <T> updateWorkout(id: String, update: (State, Workout) -> Pair<Workout, T>): T =
        change { current ->
            val workout = current.workouts.find { it.id == id } ?: errorFor("Workout")
            val (updated, result) = update(current, workout)
            val withBounds = updated.withBounds()
            current.copy(workouts = current.workouts.map { if (it.id == id) withBounds else it }) to result
        }

    private fun <T> updateExercise(
        workoutId: String,
        instanceId: String,
        update: (State, Exercise) -> Pair<Exercise, T>,
    ): T = updateWorkout(workoutId) { current, workout ->
        val exercise = workout.exercises.find { it.id == instanceId } ?: errorFor("Exercise")
        val (updated, result) = update(current, exercise)
        val withTime = updated.copy(loggedAt = updated.sets.minOfOrNull { it.loggedAt })
        workout.copy(exercises = workout.exercises.map { if (it.id == instanceId) withTime else it }) to result
    }

    private companion object {
        val storageLock = Any()
        const val FIRST_RUN_DONE = "first-run-done"
        const val STRETCHES_PLACED = "stretches-placed"
        const val WORKOUTS_ORDERED = "workouts-ordered"
        const val MAX_SHAKES = 20
    }
}

private fun validImage(image: String): Boolean {
    if (image.startsWith("data:image/")) {
        val pieces = image.split(',', limit = 2)
        return pieces.size == 2 && pieces[0] in setOf("data:image/jpeg;base64", "data:image/png;base64", "data:image/webp;base64")
            && pieces[1].length in 1..327_680 && pieces[1].matches(Regex("^[a-zA-Z0-9+/]+={0,2}$"))
    }
    return ".." !in image && image.matches(Regex("^/(images|assets)/[a-zA-Z0-9_./% -]+\\.(png|jpe?g|webp|gif|avif)$", RegexOption.IGNORE_CASE))
}

internal fun slug(value: String) = Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
    .replace(Regex("[^a-z0-9]+"), "-").trim('-')

/** Sets [Workout.startAt] and [Workout.endAt] to the earliest and latest logged set. */
internal fun Workout.withBounds(): Workout {
    val times = exercises.flatMap { exercise -> exercise.sets.map { it.loggedAt } }
    return copy(startAt = times.minOrNull(), endAt = times.maxOrNull())
}

private fun newId(): String = UUID.randomUUID().toString()
private fun emptyExercise(exerciseId: String) = Exercise(newId(), exerciseId, null, emptyList())
private fun errorFor(label: String): Nothing = throw IllegalArgumentException("$label not found.")
private fun text(input: String, label: String, limit: Int = 120) = input.trim().also {
    require(it.length in 1..limit) { "$label must be between 1 and $limit characters." }
}
