package com.harsh.studentcamera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NamingTest {
    @Test fun fileNames() {
        assertEquals("P1.jpg", Naming.fileName("P", 1))
        assertEquals("P1042.jpg", Naming.fileName("P", 1042))
        assertEquals("STU7", Naming.baseName("STU", 7))
    }

    @Test fun prefixIsCleaned() {
        assertEquals("P", Naming.cleanPrefix(" P "))
        assertEquals("AB_1", Naming.cleanPrefix("A/B_1"))
        assertEquals(12, Naming.cleanPrefix("ABCDEFGHIJKLMNOP").length)
    }

    @Test fun folderName() {
        assertEquals("St Xaviers School - Class 8", Naming.folderName("St. Xavier's School", "Class 8"))
        assertEquals("DAV", Naming.folderName("DAV", ""))
        assertEquals("Session", Naming.folderName("///", ""))
    }

    @Test fun frameKeepsRatio() {
        val b = FrameMath.fit(1000f, 1600f, 35f, 45f)
        assertEquals(35f / 45f, b.width / b.height, 0.001f)
        assertTrue(b.width <= 860f)
        assertEquals(500f, (b.left + b.right) / 2f, 0.01f)
    }

    @Test fun wideFrameFitsWidth() {
        val b = FrameMath.fit(400f, 800f, 85f, 54f)
        assertEquals(344f, b.width, 0.5f)
        assertEquals(85f / 54f, b.width / b.height, 0.001f)
    }
}
