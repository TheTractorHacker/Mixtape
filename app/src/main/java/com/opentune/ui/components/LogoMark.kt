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
    "6.6,6.6 0 0 1 6.6,-6.6 z M32.55,52.9 a8.25,8.25 0 1 0 16.5,0 a8.25,8.25 0 1 0 -16.5,0 z M58.95,52.9 a8.25,8.25" +
    " 0 1 0 16.5,0 a8.25,8.25 0 1 0 -16.5,0 z M36.4,66.1 h35.2 l-2.2,5.5 h-30.8 z M37.94,52.9 a2.86,2.86 0 1 0 5.72" +
    ",0 a2.86,2.86 0 1 0 -5.72,0 z M64.34,52.9 a2.86,2.86 0 1 0 5.72,0 a2.86,2.86 0 1 0 -5.72,0 z"

/** The mark as a [Path] in [MARK_VIEWPORT] units. */
internal fun markPath(): Path = PathParser().parsePathString(MARK_PATH_DATA).toPath().apply { fillType = PathFillType.EvenOdd }
