package com.sunsteel.app

import java.util.UUID

/**
 * One-time setup applied to each install: removes sample entries left by earlier builds and, when no real
 * workouts exist, creates one workout per seeded routine, with its exercises in order and no logged sets.
 */
internal object FirstRun {
    /** Ids used by the sample data earlier builds could load: one recurring workout, six per-day workouts and six runs. */
    private val sampleWorkouts = (listOf("workout") + (0 until 6).map { "workout/$it" }).mapTo(mutableSetOf(), ::sampleId)
    private val sampleRuns = (0 until 6).mapTo(mutableSetOf()) { sampleId("run/$it") }

    private fun sampleId(key: String) = UUID.nameUUIDFromBytes("sunsteel/demo/$key".toByteArray()).toString()

    fun apply(state: State, routines: List<Routine>, now: Long, newId: () -> String): State {
        val cleaned = state.copy(
            workouts = state.workouts.filterNot { it.id in sampleWorkouts },
            cardio = state.cardio.filterNot { it.id in sampleRuns },
        )
        if (cleaned.workouts.isNotEmpty()) return cleaned
        val known = cleaned.exerciseClasses.mapTo(mutableSetOf()) { it.id }
        val workouts = routines.map { routine ->
            val exercises = routine.exerciseIds.filter { it in known }.map { Exercise(newId(), it, null, emptyList()) }
            Workout(newId(), routine.name, now, null, null, exercises)
        }
        return cleaned.copy(workouts = workouts)
    }

    /**
     * Installs set up before the separate Stretches routine was retired keep a Stretches workout. Each of its exercises
     * moves, with any logged sets, into the oldest workout named after the routine that now holds it, at that routine's
     * position. An exercise stays put when its workout is missing or already contains it; the Stretches workout is
     * removed once nothing is left in it.
     */
    fun placeStretches(state: State, routines: List<Routine>): State {
        val source = state.workouts.filter { it.name == "Stretches" }.minByOrNull { it.createdAt } ?: return state
        if (routines.any { it.name == source.name }) return state
        var workouts = state.workouts
        val remaining = source.exercises.toMutableList()
        for (exercise in source.exercises) {
            val routine = routines.find { exercise.exerciseId in it.exerciseIds } ?: continue
            val target = workouts.filter { it.name == routine.name && it.id != source.id }.minByOrNull { it.createdAt } ?: continue
            if (target.exercises.any { it.exerciseId == exercise.exerciseId }) continue
            val later = routine.exerciseIds.drop(routine.exerciseIds.indexOf(exercise.exerciseId) + 1).toSet()
            val at = target.exercises.indexOfFirst { it.exerciseId in later }.takeIf { it >= 0 } ?: target.exercises.size
            val placed = target.copy(exercises = target.exercises.toMutableList().apply { add(at, exercise) }).withBounds()
            workouts = workouts.map { if (it.id == target.id) placed else it }
            remaining.remove(exercise)
        }
        if (remaining.size == source.exercises.size) return state
        workouts = if (remaining.isEmpty()) workouts.filterNot { it.id == source.id }
            else workouts.map { if (it.id == source.id) it.copy(exercises = remaining).withBounds() else it }
        return state.copy(workouts = workouts)
    }

    /**
     * Installs from before exercises could be marked as stretches get the mark on each seeded stretch they kept.
     * Exercises the lifter created and everything else about the seeded ones stay as they are.
     */
    fun markStretches(state: State, seed: List<ExerciseClass>): State {
        val stretches = seed.filter { it.stretch }.mapTo(mutableSetOf()) { it.id }
        return state.copy(exerciseClasses = state.exerciseClasses.map { if (it.id in stretches) it.copy(stretch = true) else it })
    }
}
