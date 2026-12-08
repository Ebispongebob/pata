package com.pata.android.feature.tasks

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskInspectorLayoutTest {

    @Test
    fun inspectorUsesComfortableSpacingForContentAndSaveBar() {
        assertEquals(4.dp, TaskInspectorLayout.headerBottomPadding)
        assertEquals(12.dp, TaskInspectorLayout.contentTopPadding)
        assertEquals(12.dp, TaskInspectorLayout.contentBottomPadding)
        assertEquals(12.dp, TaskInspectorLayout.footerBottomPadding)
        assertEquals(8.dp, TaskInspectorLayout.dirtyBarVerticalPadding)
        assertEquals(12.dp, TaskInspectorLayout.dirtyBarActionSpacing)
    }
}
