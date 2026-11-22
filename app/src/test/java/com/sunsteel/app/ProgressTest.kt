package com.sunsteel.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressTest {
    private val day = 86_400_000L
    private val minute = 60_000L
    private val start = 1_800_000_000_000L
    private val classes = listOf(
        ExerciseClass("press", "Chest press", "", emptyList(), emptyList(), "counted"),
        ExerciseClass("pushdown", "Triceps pushdown", "", emptyList(), emptyList(), "counted"),
        ExerciseClass("plank", "Plank", "", emptyList(), emptyList(), "timed"),
    )

    /** One workout revisited on six days in the same order: press (with a warm-up), pushdown, plank. */
    private fun recurringWorkout(): State {
        val days = (0 until 6).map { start + it * 5 * day }
        val press = days.flatMapIndexed { index, at ->
            listOf(
                SetEntry("w$index", at, 20.0, 10, null, false, true),
                SetEntry("p$index", at + 3 * minute, 30.0 + index * 2.5, 8, null, false, false),
            )
        }
        val pushdown = days.mapIndexed { index, at -> SetEntry("t$index", at + 12 * minute, 15.0 + index, 10, null, false, false) }
        val plank = days.mapIndexed { index, at -> SetEntry("h$index", at + 22 * minute, 0.0, null, 30.0 + index * 5, false, false) }
        val exercises = listOf(
            Exercise("e1", "press", press.first().loggedAt, press),
            Exercise("e2", "pushdown", pushdown.first().loggedAt, pushdown),
            Exercise("e3", "plank", plank.first().loggedAt, plank),
        )
        return State(classes, listOf(Workout("w", "Upper body", start, start, plank.last().loggedAt, exercises)), emptyList())
    }

    @Test
    fun orderContextResetsEachDayForARecurringWorkout() {
        val state = recurringWorkout()

        // Without the daily reset, earlier days' exercises would count as "before" and split each line by day.
        val trends = workoutHistory(state, state.workouts.single()).series
        assertEquals(3, trends.size)
        assertTrue(trends.all { series -> series.points.size == 6 && series.points.first().value == 100.0 })

        val press = exerciseHistory(state, classes.first()).series.single()
        assertEquals(emptyList<String>(), press.order)
        assertEquals(6, press.points.size)
        assertEquals(listOf("Chest press"), exerciseHistory(state, classes[1]).series.single().order)
    }

    @Test
    fun firstRunSeedsRoutinesAndPurgesSampleEntries() {
        val sample = "sunsteel/demo/workout".let { java.util.UUID.nameUUIDFromBytes(it.toByteArray()).toString() }
        val sampleRun = "sunsteel/demo/run/0".let { java.util.UUID.nameUUIDFromBytes(it.toByteArray()).toString() }
        val state = State(
            classes,
            listOf(Workout(sample, "Demo", start, start, start, emptyList())),
            listOf(Cardio(sampleRun, "run", 5.0, 1500.0, 300.0, start, 7), Cardio("mine", "run", 5.0, 1600.0, 320.0, start, 6)),
        )
        val routines = listOf(Routine("push", "Push", listOf("press", "missing", "pushdown")), Routine("core", "Core", listOf("plank")))
        var next = 0

        val seeded = FirstRun.apply(state, routines, start, newId = { "id${next++}" })

        assertEquals(listOf("Push", "Core"), seeded.workouts.map { it.name })
        assertEquals(listOf("press", "pushdown"), seeded.workouts.first().exercises.map { it.exerciseId })
        assertTrue(seeded.workouts.all { workout -> workout.endAt == null && workout.exercises.all { it.sets.isEmpty() } })
        assertEquals(listOf("mine"), seeded.cardio.map { it.id })
    }

    @Test
    fun firstRunLeavesRealWorkoutsAlone() {
        val state = recurringWorkout()
        assertEquals(state, FirstRun.apply(state, listOf(Routine("push", "Push", listOf("press"))), start) { "unused" })
    }
}
