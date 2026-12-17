/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.screens

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import org.junit.Assert.assertEquals

/** In dp of the size the listener chose: the compact size makes everything 8 % smaller, targets too (ADR-025). */
private const val MIN_TARGET = 48

/** Rounding to pixels. */
private const val TOLERANCE_PX = 1f

/**
 * S5-36: what TalkBack and unsteady hands need of every screen: each element that can be tapped says what it is and
 * can be hit on 48 dp in both directions (Material guidelines). Only what the render shows is judged: for elements cut
 * off by an edge Compose reports no full target, so the parts below the fold are not covered. Nor are links inside a
 * text, which TalkBack offers through the text itself.
 */
internal fun ComposeContentTestRule.assertAccessible(screen: String) {
    val tappable = SemanticsMatcher("can be tapped") {
        SemanticsActions.OnClick in it.config && SemanticsProperties.LinkTestMarker !in it.config
    }
    val problems = onAllNodes(tappable).fetchSemanticsNodes().filter { it.isWhole() }.mapNotNull { node ->
        val density = node.layoutInfo.density.density
        val min = MIN_TARGET * density - TOLERANCE_PX
        val target = node.touchBoundsInRoot
        val name = node.spoken()
        when {
            name.isBlank() -> "no name: ${node.boundsInRoot}"

            target.width < min || target.height < min ->
                "small: '$name' ${(target.width / density).toInt()} x ${(target.height / density).toInt()} dp"

            else -> null
        }
    }
    assertEquals("$screen is not accessible", emptyList<String>(), problems.distinct())
}

private fun SemanticsNode.isWhole(): Boolean = size.width > 0 && size.height > 0 &&
    boundsInRoot.width >= size.width - TOLERANCE_PX && boundsInRoot.height >= size.height - TOLERANCE_PX

/** What a screen reader has to say for this element, its merged children included. */
private fun SemanticsNode.spoken(): String = listOfNotNull(
    config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" "),
    config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text },
    config.getOrNull(SemanticsProperties.EditableText)?.text,
    config.getOrNull(SemanticsActions.OnClick)?.label,
).joinToString(" ").trim()
