package com.hsk.transitboard

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ArrivalTabReorderTest {
    @Test
    fun `normalizes stale top offsets to current route order`() {
        val ids = listOf(104L, 152L, 109L, 121L)
        val staleTopOffsets = mapOf(
            121L to 0f,
            104L to 100f,
            152L to 200f,
            109L to 300f,
        )

        assertEquals(
            mapOf(
                104L to 0f,
                152L to 100f,
                109L to 200f,
                121L to 300f,
            ),
            normalizeRouteDragTopOffsets(
                orderedIds = ids,
                itemTopOffsets = staleTopOffsets,
            ),
        )
    }

    @Test
    fun `long press with stale top offsets keeps first route at first index`() {
        val ids = listOf(104L, 152L, 109L, 121L)
        val staleTopOffsets = mapOf(
            121L to 0f,
            104L to 100f,
            152L to 200f,
            109L to 300f,
        )
        val itemHeights = ids.associateWith { 80 }

        assertEquals(
            0,
            calculateRouteDragTargetIndex(
                orderedIds = ids,
                draggedId = 104L,
                dragOffsetY = 0f,
                itemTopOffsets = staleTopOffsets,
                itemHeights = itemHeights,
                fallbackItemHeightPx = 80f,
            ),
        )
    }

    @Test
    fun `small long press drift keeps dragged route at current index`() {
        val ids = listOf(104L, 152L, 109L, 121L)
        val itemTopOffsets = mapOf(
            104L to 0f,
            152L to 100f,
            109L to 200f,
            121L to 300f,
        )
        val itemHeights = ids.associateWith { 80 }

        assertEquals(
            2,
            calculateRouteDragTargetIndex(
                orderedIds = ids,
                draggedId = 109L,
                dragOffsetY = 5f,
                itemTopOffsets = itemTopOffsets,
                itemHeights = itemHeights,
                fallbackItemHeightPx = 80f,
            ),
        )
    }

    @Test
    fun `downward drag waits until dragged bottom crosses next item half`() {
        val ids = listOf(1L, 2L, 3L, 4L)
        val itemTopOffsets = mapOf(
            1L to 0f,
            2L to 100f,
            3L to 200f,
            4L to 300f,
        )
        val itemHeights = ids.associateWith { 80 }

        assertEquals(
            0,
            calculateRouteDragTargetIndex(
                orderedIds = ids,
                draggedId = 1L,
                dragOffsetY = 59f,
                itemTopOffsets = itemTopOffsets,
                itemHeights = itemHeights,
                fallbackItemHeightPx = 80f,
            ),
        )

        assertEquals(
            1,
            calculateRouteDragTargetIndex(
                orderedIds = ids,
                draggedId = 1L,
                dragOffsetY = 60f,
                itemTopOffsets = itemTopOffsets,
                itemHeights = itemHeights,
                fallbackItemHeightPx = 80f,
            ),
        )
    }

    @Test
    fun `upward drag waits until dragged top crosses previous item half`() {
        val ids = listOf(1L, 2L, 3L, 4L)
        val itemTopOffsets = mapOf(
            1L to 0f,
            2L to 100f,
            3L to 200f,
            4L to 300f,
        )
        val itemHeights = ids.associateWith { 80 }

        assertEquals(
            3,
            calculateRouteDragTargetIndex(
                orderedIds = ids,
                draggedId = 4L,
                dragOffsetY = -59f,
                itemTopOffsets = itemTopOffsets,
                itemHeights = itemHeights,
                fallbackItemHeightPx = 80f,
            ),
        )

        assertEquals(
            2,
            calculateRouteDragTargetIndex(
                orderedIds = ids,
                draggedId = 4L,
                dragOffsetY = -60f,
                itemTopOffsets = itemTopOffsets,
                itemHeights = itemHeights,
                fallbackItemHeightPx = 80f,
            ),
        )
    }

    @Test
    fun `downward drag at bottom boundary targets final index`() {
        val ids = listOf(1L, 2L, 3L, 4L)
        val itemTopOffsets = mapOf(
            1L to 0f,
            2L to 100f,
            3L to 200f,
            4L to 300f,
        )
        val itemHeights = ids.associateWith { 80 }

        assertEquals(
            3,
            calculateRouteDragTargetIndex(
                orderedIds = ids,
                draggedId = 1L,
                dragOffsetY = 260f,
                itemTopOffsets = itemTopOffsets,
                itemHeights = itemHeights,
                fallbackItemHeightPx = 80f,
            ),
        )
    }

    @Test
    fun `upward drag at top boundary targets first index`() {
        val ids = listOf(1L, 2L, 3L, 4L)
        val itemTopOffsets = mapOf(
            1L to 0f,
            2L to 100f,
            3L to 200f,
            4L to 300f,
        )
        val itemHeights = ids.associateWith { 80 }

        assertEquals(
            0,
            calculateRouteDragTargetIndex(
                orderedIds = ids,
                draggedId = 4L,
                dragOffsetY = -260f,
                itemTopOffsets = itemTopOffsets,
                itemHeights = itemHeights,
                fallbackItemHeightPx = 80f,
            ),
        )
    }
}
