package com.pata.android.feature.tasks

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import org.junit.Assert.assertEquals
import org.junit.Test

class LinkedTextTest {

    @Test
    fun linkedTextStyleFallsBackToContentColorWhenUnspecified() {
        val resolved = resolveInteractiveLinkedTextStyle(
            style = TextStyle(),
            contentColor = Color.White
        )

        assertEquals(Color.White, resolved.color)
    }

    @Test
    fun linkedTextStylePreservesExplicitColor() {
        val explicitColor = Color.Blue
        val resolved = resolveInteractiveLinkedTextStyle(
            style = TextStyle(color = explicitColor),
            contentColor = Color.White
        )

        assertEquals(explicitColor, resolved.color)
    }
}
