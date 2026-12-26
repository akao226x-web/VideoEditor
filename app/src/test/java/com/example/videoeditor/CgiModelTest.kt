package com.example.videoeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CgiSampleTest {
    private val base = CgiPose(CgiVec(0f, 0f, 0f), CgiVec.ZERO, CgiVec.ONE)
    private val far = CgiPose(CgiVec(10f, 0f, 0f), CgiVec.ZERO, CgiVec.ONE)

    @Test
    fun withoutKeysTheBasePoseHolds() {
        assertEquals(base, CgiPose.sample(emptyList(), base, 42))
    }

    @Test
    fun beforeTheFirstAndAfterTheLastKeyThePoseIsHeld() {
        val keys = listOf(CgiKey(10, far))
        assertEquals(far, CgiPose.sample(keys, base, 0))
        assertEquals(far, CgiPose.sample(keys, base, 99))
    }

    @Test
    fun betweenTwoKeysTheMiddleIsHalfwayAndTheStartIsEased() {
        val keys = listOf(CgiKey(0, base), CgiKey(10, far))
        assertEquals(5f, CgiPose.sample(keys, base, 5).pos.x, 1e-4f)
        // ease-in-out: early frames move less than a straight line would
        assertTrue(CgiPose.sample(keys, base, 1).pos.x < 1f)
    }
}

class CgiFormatTest {
    private fun sampleScene(): CgiScene {
        val s = CgiScene()
        val p = CgiPose(CgiVec(1f, 2f, 3f), CgiVec(4f, 5f, 6f), CgiVec(7f, 8f, 9f))
        val o = CgiObj(
            3, "مکعب 1", CgiKind.CUBE, CgiMaterial(0xFF8E5CFF.toInt()), p,
            listOf(CgiKey(0, p), CgiKey(30, p.copy(pos = CgiVec(9f, 9f, 9f))))
        )
        o.visible = false
        o.locked = true
        s.objects.add(o)
        s.camKeys = listOf(CgiKey(5, p))
        s.lightYaw = 0.25f
        s.lightPitch = 1.1f
        s.nextId = 4
        return s
    }

    @Test
    fun saveThenOpenKeepsEverything() {
        val json = CgiFormat.sceneJson(sampleScene(), "پروژه تست").toString()
        val (back, title) = CgiFormat.parseProject(json)
        assertEquals("پروژه تست", title)
        // Saving the reopened scene gives the same text, so nothing was lost or changed on the way
        assertEquals(json, CgiFormat.sceneJson(back, title).toString())
    }

    @Test
    fun damagedTextIsRejected() {
        try {
            CgiFormat.parseProject("{not json")
            fail("damaged text must not open")
        } catch (expected: Exception) {
        }
    }

    @Test
    fun missingFieldIsRejected() {
        try {
            CgiFormat.parseProject("{}")
            fail("a project without objects must not open")
        } catch (expected: Exception) {
        }
    }

    @Test
    fun newObjectNeverReusesAnExistingId() {
        val json = CgiFormat.sceneJson(sampleScene(), "t").put("nextId", 1).toString()
        val (back, _) = CgiFormat.parseProject(json)
        assertTrue("next id ${back.nextId} would reuse object 3", back.nextId > 3)
    }
}
