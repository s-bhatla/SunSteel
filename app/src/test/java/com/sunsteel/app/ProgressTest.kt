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
    fun stretchesStayOutOfTheExerciseOrder() {
        val base = recurringWorkout()
        val stretch = ExerciseClass("chest-stretch", "Chest stretch", "", emptyList(), emptyList(), "timed", stretch = true)
        // Held before the press on even days and between press and pushdown on odd days.
        val holds = (0 until 6).map { index ->
            val at = start + index * 5 * day + if (index % 2 == 0) minute else 8 * minute
            SetEntry("c$index", at, 0.0, null, 20.0 + index, false, false)
        }
        val workout = base.workouts.single().let { it.copy(exercises = it.exercises + Exercise("e4", stretch.id, holds.first().loggedAt, holds)) }
        val state = base.copy(exerciseClasses = classes + stretch, workouts = listOf(workout))

        val press = exerciseHistory(state, classes.first())
        assertEquals(emptyList<String>(), press.series.single().order)
        assertEquals(6, press.series.single().points.size)
        assertTrue(press.best.all { it.contextId == contextId(emptyList()) })
        assertEquals(listOf("Chest press"), exerciseHistory(state, classes[1]).series.single().order)
        val own = exerciseHistory(state, stretch)
        assertEquals(null, own.series.single().order)
        assertEquals(6, own.series.single().points.size)
        assertEquals(listOf(25.0), own.best.map { it.seconds })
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

    @Test
    fun estimatedMaxUsesMayhewUpToFifteenReps() {
        val press = listOf(
            SetEntry("a", start, 100.0, 15, null, false, false),
            SetEntry("b", start + day, 100.0, 16, null, false, false),
        )
        val state = State(classes, listOf(Workout("w", "Push", start, start, start + day, listOf(Exercise("e", "press", start, press)))), emptyList())

        val progress = exerciseHistory(state, classes.first())
        assertEquals("estimated-max", progress.metric)
        // 100 × 100 ÷ (52.2 + 41.9 × e^(−0.825)) ≈ 141.7 kg, where Epley would give 150; the 16-rep set is out of range.
        val points = progress.series.single().points
        assertEquals(1, points.size)
        assertEquals(141.7, points.single().value, .05)
        assertEquals(100.0, estimatedMax(100.0, 1), 0.0)
    }

    @Test
    fun pinchOnASinglePointKeepsTheWholeRange() {
        val full = 2.0 * day
        assertEquals(full, zoomedSpan(full, 4f, full, day.toDouble()), 0.0)
        assertEquals(3.0 * day, zoomedSpan(60.0 * day, 40f, 90.0 * day, day.toDouble()), 0.0)
    }

    @Test
    fun valueAxisLeavesRoomBelowAndAboveTheData() {
        // 85.5–94.6 kg used to snap to 85–95, putting both ends of the line on the plot's edges.
        val (low, high, step) = valueAxis(85.5, 94.6, "kg")
        assertEquals(2.5, step, 0.0)
        assertEquals(82.5, low, 1e-9)
        assertEquals(97.5, high, 1e-9)
        // Data already on a gridline still gets half a step of room; reps stay at or above zero.
        val (repLow, repHigh, repStep) = valueAxis(8.0, 12.0, "reps")
        assertTrue(8.0 - repLow >= repStep / 2 && repHigh - 12.0 >= repStep / 2)
        assertEquals(0.0, valueAxis(0.5, 3.0, "reps").first, 0.0)
    }
}
