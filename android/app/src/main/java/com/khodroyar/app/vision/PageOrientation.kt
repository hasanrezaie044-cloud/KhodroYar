package com.khodroyar.app.vision

import com.khodroyar.app.scanner.core.Gray
import com.khodroyar.app.scanner.core.ImageOps

/**
 * 7.0.1: a report photographed sideways (the sheet turned 90°, very common for wide forms) is turned upright before
 * the rows are cut, otherwise the model would be handed columns as if they were rows. Pure and unit-tested.
 *
 * Only a ruled grid whose cells are clearly taller than wide counts as sideways ([TableGrid.looksSideways]). Of the
 * two quarter turns, the one whose grid then looks normal and has the (taller) header row on top wins. Upside-down
 * pages are not guessed (no reliable signal without reading text); the user's «چرخش» button covers them.
 */
object PageOrientation {
    data class Result(val page: Gray, val grid: TableGrid.Grid?, val turnedDegrees: Int)

    fun settle(page: Gray): Result {
        val grid = TableGrid.detect(page)
        if (grid == null || !TableGrid.looksSideways(grid)) return Result(page, grid, 0)
        val upright = listOf(90, 270).mapNotNull { degrees ->
            val turned = ImageOps.rotateRightAngle(page, degrees)
            TableGrid.detect(turned)?.takeIf { !TableGrid.looksSideways(it) }?.let { Triple(degrees, turned, it) }
        }
        val best = upright.maxByOrNull { TableGrid.headerAtTopScore(it.third) } ?: return Result(page, grid, 0)
        return Result(best.second, best.third, best.first)
    }
}
