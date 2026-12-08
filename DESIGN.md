---
name: SunSteel for Android
description: Native training log with dark steel surfaces and orange-red accents.
colors:
  ember-ground: "#141619"
  ember-surface: "#1C2024"
  ember-raised: "#282D33"
  ember-outline: "#707881"
  ember-divider: "#3A4047"
  ember-text: "#F8F1EC"
  ember-secondary: "#C6C7C9"
  ember-primary: "#E34F44"
  ember-on-primary: "#25110D"
  ember-accent: "#F0776C"
  ember-cardio: "#E9A84B"
  ember-shake: "#BCC4CC"
  oxide-ground: "#171313"
  oxide-surface: "#241B1A"
  oxide-raised: "#332322"
  oxide-outline: "#92695F"
  oxide-divider: "#4A3532"
  oxide-primary: "#FF796C"
  oxide-on-primary: "#280E0B"
  oxide-accent: "#FF796C"
  oxide-cardio: "#F0B866"
  oxide-shake: "#D9C0B8"
typography:
  title:
    fontFamily: "Barlow"
    fontWeight: 600
    fontSize: "28sp"
    letterSpacing: "-0.01em"
  heading:
    fontFamily: "Barlow"
    fontWeight: 600
    fontSize: "20sp"
  row:
    fontFamily: "Barlow"
    fontWeight: 500
    fontSize: "17sp"
  body:
    fontFamily: "Barlow"
    fontWeight: 400
    fontSize: "16sp"
  label:
    fontFamily: "Barlow"
    fontWeight: 400
    fontSize: "14sp"
    letterSpacing: "0.01em"
  caption:
    fontFamily: "Barlow"
    fontWeight: 400
    fontSize: "13sp"
    letterSpacing: "0.01em"
rounded:
  field: "8dp"
  button: "12dp"
  panel: "16dp"
components:
  primary-action:
    backgroundColor: "{colors.ember-primary}"
    textColor: "{colors.ember-on-primary}"
    rounded: "{rounded.button}"
    height: "48dp"
---

# Design System

## Overview

The training log gives workout creation and cardio logging immediate entry points. A solar dial frames the home banner, which holds only today's controls. Screens never restate what the app bar, the selected tab or the rows below already say. Ruled lists and one raised logging panel keep records and set values legible.

Mode: Operate. Logging is the most frequent task, with history, comparison, and form references lower in the hierarchy.

## Colors

Ember Steel pairs cool steel-gray surfaces with a warm red-orange action color. Red Oxide uses red-brown surfaces and a coral action color. The XML themes mirror each palette so system dialogs, pickers and menus match.

- `outline` bounds inputs and outlined controls and reaches at least 3:1 against ground, surface and raised fills.
- `divider` separates list rows and stays quiet.
- `accent` is the action hue tuned for small text: quiet text buttons, the Best tag, and the current-exercise dot.
- Selected states use the primary color at 20% opacity with a primary outline.

Chart series use distinct colors and distinct marker shapes (circle, square, triangle, diamond), so lines stay distinguishable without color. The consistency calendar uses the primary red-orange for workout days and a solar amber (`cardio`) for cardio days, each in three steps toward full strength. The amber is much lighter than the red, so the two also differ in brightness, not only hue. Protein shake days get an outline in the palette's own light neutral (`shake`): the steel of the brand mark in Ember Steel, a pale rose steel in Red Oxide. The outline adds no new hue. A hairline of the panel color runs just inside each ring, so it stays legible against the red and amber fills, and it sits inside the square while the coral (`accent`) today ring sits outside, so the two never merge. Today's ring is coral rather than a light neutral so it never reads as a shake ring.

## Typography

Barlow, a grotesk based on California highway signage, carries every role except the consistency calendar's weekday names, which use the system monospace at 9 sp so the seven short names form an even column. Barlow is bundled in three weights: 400 for body, 500 for row titles, labels and chips, and 600 for headings and buttons. Text, inputs and chart labels use tabular figures so weights and reps line up. There are six roles, all in sp so they follow the system font size: title 28 for root screens, heading 20 for app-bar titles and sections, row 17, body 16, label 14, caption 13. Small roles get +0.01em tracking for legibility on dark surfaces. Secondary screens carry their title in the app bar, and the content does not repeat it.

## Layout

The top app bar shows the brand on root screens and the screen title, with an optional subtitle, on secondary screens. The progress graph sits in the bar as an icon. Infrequent actions live in the bar's overflow menu: New workout, Export history, Appearance and Check for updates on root screens, and edit, rename and delete on workout, exercise, metric folder and metric screens. There are three destinations, Metrics, Workouts and Cardio, in that order; the app opens on Workouts. Compact widths use a bottom navigation bar with icon, label and active indicator. Widths at and above 600 dp use an 88 dp navigation rail, and the set inputs sit side by side. System and keyboard insets keep the controls visible. Back returns to the previous scroll position, and screens enter with a short slide in the direction of travel.

## Components

