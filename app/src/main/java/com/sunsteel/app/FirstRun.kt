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
}
