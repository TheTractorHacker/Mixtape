package com.opentune.ui.components

import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.vector.PathParser

/**
 * The Mixtape mark (a cassette) as path data in the launcher icon's 108 by 108
 * space, the same shape as res/drawable/ic_launcher_foreground.xml, for drawing
 * it at any size (the opening animation zooms into it). Even-odd fill: the
 * reels are holes and the hubs fill back in.
 */
internal const val MARK_VIEWPORT = 108f

internal val MARK_PATH_DATA: String =
    "M27.6,34.2 h52.8 a6.6,6.6 0 0 1 6.6,6.6 v26.4 a6.6,6.6 0 0 1 -6.6,6.6 h-52.8 a6.6,6.6 0 0 1 -6.6,-6.6 v-26.4 a" +
    "6.6,6.6 0 0 1 6.6,-6.6 z M36.95,38.05 h34.1 a2.75,2.75 0 0 1 2.75,2.75 v0 a2.75,2.75 0 0 1 -2.75,2.75 h-34.1 a" +
    "2.75,2.75 0 0 1 -2.75,-2.75 v-0 a2.75,2.75 0 0 1 2.75,-2.75 z M39.7,48.5 h28.6 a8.8,8.8 0 0 1 8.8,8.8 v0 a8.8," +
    "8.8 0 0 1 -8.8,8.8 h-28.6 a8.8,8.8 0 0 1 -8.8,-8.8 v0 a8.8,8.8 0 0 1 8.8,-8.8 z M35.85,57.3 a7.15,7.15 0 1 0 1" +
    "4.3,0 a7.15,7.15 0 1 0 -14.3,0 z M57.85,57.3 a7.15,7.15 0 1 0 14.3,0 a7.15,7.15 0 1 0 -14.3,0 z M40.36,57.3 a2" +
    ".64,2.64 0 1 0 5.28,0 a2.64,2.64 0 1 0 -5.28,0 z M62.36,57.3 a2.64,2.64 0 1 0 5.28,0 a2.64,2.64 0 1 0 -5.28,0 " +
    "z"

/** The mark as a [Path] in [MARK_VIEWPORT] units. */
internal fun markPath(): Path = PathParser().parsePathString(MARK_PATH_DATA).toPath().apply { fillType = PathFillType.EvenOdd }