- **Exercise page:** one page per exercise in a workout. It holds the logging panel, today's sets, personal bests, a history of every earlier day in any workout (each day dated, with its exercise order), muscles and form notes. A workout is revisited on each training day, so "today" and order context are scoped to the calendar day. There is no separate page for a past day.
- **Logging panel:** the only raised surface on the exercise page and the only place sets are entered. It shows the set number for today, the last session's sets, and the record to beat at the entered weight in the current exercise order. Below that are the weight and reps steppers (−/+ buttons around the field), the Easy set and Lost form chips, and Add set. The steppers start from the most recent set logged for that exercise in any workout. The keyboard's Done key also adds the set.
- **Daily controls:** the whole home banner. On the left is a shake stepper in one outlined container: − (disabled at zero), the shaker icon with today's count badge over a small "Shakes" caption, and +. On the right is the weight tile, the scale icon over a caption that reads "Weight" in muted text until today is logged, then today's weight in full text. The weight tile opens the Body weight page. The count badge is drawn like today's calendar square: plain for none, then the one- and two-shake outlines. Adding a shake plays a confirm haptic and a short overshoot pop on the badge. Removing one plays a light tap. Neither shows a message, because the badge and calendar change in place; TalkBack announces the new count. Both tiles wrap their content over a shared 64 dp minimum, so large text grows them instead of clipping. With no workouts yet, New workout appears under the controls.
- **Body weight page:** a logging panel for one day: today, or an earlier day chosen with Change day. It shows that day's weight or the last weigh-in, a weight stepper (0.1 kg steps) that starts from the latest weigh-in, and Log weight, which reads Update weight when the day already has one. Below the panel are a Trend chart, without a legend or data rows, and a dated History with the change since the previous weigh-in. One weight per day; logging a day again replaces it. A history row's Edit loads that day into the panel.
- **Metrics:** ruled lists of folders, then of a folder's metrics, both in the user's order, moved by press-and-hold drag like workouts. New folders and metrics go to the bottom, created from a quiet action under the list; an empty list makes it the primary button instead. A metric row reads the latest value, its date and the change since the value before ("112 mg/dL · 12 Nov · −9 since 3 Aug"). Changes are never coloured, because lower is better for some metrics and worse for others. The metric page mirrors the Body weight page with a Value stepper in the metric's unit, steps of 1, or 0.1 once a value has decimals. The unit is a dropdown (No unit, common units, Custom); Custom reveals a free-text unit field.
- **Read-only records:** set rows, history days and cardio sessions are read-only. Each row's overflow button holds Edit and Delete. Tapping a personal best, or "Show sets" on a graph point, scrolls to that day's entry and highlights it briefly.
- **Exercise order:** drawn as a sequence of the preceding exercises joined by arrows and ending in an accent dot for the current exercise. TalkBack reads it as "After A, then B". Chains longer than three steps keep the last three.
- **Consistency calendar:** the first panel on the Workouts tab, with no heading, legend or count; month labels and weekday names are the only text. A fixed column on the left names every weekday in a small monospace. It covers the past year and opens on the current month, scrolling back. Each month is its own block of week columns with a 10 dp gap between blocks, which is the only month separator; there are no rules. Every day is a rounded square: red-orange for workouts, amber for cardio, split on the diagonal for both. Shade strength follows sets logged or cardio minutes, and today carries a thin 1.5 dp coral (`accent`) ring outside the square. Shake days carry an outline on the square's inside edge: 2 dp at full strength for two or more shakes, and a thinner, dimmer 1.1 dp ring for one shake. A 0.8 dp hairline in the panel color sits just inside either ring. Days without a shake have none. Rings sit inside the square, so they never touch on consecutive days. Tapping a day opens its workout, highlights the session in the cardio list or the weigh-in on the Body weight page, or opens a dialog to correct the shake count. Several entries on a day open a short list. A day with nothing logged opens a list offering Log protein shakes and Log body weight for that day. Every day is a TalkBack virtual view.
- **Form photos:** seeded exercises carry start and end position photos in `assets/images/form`, shown in the Form section under the user's own notes.
- **Progress chart:** tap a point for a callout with its set and a link back to the matching history entry or cardio session. Graphs never open an edit form. Pinch zooms the time axis, drag pans, and double-tap resets. Range buttons (1M, 3M, 1Y, All) appear when the history is long enough. The info button explains the metric and formula. Chart data rows lead with the set as performed, show the derived value second, and select their point on the chart when tapped. Each point is a TalkBack virtual view. The pace axis is flipped so faster is higher.
- **Chart axes:** a light hairline grid (the `divider` color) on both axes, under 12 sp Barlow tabular numbers in `secondary`. The value axis steps in 1, 2, 2.5 or 5 × 10ⁿ, sized from the data for about four steps, with every label at the step's precision ("112.5", "115.0"); times step in whole seconds or minutes, and counts never step below 1. Its ends snap to gridlines at least half a step beyond the lowest and highest values, so no point sits on the base line or the top edge; non-negative data never shows below 0. A single value or a flat line sits mid-plot in a band around it. The value axis' base line is a stronger rule, halfway to `outline`. Dates fall on whole days, week starts, month starts or years, the finest step whose labels fit; month ticks name the year on January. The selected point's guide uses `outline`, so it stands apart from the grid.
- **Updates:** Check for updates reads the newest GitHub release, says so in the message bar when the app is current, and otherwise opens a dialog with the version, size and the release's "What's new" as plain text. Download and install shows a progress dialog with megabytes done and a Cancel button, then Android's own install prompt. The one-time install permission is explained in a dialog that opens system settings; returning with it granted starts the download.
- **Feedback:** validation errors appear under their field with an error outline and move focus there. Success messages fade after a few seconds. Other errors stay in the bottom bar until dismissed.
- **Export history:** the overflow item opens the system file picker to save a zip. The zip holds `sunsteel.json`, a full backup in the storage format, plus `sets.csv`, `cardio.csv`, `daily.csv` and `metrics.csv` for spreadsheets. It is written off the main thread, and the message bar names the saved file.
- **Forms:** editor drafts survive rotation, theme changes and process death. Leaving an edited form asks before discarding. Android system dialogs handle constrained selections and deletion confirmation.
