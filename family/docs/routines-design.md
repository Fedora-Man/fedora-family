# Routines, calendar and hours past midnight: design

The design for Draft 5's 3.1 (routines and calendar overrides) and Draft 6's downtime past midnight, written before any
code. Agreed choices: a window keeps its own screen time, a routine is one day's settings, a clash goes to the kid's
own plan and then the newest, and the work ships in two releases: **0.20.0** hours past midnight (done), **0.21.0**
routines and the calendar (done, except as noted below).

Not in 0.21.0: the parents' log doesn't yet say when a plan started and ended, and a routine's breaks and Learn first
can't be set in Family Parents yet (the model has them; a routine keeps the kid's own). Routines and the calendar
share one page, **Routines and calendar**, rather than two.

Before this, a kid's day came from one place: the weekday's `DayRule` (open, close, daily limit), chosen by
`evaluate()` in `model/Rules.kt` from the device's date, with `DayState` counting the day under the date's key.

## 1. Hours past midnight

**Stored as:** `DayRule.close` may go past 24:00, up to 36:00 (noon the next day). Tuesday `open 07:00, close 24:30`
is "opens Tuesday 07:00, locks Wednesday 00:30". Nothing else in `DayRule` changes, so old rules mean the same.

**Whose day it is.** Each day still starts at midnight, except that a window still open from the day before keeps
counting as that day until it closes. In the example, Wednesday 00:15 is still Tuesday: Tuesday's limit, Tuesday's
apps' limits and Tuesday's bonus apply, and the time used counts towards Tuesday. Wednesday's count starts at 00:30.
In code, one function, `kidDay(now)`, gives the day the rules and the count go by, and `evaluate()`, `applyGrants()`,
the app limits and the Today tab all use it instead of the date.

**Overlaps aren't allowed.** If Tuesday locks after Wednesday opens (Tuesday to 08:00, Wednesday from 07:00), the
editor refuses and says why. This also catches a change to Wednesday that would overlap Tuesday.

**In the editor (Family Parents):**
- Each day reads **Opens Tue 07:00 → Locks Wed 00:30**, and under it **Open 17 h 30 min · locked until Wed 07:00
  (6 h 30 min)**. That second part is the downtime, worked out from the next day's opening.
- A **Same day / Next day** choice sits by the lock time and is always visible:
  - When the lock time is later than the opening time, it can be either: Same day by default, and Next day if picked.
    This is the PM-to-PM case: opens 13:00, locks 23:00 Tuesday, or 23:00 Wednesday.
  - When the lock time is earlier, only Next day is possible.
  - When both times are the same, the parent picks **Closed all day** or **Open 24 hours**.
- Nothing is saved until the parent taps **Save**, after reading these lines.

## 2. Routines

A **routine** is a named day: what one day's settings are, under a name, for the family. Examples: 🏫 School,
🏖️ Holiday, 🤒 Sick day, ✈️ Trip.

- **What it holds:**
  - the same settings a day has: hours (also past midnight), daily time, breaks and Learn first;
  - **its own app rules**, where they differ from the kid's usual ones (for example Learn apps only, YouTube blocked);
  - optionally **only these apps**: every app not listed is blocked while the routine is on.
- **Belongs to the family:** a routine is made once and used for any kid.
- **The usual week stays as it is:** the weekday settings under Time are the default routine and need no change.
- **App rules while a routine is on:** the routine's rule wins, then the kid's own rule, then the rule for all kids.
  Always allowed apps stay usable unless the routine blocks them by name.

## 3. Calendar

A parent puts a routine on dates: a **plan**.

- **Who:** all kids, or chosen kids.
- **When:**
  - one date, or a range from one date to another (a holiday week);
  - for each date either **the whole day**, or **from a time to a time** (a window).
- **Example:** Sick day for Sara on Tuesday from 08:00 to 14:00, with 1 hour of screen time.

**Which rule wins, from the strongest:**
1. **Lock now** and **Open outside its hours**, as today.
2. A place rule, which comes later with locations.
3. A window plan, while inside its window.
4. A whole-day plan.
5. The usual week.

When two plans of the same kind cover the same moment, the plan made for that kid alone wins over one for all kids,
and otherwise the newer plan wins. The calendar marks such a clash when it is saved.

**A window's screen time is its own.** The example's 1 hour is for 08:00 to 14:00. Before and after the window, the
usual day applies, with its own daily time. Time used in the window doesn't count towards it.

## 4. On the kid's device

- **What the device gets:** its policy carries the routines that are used, and its own plans from yesterday to 60
  days ahead. The device works out the day itself, so routines and plans switch on and off offline too, by the clock
  from 0.19.0.
- **What the kid sees:**
  - The home screen and the lock screen name the routine, for example **🏫 School rules** or **🤒 Sick day until
    14:00**.
  - The time left is the window's while inside one.
- **The parents' log** shows when a plan started and ended for each kid.

## 5. In Family Parents

- **Routines:** a new page under **Rules for all kids**, with the list of routines. Editing one gives the day editor
  of section 1, the routine's app rules, and **Only these apps**.
- **Calendar:** a new page next to it, with the plans from today onwards and **Add**: routine, kids, dates, and the
  whole day or a time window. Past plans drop out after a week.
- **The kid's Today tab** says which routine is on, and until when.

## 6. Compatibility

- **Kids' devices before 0.20.0** don't know routines: they skip the new parts of the policy and keep following the
  usual week. With a lock time past midnight they lock at midnight instead, because their next day starts then;
  only their countdown before midnight reads too long.
- **Hubs and the parents' phones** must be updated together, as for 0.18.0 and 0.19.0.

## 7. Tests

Unit tests in `FamilyTest.kt`:
- `kidDay()` around midnight, and both sides of a window that crosses midnight;
- refusing overlaps;
- the order of which rule wins;
- a window's own screen time;
- app rules while a routine is on, including Only these apps;
- clashing plans;
- a policy for a kid's device before 0.20.0.

Then on the emulators: a sick-day window, a holiday week, and a Tuesday open until 00:30.
