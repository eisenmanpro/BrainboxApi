package com.afrithecus.brainbox.api.report.render

import kotlin.math.ceil
import kotlin.math.floor

/** One planned list page: how many ranked rows it holds and whether the totals block is at its foot. */
data class PagePlan(val rows: Int, val totals: Boolean)

/**
 * Adaptive list geometry (plan A20, §2.5H): the page orientation, column widths and rows per
 * page are derived from one number — the exam's configured subject count — and shared by the
 * combined and per-class renderers so both documents of one exam always agree.
 *
 * Column widths are built from one proportional grid unit. If the natural table is wider than
 * the A4 content area it is scaled down by a single factor; if it is narrower it is centred
 * with equal left/right margins instead of stretching the subject columns.
 */
class ReportTableLayout(val subjectCount: Int, val groupCount: Int = subjectCount, val cellCount: Int = subjectCount * 3) {

    init {
        require(subjectCount > 0) { "An exam must have at least one subject" }
        require(groupCount > 0) { "An exam must have at least one subject group" }
        require(cellCount > 0) { "An exam must have at least one printed cell" }
    }

    val landscape: Boolean = groupCount > 5
    val compact: Boolean = groupCount >= 10
    val extreme: Boolean = groupCount >= 16

    val pageWidth: Float
    val pageHeight: Float
    val bandH: Float
    val stripH: Float
    val headerH: Float = 26f
    val rowH: Float
    val body: Float

    /** The centred table: narrower exams leave equal outer margins instead of stretching columns. */
    val tableWidth: Float
    val tableLeft: Float

    var posW: Float = 0f
        private set
    var nameW: Float = 0f
        private set
    var totalW: Float = 0f
        private set
    var lvlW: Float = 0f
        private set
    var meanW: Float = 0f
        private set
    var pairW: Float = 0f
        private set
    var scoreW: Float = 0f
        private set
    var pctW: Float = 0f
        private set
    var levelW: Float = 0f
        private set
    var rowsPerPage: Int = 0
        private set
    var blockRows: Int = 0
        private set

    val blockHeight: Float

    init {
        pageWidth = if (landscape) 841.89f else 595.28f
        pageHeight = if (landscape) 595.28f else 841.89f
        bandH = when {
            compact -> 68f
            landscape -> 76f
            else -> 84f
        }
        stripH = if (landscape) 24f else 28f
        rowH = when {
            landscape && compact -> 12.5f
            landscape && groupCount <= 6 -> 13f
            landscape -> 14f
            else -> 16f
        }
        body = if (compact) 7.5f else 8.6f
        blockHeight = rowH * 2f + 44f
        val usable = pageWidth - MARGIN * 2
        // Every printed column - including each component level and each fixed
        // POS/NAME/SUM/LVL/MEAN column - is derived from the same cell unit. A wider
        // exam scales the single unit down; a narrower exam keeps the unit and is
        // centred instead of stretching the columns.
        val baseCell = usable / 24f
        val fixedUnits = 0.60f + 5.20f + 1.30f + 0.70f + 1.10f
        val naturalUnits = fixedUnits + cellCount
        val scale = (usable / (baseCell * naturalUnits)).coerceAtMost(1f)
        posW = baseCell * 0.60f * scale
        nameW = baseCell * 5.20f * scale
        totalW = baseCell * 1.30f * scale
        lvlW = baseCell * 0.70f * scale
        meanW = baseCell * 1.10f * scale
        pairW = baseCell * scale
        scoreW = pairW * 0.40f
        pctW = pairW * 0.34f
        levelW = pairW - scoreW - pctW
        tableWidth = pairW * cellCount + posW + nameW + totalW + lvlW + meanW
        tableLeft = (pageWidth - tableWidth) / 2f
        rowsPerPage = floor((pageHeight - bandH - stripH - headerH - (if (landscape && groupCount <= 6) 0f else 32f)) / rowH).toInt().coerceAtLeast(10)
        blockRows = ceil(blockHeight / rowH).toInt()
    }

    /** Width of one physical cell inside a configured subject group. */
    fun columnWidth(groupColumnCount: Int): Float = pairW / groupColumnCount.coerceAtLeast(1)

    /** Top-of-table offset under the band and strip. */
    fun tableTop(): Float = bandH + stripH

    fun blockHeightFor(rows: Int): Float = rows * rowH

    /**
     * Fills every page to capacity; only the final page is short and carries the totals block.
     * The renderer never balances the tail across pages (owner review round 2).
     */
    fun plan(rowCount: Int): List<PagePlan> {
        if (rowCount == 0) return listOf(PagePlan(0, true))
        val pages = mutableListOf<PagePlan>()
        var remaining = rowCount
        while (remaining > rowsPerPage) {
            pages.add(PagePlan(rowsPerPage, false))
            remaining -= rowsPerPage
        }
        if (remaining + blockRows <= rowsPerPage) {
            pages.add(PagePlan(remaining, true))
        } else {
            val take = (rowsPerPage - blockRows).coerceAtLeast(0)
            pages.add(PagePlan(take, false))
            pages.add(PagePlan(remaining - take, true))
        }
        return pages
    }

    /** First incomplete-marks page is shorter because it carries the explanation + note. */
    fun incompleteFirstPageRows(): Int = maxOf(
        6,
        floor((pageHeight - 32f - (bandH + stripH) - 38f - headerH) / rowH).toInt(),
    )

    fun incompletePages(count: Int): Int {
        if (count <= 0) return 0
        val first = incompleteFirstPageRows()
        if (count <= first) return 1
        return 1 + ceil((count - first) / rowsPerPage.toDouble()).toInt()
    }

    companion object {
        const val MARGIN: Float = 36f
        const val MIN_TRIPLE_WIDTH: Float = 34f
    }
}
