package com.example.videoeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CgiGravityTest {
    private fun scene(): Pair<CgiScene, CgiObj> {
        val s = CgiScene()
        val o = CgiObj(1, "کیوب", CgiKind.CUBE, CgiMaterial(0xFFFFFFFF.toInt()), CgiPose(CgiVec(0f, 5f, 0f), CgiVec.ZERO, CgiVec.ONE))
        s.objects.add(o)
        return s to o
    }

    @Test
    fun withoutGravityNothingMoves() {
        val (s, o) = scene()
        assertEquals(5f, s.posed(o, 100f).pos.y, 1e-4f)
    }

    @Test
    fun fallsFromTheHeightAndRestsOnTheFloor() {
        val (s, o) = scene()
        o.gravity = true
        o.dropFrame = 0
        assertEquals(5f, s.posed(o, 0f).pos.y, 1e-4f)
        assertTrue(s.posed(o, 15f).pos.y < 5f)
        // A unit cube's centre rests at half its size above the floor
        assertEquals(0.5f, s.posed(o, 300f).pos.y, 1e-4f)
    }

    @Test
    fun sidewaysMoveStillWorks() {
        val (s, o) = scene()
        o.gravity = true
        o.dropFrame = 0
        o.keys = listOf(CgiKey(0, CgiPose(CgiVec(0f, 5f, 0f), CgiVec.ZERO, CgiVec.ONE)), CgiKey(60, CgiPose(CgiVec(3f, 5f, 0f), CgiVec.ZERO, CgiVec.ONE)))
        assertEquals(3f, s.posed(o, 60f).pos.x, 1e-4f)
    }

    @Test
    fun stopsOnTopOfAnObjectBelow() {
        val (s, o) = scene()
        val under = CgiObj(2, "زیر", CgiKind.CUBE, CgiMaterial(0xFFFFFFFF.toInt()), CgiPose(CgiVec(0f, 0.5f, 0f), CgiVec.ZERO, CgiVec.ONE))
        s.objects.add(under)
        o.gravity = true
        o.dropFrame = 0
        // The lower cube's top is at 1, so the falling cube's centre rests at 1.5
        assertEquals(1.5f, s.posed(o, 300f).pos.y, 1e-4f)
    }

    @Test
    fun passesObjectsBesideIt() {
        val (s, o) = scene()
        val beside = CgiObj(2, "کنار", CgiKind.CUBE, CgiMaterial(0xFFFFFFFF.toInt()), CgiPose(CgiVec(5f, 0.5f, 0f), CgiVec.ZERO, CgiVec.ONE))
        s.objects.add(beside)
        o.gravity = true
        o.dropFrame = 0
        assertEquals(0.5f, s.posed(o, 300f).pos.y, 1e-4f)
    }
}
