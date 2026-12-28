package com.example.videoeditor

import org.junit.Assert.assertTrue
import org.junit.Test

class CgiDemoTest {
    @Test
    fun sampleWorldsBuild() {
        for (s in listOf(CgiDemo.space(), CgiDemo.mist(), CgiDemo.hill(), CgiDemo.night(), CgiDemo.blank("x"))) {
            assertTrue(s.objects.isNotEmpty())
            for (o in s.objects) assertTrue(o.kind.hasMesh || o.kind.lamp || o.kind == CgiKind.GROUP || o.kind == CgiKind.SMOKE)
        }
        assertTrue(CgiDemo.space().objects.count { it.kind == CgiKind.GRASS } > 100)
    }

    @Test
    fun fireIsOneFolderWithFlames() {
        val s = CgiScene()
        val folder = CgiEdit.addFire(s, "آتش 1", 0f, 0f)
        assertTrue(folder.kind == CgiKind.GROUP)
        val pieces = s.objects.filter { it.parent == folder.id }
        assertTrue(pieces.size == 4)
        assertTrue(pieces.any { it.keys.size > 2 })
    }
}
