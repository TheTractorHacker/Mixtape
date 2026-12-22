package com.opentune.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified

/*
 * The chrome grows with the phone's text size, so names in it are never cut in half.
 * At the usual size every figure here is what it always was.
 */

/** From this font scale up, layouts give words more room: fewer tiles to a row, a bar that stays open. */
const val LARGE_TEXT = 1.3f

fun isLargeText(fontScale: Float): Boolean = fontScale >= LARGE_TEXT

/** The mini player's height for a title and artist line [titleDp] and [artistDp] tall. */
fun miniPlayerHeightDp(titleDp: Float, artistDp: Float): Float = maxOf(64f, titleDp + artistDp + 12f)

/** The dock's height for a tab name [labelDp] tall under its icon. */
fun dockHeightDp(labelDp: Float): Float = maxOf(64f, labelDp + 47f)

/** The side rail's width for tab names of [labelSizeDp] type: room for a name like "Library". */
fun railWidthDp(labelSizeDp: Float): Float = maxOf(72f, labelSizeDp * 4.5f + 24f)

@Composable
internal fun lineDp(style: TextStyle): Float = with(LocalDensity.current) {
    (if (style.lineHeight.isSpecified) style.lineHeight.toDp() else style.fontSize.toDp() * 1.4f).value
}

@Composable
fun chromeMiniHeight(): Dp =
    miniPlayerHeightDp(lineDp(MaterialTheme.typography.titleSmall), lineDp(MaterialTheme.typography.bodySmall)).dp

@Composable
fun chromeTabHeight(): Dp = dockHeightDp(lineDp(MaterialTheme.typography.labelMedium)).dp
