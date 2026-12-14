package com.sunsteel.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class FirstRunTest {
    private val routines = listOf(
        Routine("push", "SV Push", listOf("bench", "chest-stretch")),
        Routine("shoulders", "SV shoulders", listOf("wall-angels", "raise")),
        Routine("legs", "SV legs", listOf("lunge-stretch", "pancake-stretch", "squat", "press", "figure-four-stretch")),
    )

    private fun exercise(id: String, vararg loggedAt: Long) =
        Exercise("i-$id", id, loggedAt.minOrNull(), loggedAt.mapIndexed { index, at -> SetEntry("s-$id-$index", at, 0.0, null, 30.0, false, false) })

    private fun workout(id: String, name: String, vararg exercises: Exercise) =
        Workout(id, name, 1L, null, null, exercises.toList()).withBounds()

    private fun names(state: State, workout: String) =
        state.workouts.single { it.name == workout }.exercises.map { it.exerciseId }

    @Test
    fun stretchesMoveIntoTheirRoutinePositionsWithLoggedSets() {
        val legacy = State(emptyList(), listOf(
            workout("p", "SV Push", exercise("bench", 100)),
            workout("s", "Stretches", exercise("pancake-stretch", 900), exercise("figure-four-stretch"),
                exercise("lunge-stretch"), exercise("chest-stretch"), exercise("wall-angels")),
            workout("h", "SV shoulders", exercise("raise")),
            workout("l", "SV legs", exercise("squat", 200), exercise("press")),
        ), emptyList())

        val placed = FirstRun.placeStretches(legacy, routines)

        assertEquals(listOf("SV Push", "SV shoulders", "SV legs"), placed.workouts.map { it.name })
        assertEquals(listOf("bench", "chest-stretch"), names(placed, "SV Push"))
        assertEquals(listOf("wall-angels", "raise"), names(placed, "SV shoulders"))
        assertEquals(listOf("lunge-stretch", "pancake-stretch", "squat", "press", "figure-four-stretch"), names(placed, "SV legs"))
        val legs = placed.workouts.single { it.name == "SV legs" }
        assertEquals(900L, legs.exercises.single { it.exerciseId == "pancake-stretch" }.sets.single().loggedAt)
        assertEquals(200L to 900L, legs.startAt to legs.endAt)
    }

    @Test
    fun stretchesWithoutAFreeTargetStayInTheStretchesWorkout() {
        val legacy = State(emptyList(), listOf(
            workout("p", "SV Push", exercise("bench"), exercise("chest-stretch")),
            workout("s", "Stretches", exercise("chest-stretch", 500), exercise("wall-angels"), exercise("lunge-stretch")),
            workout("l", "SV legs", exercise("squat")),
        ), emptyList())

        val placed = FirstRun.placeStretches(legacy, routines)

        assertEquals(listOf("bench", "chest-stretch"), names(placed, "SV Push"))
        assertEquals(listOf("lunge-stretch", "squat"), names(placed, "SV legs"))
        val stretches = placed.workouts.single { it.name == "Stretches" }
        assertEquals(listOf("chest-stretch", "wall-angels"), stretches.exercises.map { it.exerciseId })
        assertEquals(500L, stretches.startAt)
    }

    @Test
    fun seededStretchesAreMarkedWithoutTouchingTheLiftersEdits() {
        val seed = listOf(
            ExerciseClass("chest-stretch", "Chest stretch", "", emptyList(), emptyList(), "timed", stretch = true),
            ExerciseClass("bench", "Bench press", "", emptyList(), emptyList(), "counted"),
        )
        val stored = State(listOf(
            ExerciseClass("chest-stretch", "Doorway stretch", "Elbow at shoulder height", emptyList(), listOf("chest"), "timed"),
            ExerciseClass("bench", "Bench press", "", emptyList(), emptyList(), "counted"),
            ExerciseClass("my-move", "My move", "", emptyList(), emptyList(), "counted"),
        ), emptyList(), emptyList())

        val marked = FirstRun.markStretches(stored, seed)

        assertEquals(listOf(true, false, false), marked.exerciseClasses.map { it.stretch })
        assertEquals(stored.exerciseClasses.first().copy(stretch = true), marked.exerciseClasses.first())
    }

    @Test
    fun installsWithoutAStretchesWorkoutAreUnchanged() {
        val current = State(emptyList(), listOf(workout("l", "SV legs", exercise("squat"))), emptyList())

        assertSame(current, FirstRun.placeStretches(current, routines))
    }
}
