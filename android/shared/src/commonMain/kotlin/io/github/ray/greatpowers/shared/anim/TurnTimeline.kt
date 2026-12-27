package io.github.ray.greatpowers.shared.anim

import androidx.compose.ui.geometry.Offset
import io.github.ray.greatpowers.shared.model.DislodgedDto
import io.github.ray.greatpowers.shared.model.PhaseReportDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import kotlin.math.PI
import kotlin.math.sin

/**
 * One drawn unit during a turn animation. [at] is in map pixels. [origin] is the province
 * the token had when the animation started (or `build:<province>` for a new build), so a
 * test can follow one piece across segments. [sliding] is true while the dislodge step moves
 * the token from its province to its pink disc: it still has [province] but has lost it, and
 * [dislodged] turns true only when it arrives.
 *
 * [shift] is the fraction of the screen-sized dislodged offset the draw layer adds along the
 * province's dislodged direction: 1 for a parked disc, 0→1 while it slides out, 1→0 while it
 * retreats to a new province. The timeline stores [at] without the offset (zoom-independent,
 * so its cached boards stay valid through a pinch); the draw layer scales the offset by the
 * live zoom and by [shift], so the disc keeps its screen place mid-pinch and glides instead of
 * teleporting. A timeline built with a shifted `dislodgedAt` bakes the offset into [at] and
 * leaves [shift] at 0 (the draw layer adds nothing).
 */
data class AnimToken(
    val origin: String,
    val province: String,
    val nation: String,
    val type: String,
    val at: Offset,
    val alpha: Float,
    val dislodged: Boolean,
    val sliding: Boolean = false,
    val shift: Float = 0f,
)

/** A bump marker at a province's unit anchor. [alpha] is 0 when the marker is hidden. */
data class AnimBump(val province: String, val alpha: Float)

/**
 * A supply-centre colour wipe. [progress] 0 is the old colour, 1 is the new colour.
 * An empty [fromNation] or [toNation] means unowned.
 */
data class AnimWipe(
    val province: String,
    val fromNation: String,
    val toNation: String,
    val progress: Float,
)

/**
 * The picture at one moment. [reportIndex] is the PhaseReport being played, or -1 when the
 * timeline has finished. [segment] names the step inside that report.
 */
data class AnimSample(
    val tokens: List<AnimToken>,
    val bumps: List<AnimBump>,
    val wipes: List<AnimWipe>,
    val reportIndex: Int,
    val segment: String,
    val timeMs: Int,
    val done: Boolean,
)

private enum class StepKind { Motion, Dislodge, Fade, Retreat, Disband, Wipe, Build }

private data class Step(val reportIndex: Int, val kind: StepKind, val startMs: Int, val durationMs: Int) {
    val endMs: Int get() = startMs + durationMs
}

private data class Tok(
    val origin: String,
    val province: String,
    val nation: String,
    val type: String,
    val at: Offset,
    val alpha: Float,
    val dislodged: Boolean,
    val sliding: Boolean = false,
    val shift: Float = 0f,
)

/**
 * The turn animation built only from [reports] (architecture §8). Reports play in order.
 * Inside one report the steps also play in order, so a frame never mixes two reports:
 * moves, bounces and the dislodge shake together; then the move to the dislodged anchor;
 * then the fade-out of a unit with no retreat; then retreats; then other disbands;
 * then the supply-centre wipe; then builds.
 *
 * [unitAt] and [dislodgedAt] are map-pixel positions. [dislodgedAt] is where the map draws
 * a dislodged token (beside the attacker), not a second copy of the unit anchor.
 */
