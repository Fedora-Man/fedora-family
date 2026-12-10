package dev.darkv.fedorafamily.model

import kotlinx.serialization.Serializable

/**
 * One change to the family, made on one parent's device. [by] is that device and [seq] counts its changes.
 * [at] is a clock that never goes back on a device and is always ahead of every change the device has seen,
 * so ordering by it puts a change after everything its maker knew about.
 */
@Serializable
data class Op(val by: String, val seq: Long, val at: Long, val day: String, val who: String, val m: Mutation) {
    val id get() = "$by.$seq"
}

/**
 * The family as a starting point plus the changes since. Both parents' devices keep one. Applying the same changes
 * in the same order gives the same family, so two devices that have the same changes agree.
 */
@Serializable
data class OpLog(
    val base: Family = Family(),
    /** How many changes from each device are in [base]. */
    val baseVV: Map<String, Long> = emptyMap(),
    val ops: List<Op> = emptyList(),
    val clock: Long = 0,
    /** What each of the family's other copies last said it has, directly or passed on by another copy. */
    val marks: Map<String, Mark> = emptyMap(),
)

/** How many changes from each device a copy has, and its clock: its own later changes all come after [clock]. */
@Serializable
data class Mark(val vv: Map<String, Long> = emptyMap(), val clock: Long = 0)

private val order = compareBy<Op>({ it.at }, { it.by }, { it.seq })

/** Ids that come out the same on every device that applies this change. */
fun Family.applyOp(op: Op): Family {
    // A phone registers only itself for wake-ups.
    if (op.m is Mutation.SetPush && op.m.id != op.by) return this
    var n = 0
    val admin = op.by == adminId || (op.m.homeMay && home != null && op.by == home.id)
    return apply(op.m, admin, op.who, op.at, op.day, { "${op.id}.${n++}" })
}

/** One device's copy. Not thread safe: the hub calls it under its own lock. */
class Replica(log: OpLog) {
    var log = log
        private set
    var state: Family = fold(log)
        private set

    /** How many changes from each device this copy has. */
    val vv: Map<String, Long>
        get() {
            val v = log.baseVV.toMutableMap()
            for (op in log.ops) if (op.seq > (v[op.by] ?: 0)) v[op.by] = op.seq
            return v
        }

    private fun fold(l: OpLog) = l.ops.sortedWith(order).fold(l.base) { f, op -> f.applyOp(op) }

    /** Makes a change on this device. */
    fun local(self: String, who: String, m: Mutation, now: Long, day: String): Op {
        val at = maxOf(now, log.clock + 1)
        val op = Op(self, (vv[self] ?: 0) + 1, at, day, who, m)
        log = log.copy(ops = log.ops + op, clock = at)
        // Later than everything known, so it goes on top.
        state = state.applyOp(op)
        return op
    }

    /** The other device's clock: from now on, changes made here sort after everything it has made. */
    fun seen(clock: Long) {
        if (clock > log.clock) log = log.copy(clock = clock)
    }

    /** Takes in the other device's changes. Returns the ones that were new here. */
    fun merge(ops: List<Op>): List<Op> {
        val v = vv.toMutableMap()
        val fresh = mutableListOf<Op>()
        // In order and without gaps for each device, so the counts keep meaning "everything up to".
        for (op in ops.sortedWith(compareBy({ it.by }, { it.seq }))) {
            if (op.seq == (v[op.by] ?: 0) + 1) { fresh += op; v[op.by] = op.seq }
        }
        if (fresh.isEmpty()) return fresh
        log = log.copy(ops = log.ops + fresh, clock = maxOf(log.clock, fresh.maxOf { it.at }))
        state = fold(log)
        return fresh
    }

    /** The changes a device with [peer] counts lacks, or null when some of them are only in [OpLog.base] by now. */
    fun missing(peer: Map<String, Long>): List<Op>? {
        if (log.baseVV.any { (by, n) -> (peer[by] ?: 0) < n }) return null
        return log.ops.filter { it.seq > (peer[it.by] ?: 0) }.sortedWith(order)
    }

    val mark get() = Mark(vv, log.clock)

    /** What the copy on device [id] has, as it said. Counts and clocks only go forward, so the larger of each is kept. */
    fun note(id: String, m: Mark) {
        val old = log.marks[id] ?: Mark()
        val vv = (old.vv.keys + m.vv.keys).associateWith { maxOf(old.vv[it] ?: 0, m.vv[it] ?: 0) }
        val new = Mark(vv, maxOf(old.clock, m.clock))
        if (new != old) log = log.copy(marks = log.marks + (id to new))
    }

    /**
     * Folds what every copy on [others] has into the starting point. A copy that hasn't said anything yet holds it
     * all back, so no copy ever misses a change that only exists in someone's starting point.
     */
    fun compactFor(others: Collection<String>) {
        if (others.isEmpty()) return compact(null, 0)
        val ms = others.map { log.marks[it] ?: Mark() }
        val floor = (vv.keys + ms.flatMap { it.vv.keys }).associateWith { k -> ms.minOf { it.vv[k] ?: 0 } }
        compact(floor, ms.minOf { it.clock })
    }

    /** Starts over from another device's family, for a device that has just joined. */
    fun adopt(family: Family, vv: Map<String, Long>, clock: Long) {
        log = OpLog(family, vv, emptyList(), maxOf(clock, log.clock))
        state = family
    }

    /**
     * Folds the changes whose place in the order can't change any more into [OpLog.base]. With no other device,
     * that is all of them. Otherwise it is the ones from before [peerClock] that the other device has (per [peer]),
     * once this device has everything the other one had.
     */
    fun compact(peer: Map<String, Long>?, peerClock: Long) {
        val limit = if (peer == null) Long.MAX_VALUE else {
            val v = vv
            if (peer.any { (by, n) -> (v[by] ?: 0) < n }) return
            val firstUnsent = log.ops.filter { it.seq > (peer[it.by] ?: 0) }.minOfOrNull { it.at } ?: Long.MAX_VALUE
            minOf(peerClock, firstUnsent - 1)
        }
        val (done, keep) = log.ops.sortedWith(order).partition { it.at <= limit }
        if (done.isEmpty()) return
        val vv = log.baseVV.toMutableMap()
        for (op in done) if (op.seq > (vv[op.by] ?: 0)) vv[op.by] = op.seq
        log = log.copy(base = done.fold(log.base) { f, op -> f.applyOp(op) }, baseVV = vv, ops = keep)
    }
}
