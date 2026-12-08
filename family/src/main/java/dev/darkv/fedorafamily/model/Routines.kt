package dev.darkv.fedorafamily.model

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * A named day, such as School, Holiday or Sick day: what one day's settings are, made once for the family and put on
 * dates with a [Plan]. [apps] are its own app rules, which win over the kid's and the family's; with [only], every app
 * not in [apps] is blocked, except the always allowed ones. [breaks] and [learnFirst] are null to keep the kid's own.
 */
@Serializable
data class Routine(
    val id: String,
    val name: String,
    val emoji: String = "📅",
    val day: DayRule = DayRule(),
    val apps: Map<String, AppRule> = emptyMap(),
    val only: Boolean = false,
    val breaks: BreakRule? = null,
    val learnFirst: Int? = null,
) {
    val title get() = "$emoji $name"
}

/**
 * A routine on dates: from [from] to [to] (ISO dates, both included), for [kids] (empty is all kids). Either the
 * whole day ([start] -1), or a window from [start] to [end] minutes after midnight on each date, with its own screen
 * time. [made] tells newer plans from older ones.
 */
@Serializable
data class Plan(
    val id: String,
    val routine: String,
    val kids: List<String> = emptyList(),
    val from: String,
    val to: String = from,
    val start: Int = -1,
    val end: Int = -1,
    val made: Long = 0,
) {
    val whole get() = start < 0
    fun covers(date: LocalDate) = date.toString().let { it >= from && it <= to }
    fun isFor(kid: String) = kids.isEmpty() || kid in kids
}

/** The most plans the family keeps, and how long a plan stays after its last day. */
const val MAX_PLANS = 200
const val PLAN_KEEP_DAYS = 7L
/** How far ahead a kid's device gets its plans. */
const val PLAN_AHEAD_DAYS = 60L

/** Of the plans covering one moment, the one that wins: one made for the kid alone, then the newest. */
fun pickPlan(plans: List<Plan>): Plan? = plans.maxWithOrNull(compareBy<Plan>({ it.kids.isNotEmpty() }, { it.made }))

/** The routine on right now, the plan that put it on, and until when (epoch ms), for the kid and the parents to see. */
data class ActiveRoutine(val routine: Routine, val plan: Plan, val until: Long)

/**
 * The rules as they are at [nowMs], with the calendar applied: whole-day plans take the place of their dates' hours
 * and time (yesterday to five days ahead, so hours past midnight and the next opening come out right), a window plan
 * takes the place of the hours while it lasts, and the routine on brings its app rules, breaks and Learn first. The
 * result has no plans left, so applying it again changes nothing; [KidPolicy.window] names a window being counted.
 */
fun KidPolicy.active(nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): KidPolicy {
    if (resolved || plans.isEmpty()) return this
    val byId = routines.associateBy { it.id }
    val usable = plans.filter { it.routine in byId }
    val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zone)
    val date = now.toLocalDate()
    val dayPlans = (-1L..5L).associate { i -> date.plusDays(i).let { d -> d to pickPlan(usable.filter { it.whole && it.covers(d) }) } }
    val week = days.toMutableList()
    dayPlans.forEach { (d, p) -> if (p != null) week[dayIndex(d)] = byId.getValue(p.routine).day }
    val kd = kidDay(week, nowMs, zone)
    val minute = now.hour * 60 + now.minute
    val win = pickPlan(usable.filter { !it.whole && it.covers(date) && minute >= it.start && minute < it.end })
    val dayPlan = dayPlans[kd.date]
    var on: ActiveRoutine? = null
    if (win != null) {
        val r = byId.getValue(win.routine)
        // Inside the window its own hours count, on the day the minutes go by (the day before, past its midnight).
        val shift = if (kd.date == date) 0 else DAY_MIN
        week[dayIndex(kd.date)] = DayRule(maxOf(win.start, r.day.open) + shift, minOf(win.end, r.day.close) + shift, r.day.limitMin)
        on = ActiveRoutine(r, win, date.atStartOfDay(zone).plusMinutes(win.end.toLong()).toInstant().toEpochMilli())
    } else if (dayPlan != null) {
        val r = byId.getValue(dayPlan.routine)
        val last = LocalDate.parse(dayPlan.to)
        on = ActiveRoutine(r, dayPlan, last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
    }
    val r = on?.routine
    return copy(
        days = week,
        rules = when {
            r == null -> rules
            // Only these apps: the always allowed ones stay, everything else not listed is blocked.
            r.only -> rules.filterValues { it.mode == AppMode.ALWAYS } + r.apps
            else -> rules + r.apps
        },
        breaks = r?.breaks ?: breaks,
        learnFirst = r?.learnFirst ?: learnFirst,
        plans = emptyList(),
        resolved = true,
        window = win?.id.orEmpty(),
        on = on,
    )
}

/** The routines and plans a kid's device needs: its own plans from yesterday to [PLAN_AHEAD_DAYS] ahead. */
fun Family.plansFor(kid: Kid, today: LocalDate = LocalDate.now()): Pair<List<Routine>, List<Plan>> {
    val first = today.minusDays(1).toString()
    val last = today.plusDays(PLAN_AHEAD_DAYS).toString()
    val mine = plans.filter { it.isFor(kid.id) && it.to >= first && it.from <= last }
    val used = mine.map { it.routine }.toSet()
    return routines.filter { it.id in used } to mine
}

/** What a parent sees: the routine on for [kid] right now, if any. */
fun Family.routineNow(kid: Kid, nowMs: Long = System.currentTimeMillis()): ActiveRoutine? = policyFor(kid).active(nowMs).on
