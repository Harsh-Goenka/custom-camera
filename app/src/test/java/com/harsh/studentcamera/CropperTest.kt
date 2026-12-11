package com.harsh.studentcamera

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class CropperTest {
    // Viewfinder 300×400 showing a 3000×4000 upright photo: 1 screen px = 10 photo px.
    private val spec = Cropper.Spec(300f, 400f, 100f, 100f, 200f, 300f)

    @Test fun noRotation() {
        assertArrayEquals(intArrayOf(1000, 1000, 2000, 3000), Cropper.sensorBox(0, 3000, 4000, spec))
    }

    @Test fun sensorTurned90() {
        // Phone sensors store portrait shots as 4000×3000 with "rotate 90".
        assertArrayEquals(intArrayOf(1000, 1000, 3000, 2000), Cropper.sensorBox(90, 4000, 3000, spec))
    }

    @Test fun sensorTurned270() {
        assertArrayEquals(intArrayOf(1000, 1000, 3000, 2000), Cropper.sensorBox(270, 4000, 3000, spec))
    }

    @Test fun viewWiderThanPhotoCropsCentre() {
        // View 400×400 shows the middle 3000×3000 of a 3000×4000 photo; scale = 400/3000.
        val s = Cropper.Spec(400f, 400f, 0f, 0f, 400f, 400f)
        assertArrayEquals(intArrayOf(0, 500, 3000, 3500), Cropper.sensorBox(0, 3000, 4000, s))
    }

    @Test fun boxIsClampedInsidePhoto() {
        val s = Cropper.Spec(300f, 400f, -50f, -50f, 350f, 450f)
        assertArrayEquals(intArrayOf(0, 0, 3000, 4000), Cropper.sensorBox(0, 3000, 4000, s))
    }
}
