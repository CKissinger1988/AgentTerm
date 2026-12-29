package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenshotAnnotationModelTest {
    @Test fun recordsNormalizedStrokePoints() {
        val model = ScreenshotAnnotationModel()
        model.begin(0.25f, 0.5f)
        model.append(0.75f, 0.9f)
        val points = model.snapshot().single()
        assertEquals(2, points.size)
        assertEquals(0.25f, points[0].x, 0.0001f)
        assertEquals(0.5f, points[0].y, 0.0001f)
        assertEquals(0.75f, points[1].x, 0.0001f)
    }

    @Test fun clampsTouchesToImageBounds() {
        val model = ScreenshotAnnotationModel()
        model.begin(-2f, 3f)
        val point = model.snapshot().single().single()
        assertEquals(0f, point.x, 0f)
        assertEquals(1f, point.y, 0f)
    }

    @Test fun undoRemovesOnlyTheMostRecentStroke() {
        val model = ScreenshotAnnotationModel()
        model.begin(0.1f, 0.1f)
        model.begin(0.9f, 0.9f)
        model.undo()
        assertEquals(1, model.snapshot().size)
        assertEquals(0.1f, model.snapshot().single().single().x, 0.0001f)
    }

    @Test fun clearRemovesEveryAnnotation() {
        val model = ScreenshotAnnotationModel()
        model.begin(0.1f, 0.1f)
        model.begin(0.9f, 0.9f)
        model.clear()
        assertTrue(model.snapshot().isEmpty())
    }
}