class TurnTimeline(
    val reports: List<PhaseReportDto>,
    startUnits: List<UnitDto>,
    startDislodged: List<DislodgedDto>,
    private val unitAt: (String) -> Offset?,
    private val dislodgedAt: (String) -> Offset?,
) {
    private val plan: List<Step> = buildPlan(reports)
    val durationMs: Int = plan.lastOrNull()?.endMs ?: 0
    private val start: List<Tok> = startTokens(startUnits, startDislodged)

    /** Boards settled after each step; animation frames sample the same boards repeatedly. */
    private val settledBoards = HashMap<Int, Board>()

    /** Move paths per report index; the anchors behind them never change while playing. */
    private val movePaths = HashMap<Int, List<List<Offset>?>>()

    /** Source token index per move of a report, resolved once against the step-start board. */
    private val moveSources = HashMap<Int, List<Int?>>()

    fun sample(timeMs: Int): AnimSample {
        val t = timeMs.coerceAtLeast(0)
        if (plan.isEmpty() || t >= durationMs) {
            val end = boardAfter(plan.size)
            return AnimSample(end.tokens.map { it.drawn() }, emptyList(), end.wipes, -1, "done", durationMs, done = true)
        }
        val index = plan.indexOfFirst { t < it.endMs }.let { if (it < 0) plan.lastIndex else it }
        val step = plan[index]
        val before = boardAfter(index)
        val p = ((t - step.startMs).toFloat() / step.durationMs).coerceIn(0f, 1f)
        val posed = pose(before, step, p)
        return AnimSample(
            posed.tokens.map { it.drawn() },
            posed.bumps,
            posed.wipes,
            step.reportIndex,
            step.kind.name.lowercase(),
            t,
            done = false,
        )
    }

    /** The board after the first [count] steps have finished. Pure in [count]; cached per frame. */
    private fun boardAfter(count: Int): Board =
        settledBoards.getOrPut(count) {
            var board = Board(start, emptyList())
            for (i in 0 until count) {
                val step = plan[i]
                board = pose(board, step, 1f).settled()
            }
            board
        }

    private fun pose(board: Board, step: Step, p: Float): Posed {
        val report = reports[step.reportIndex]
        val tokens = board.tokens.map { it.copy() }.toMutableList()
        var bumps = emptyList<AnimBump>()
        var wipes = board.wipes
        when (step.kind) {
            StepKind.Motion -> {
                bumps = bounce(tokens, report, p)
                moves(tokens, step, report, p)
                shake(tokens, report, p)
            }
            StepKind.Dislodge -> slideDislodged(tokens, report, p)
            StepKind.Fade -> fade(tokens, report.disbanded.map { it.province }, dislodgedOnly = true, p)
            StepKind.Retreat -> retreat(tokens, report, p)
            // A Retreat phase disbands dislodged units; the attacker in the same province stays.
            StepKind.Disband -> fade(tokens, report.disbanded.map { it.province }, dislodgedOnly = report.phase.type == "Retreat", p)
            StepKind.Wipe -> wipes = wipe(board.wipes, report, p)
            StepKind.Build -> build(tokens, report, p)
        }
        return Posed(tokens, bumps, wipes)
    }

    private fun moves(tokens: MutableList<Tok>, step: Step, report: PhaseReportDto, p: Float) {
        val stuck = report.dislodged.map { base(it.province) }.toSet()
        val bounced = report.orders.mapNotNull { o ->
            if (o.result != "bounce") null else o.order.getOrNull(0)?.let(::base)
        }.toSet()
        // Anchors never change, so every move of a report resolves to one fixed path.
        val paths = movePaths.getOrPut(step.reportIndex) {
            report.moves.map { move -> pathOf(move.from, move.via.orEmpty(), move.to) }
        }
        // Simultaneous moves resolve their sources once, against the untouched step-start
        // board: ber→kie followed by kie→den must give the second mover the original kie
        // Fleet, not the ber Army that just arrived there. Bounce() runs before this and
        // only shifts `at`, so the provinces in [tokens] are still the step-start board.
        val sources = moveSources.getOrPut(step.reportIndex) {
            val start = tokens.toList()
            report.moves.map { move ->
                if (base(move.from) in stuck || base(move.from) in bounced) null
                else indexAt(start, move.from)
            }
        }
        for ((index, move) in report.moves.withIndex()) {
            val i = sources[index] ?: continue
            val path = paths[index] ?: continue
            val at = along(path, p)
            val arrived = p >= 1f
            tokens[i] = tokens[i].copy(
                province = if (arrived) move.to else tokens[i].province,
                at = at,
            )
        }
    }

    private fun bounce(tokens: MutableList<Tok>, report: PhaseReportDto, p: Float): List<AnimBump> {
        val travel = if (p < 0.5f) p / 0.5f else (1f - p) / 0.5f
        val marker = if (travel > 0.08f) 1f else 0f
        val seen = LinkedHashMap<String, Float>()
        for (order in report.orders) {
            if (order.result != "bounce") continue
            val src = order.order.getOrNull(0) ?: continue
            val dest = order.order.getOrNull(2) ?: continue
            // In a Retreat phase the bouncing unit is the dislodged one, which leaves from its disc.
            val retreating = report.phase.type == "Retreat"
            val i = (if (retreating) dislodgedIndexAt(tokens, src) else indexAt(tokens, src)) ?: continue
            val from = if (retreating) tokens[i].at else unitAt(src) ?: tokens[i].at
            val to = unitAt(dest) ?: continue
            val mid = lerp(from, to, 0.5f)
            tokens[i] = tokens[i].copy(at = lerp(from, mid, travel))
            val key = base(dest)
            seen[key] = maxOf(seen[key] ?: 0f, marker)
        }
        // A bounce entry with no matching order still shows its marker (the orders carry the units).
        for (b in report.bounces) if (base(b.province) !in seen && marker > 0f) seen[base(b.province)] = marker
        return seen.map { (province, alpha) -> AnimBump(province, alpha) }
    }

    private fun shake(tokens: MutableList<Tok>, report: PhaseReportDto, p: Float) {
        val amp = SHAKE_MAP_PX
        val dx = (sin(p * 2.0 * PI * SHAKE_CYCLES) * amp).toFloat()
        for (d in report.dislodged) {
            val i = indexAt(tokens, d.province, nation = d.nation) ?: continue
            val home = unitAt(d.province) ?: tokens[i].at
            tokens[i] = tokens[i].copy(at = home + Offset(dx, 0f))
        }
    }

    private fun slideDislodged(tokens: MutableList<Tok>, report: PhaseReportDto, p: Float) {
        for (d in report.dislodged) {
            val i = indexAt(tokens, d.province, nation = d.nation) ?: continue
            val from = unitAt(d.province) ?: tokens[i].at
            val to = dislodgedAt(d.province) ?: from
            val arrived = p >= 1f
            // When the disc place is the anchor itself, the draw layer applies the offset: glide
            // it out by lerping the shift fraction 0→1 (a baked disc place lerps [at] instead).
            val shift = if (to == from) p else tokens[i].shift
            tokens[i] = tokens[i].copy(at = lerp(from, to, p), dislodged = arrived || tokens[i].dislodged, sliding = !arrived, shift = shift)
        }
    }

    /** [dislodgedOnly] fades the dislodged token (a force-disband). Otherwise it fades the standing token. */
    private fun fade(tokens: MutableList<Tok>, provinces: List<String>, dislodgedOnly: Boolean, p: Float) {
        val gone = p >= 1f
        for (province in provinces) {
            val i = tokens.indexOfFirst {
                base(it.province) == base(province) && it.dislodged == dislodgedOnly
            }
            if (i < 0) continue
            tokens[i] = tokens[i].copy(alpha = if (gone) 0f else 1f - p)
        }
    }

    private fun retreat(tokens: MutableList<Tok>, report: PhaseReportDto, p: Float) {
        for (r in report.retreats) {
            val i = tokens.indexOfFirst { it.dislodged && base(it.province) == base(r.from) }
            if (i < 0) continue
            val from = tokens[i].at
            val to = unitAt(r.to) ?: from
            val arrived = p >= 1f
            tokens[i] = tokens[i].copy(
                province = if (arrived) r.to else tokens[i].province,
                at = lerp(from, to, p),
                dislodged = !arrived,
                // Fade the live offset out as the disc glides to its new province, so it arrives
                // exactly on the anchor with no snap (a baked offset is already in [at]).
                shift = tokens[i].shift * (1f - p),
            )
        }
    }

    private fun wipe(done: List<AnimWipe>, report: PhaseReportDto, p: Float): List<AnimWipe> {
        val live = report.scChanges.map { AnimWipe(base(it.province), it.from, it.to, p) }
        return done + live
    }

    private fun build(tokens: MutableList<Tok>, report: PhaseReportDto, p: Float) {
        for (u in report.built) {
            val origin = "build:${u.province}"
            val at = unitAt(u.province) ?: continue
            val i = tokens.indexOfFirst { it.origin == origin }
            val token = Tok(origin, u.province, u.nation, u.type, at, if (p <= 0f) 0f else p, dislodged = false)
            if (i < 0) tokens += token else tokens[i] = token
        }
    }

    private fun pathOf(from: String, via: List<String>, to: String): List<Offset>? {
        val pts = ArrayList<Offset>(via.size + 2)
        unitAt(from)?.let { pts += it } ?: return null
        for (v in via) unitAt(v)?.let { pts += it }
        unitAt(to)?.let { pts += it } ?: return null
        return pts
    }

    private fun startTokens(units: List<UnitDto>, dislodged: List<DislodgedDto>): List<Tok> {
        val standing = units.mapNotNull { u ->
            val at = unitAt(u.province) ?: return@mapNotNull null
            Tok(u.province, u.province, u.nation, u.type, at, 1f, dislodged = false)
        }
        val pushed = dislodged.mapNotNull { d ->
            val anchor = unitAt(d.province)
            val disc = dislodgedAt(d.province)
            val at = disc ?: anchor ?: return@mapNotNull null
            // A disc place distinct from the anchor is baked into [at] (shift 0); the anchor itself
            // (or no anchor) means the draw layer applies the offset live (shift 1).
            val shift = if (disc != null && disc != anchor) 0f else 1f
            Tok(d.province, d.province, d.nation, d.type, at, 1f, dislodged = true, shift = shift)
        }
        return standing + pushed
    }

    private fun indexAt(tokens: List<Tok>, province: String, nation: String? = null): Int? {
        val i = tokens.indexOfFirst {
            !it.dislodged && it.alpha > 0f && base(it.province) == base(province) && (nation == null || it.nation == nation)
        }
        return i.takeIf { it >= 0 }
    }

    private fun dislodgedIndexAt(tokens: List<Tok>, province: String): Int? =
        tokens.indexOfFirst { it.dislodged && it.alpha > 0f && base(it.province) == base(province) }.takeIf { it >= 0 }

    private data class Board(val tokens: List<Tok>, val wipes: List<AnimWipe>)

    private data class Posed(val tokens: List<Tok>, val bumps: List<AnimBump>, val wipes: List<AnimWipe>) {
        fun settled(): Board {
            val kept = tokens.filter { it.alpha > 0.02f }.map { it.copy(alpha = 1f) }
            val finishedWipes = wipes.map { it.copy(progress = 1f) }
            return Board(kept, finishedWipes)
        }
    }

    companion object {
        // Long enough to follow a full board of moves (and for UI tools to catch a frame).
        const val MOTION_MS = 2000
        const val DISLODGE_MS = 450
        const val FADE_MS = 450
        const val RETREAT_MS = 1200
        const val WIPE_MS = 600
        const val BUILD_MS = 450

        /** Side-to-side shake, in map pixels. Two full cycles over the motion step. */
        const val SHAKE_MAP_PX = 70f
        private const val SHAKE_CYCLES = 2.0

        fun hasWork(reports: List<PhaseReportDto>): Boolean = buildPlan(reports).isNotEmpty()

        /** Length of the animation, from the reports alone. Anchors do not change it. */
        fun durationOf(reports: List<PhaseReportDto>): Int = buildPlan(reports).lastOrNull()?.endMs ?: 0

        fun from(before: StateDto, reports: List<PhaseReportDto>, unitAt: (String) -> Offset?, dislodgedAt: (String) -> Offset?) =
            TurnTimeline(reports, before.units, before.dislodged, unitAt, dislodgedAt)

        private fun buildPlan(reports: List<PhaseReportDto>): List<Step> {
            val out = ArrayList<Step>()
            var cursor = 0
            reports.forEachIndexed { index, report ->
                fun add(kind: StepKind, ms: Int) {
                    out += Step(index, kind, cursor, ms)
                    cursor += ms
                }
                val bounce = report.orders.any { it.result == "bounce" } || report.bounces.isNotEmpty()
                if (report.moves.isNotEmpty() || bounce || report.dislodged.isNotEmpty()) add(StepKind.Motion, MOTION_MS)
                if (report.dislodged.isNotEmpty()) add(StepKind.Dislodge, DISLODGE_MS)
                val pushed = report.dislodged.map { base(it.province) }.toSet()
                val fadedHere = report.disbanded.filter { base(it.province) in pushed }
                val otherDisbands = report.disbanded.filter { base(it.province) !in pushed }
                if (fadedHere.isNotEmpty()) add(StepKind.Fade, FADE_MS)
                if (report.retreats.isNotEmpty()) add(StepKind.Retreat, RETREAT_MS)
                if (otherDisbands.isNotEmpty()) add(StepKind.Disband, FADE_MS)
                if (report.scChanges.isNotEmpty()) add(StepKind.Wipe, WIPE_MS)
                if (report.built.isNotEmpty()) add(StepKind.Build, BUILD_MS)
            }
            return out
        }
    }
}

private fun Tok.drawn() = AnimToken(origin, province, nation, type, at, alpha, dislodged, sliding, shift)

private fun base(province: String) = province.substringBefore('/')

private fun lerp(a: Offset, b: Offset, t: Float) = Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)

/** Point at fraction [p] along [pts], at constant speed. */
private fun along(pts: List<Offset>, p: Float): Offset {
    if (pts.size == 1 || p <= 0f) return pts.first()
    if (p >= 1f) return pts.last()
    val lengths = FloatArray(pts.size - 1) { i -> (pts[i + 1] - pts[i]).getDistance() }
    val total = lengths.sum().takeIf { it > 0.01f } ?: return pts.last()
    var remain = total * p
    for (i in lengths.indices) {
        val len = lengths[i]
        if (remain <= len) return lerp(pts[i], pts[i + 1], if (len == 0f) 0f else remain / len)
        remain -= len
    }
    return pts.last()
}
