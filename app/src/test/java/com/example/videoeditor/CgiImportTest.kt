package com.example.videoeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CgiImportTest {
    private fun bytes(s: String) = s.toByteArray(Charsets.UTF_8)

    @Test
    fun objQuadIsWeldedTwoTrianglesAndScaledToTwoUnits() {
        val obj = "v 0 0 0\nv 1 0 0\nv 1 1 0\nv 0 1 0\nf 1 2 3 4\n"
        val m = CgiImport.load(mapOf("quad.obj" to bytes(obj)))
        assertNotNull(m)
        assertEquals(4, m!!.mesh.vertexCount)
        assertEquals(2, m.mesh.triCount)
        assertEquals(2f, m.mesh.max.x - m.mesh.min.x, 1e-4f)
        assertEquals(0f, (m.mesh.max.x + m.mesh.min.x) * 0.5f, 1e-4f)
    }

    @Test
    fun objMaterialColourIsUsedWhenThePictureIsMissing() {
        val obj = "mtllib m.mtl\nusemtl red\nv 0 0 0\nv 1 0 0\nv 0 1 0\nvt 0 0\nvt 1 0\nvt 0 1\nf 1/1 2/2 3/3\n"
        val mtl = "newmtl red\nKd 1 0 0\nmap_Kd missing.png\n"
        val m = CgiImport.load(mapOf("a.obj" to bytes(obj), "m.mtl" to bytes(mtl)))
        assertNotNull(m)
        assertEquals(0xFFFF0000.toInt(), m!!.colour)
        assertNull(m.image)
    }

    @Test
    fun objPictureGivesUvAndFlipsV() {
        val obj = "mtllib m.mtl\nusemtl tex\nv 0 0 0\nv 1 0 0\nv 0 1 0\nvt 0 0\nvt 1 0\nvt 0 1\nf 1/1 2/2 3/3\n"
        val mtl = "newmtl tex\nmap_Kd picture.png\n"
        val png = byteArrayOf(1, 2, 3)
        val m = CgiImport.load(mapOf("a.obj" to bytes(obj), "m.mtl" to bytes(mtl), "picture.png" to png))
        assertNotNull(m)
        assertTrue(m!!.image!!.contentEquals(png))
        assertTrue(m.flipV)
        assertNotNull(m.uv)
    }

    @Test
    fun sampledColoursFollowTheUvOnTheFlippedPicture() {
        val mesh = CgiMesh(FloatArray(9), intArrayOf(0, 1, 2), intArrayOf(0), booleanArrayOf(true), false)
        val uv = floatArrayOf(0f, 0f, 0.99f, 0f, 0f, 0.99f)
        // 2 x 2 picture: top row A B, bottom row C D
        val a = 0xFF111111.toInt(); val b = 0xFF222222.toInt(); val c = 0xFF333333.toInt(); val d = 0xFF444444.toInt()
        val img = CgiImported(mesh, null, null, uv, null, flipV = false)
        assertTrue(CgiImport.colours(img, intArrayOf(a, b, c, d), 2, 2)!!.contentEquals(intArrayOf(a, b, c)))
        val flipped = CgiImported(mesh, null, null, uv, null, flipV = true)
        assertTrue(CgiImport.colours(flipped, intArrayOf(a, b, c, d), 2, 2)!!.contentEquals(intArrayOf(c, d, a)))
    }

    @Test
    fun binaryStlReadsOneTriangle() {
        val b = ByteBuffer.allocate(84 + 50).order(ByteOrder.LITTLE_ENDIAN)
        b.position(80); b.putInt(1)
        b.position(84 + 12)
        for (v in floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)) b.putFloat(v)
        val m = CgiImport.load(mapOf("t.stl" to b.array()))
        assertNotNull(m)
        assertEquals(3, m!!.mesh.vertexCount)
        assertEquals(1, m.mesh.triCount)
    }

    @Test
    fun asciiStlReadsOneTriangle() {
        val stl = "solid t\nfacet normal 0 0 1\nouter loop\nvertex 0 0 0\nvertex 1 0 0\nvertex 0 1 0\nendloop\nendfacet\nendsolid t\n"
        val m = CgiImport.load(mapOf("t.stl" to bytes(stl)))
        assertNotNull(m)
        assertEquals(3, m!!.mesh.vertexCount)
        assertEquals(1, m.mesh.triCount)
    }

    @Test
    fun asciiPlyKeepsVertexColours() {
        val ply = "ply\nformat ascii 1.0\nelement vertex 3\nproperty float x\nproperty float y\nproperty float z\n" +
            "property uchar red\nproperty uchar green\nproperty uchar blue\nelement face 1\n" +
            "property list uchar int vertex_indices\nend_header\n0 0 0 255 0 0\n1 0 0 0 255 0\n0 1 0 0 0 255\n3 0 1 2\n"
        val m = CgiImport.load(mapOf("p.ply" to bytes(ply)))
        assertNotNull(m)
        assertEquals(1, m!!.mesh.triCount)
        assertEquals(0xFFFF0000.toInt(), m.paint!![0])
        assertEquals(0xFF0000FF.toInt(), m.paint!![2])
    }

    @Test
    fun binaryPlyReadsFloatsAndFaces() {
        val header = "ply\nformat binary_little_endian 1.0\nelement vertex 3\nproperty float x\nproperty float y\nproperty float z\n" +
            "element face 1\nproperty list uchar int vertex_indices\nend_header\n"
        val b = ByteBuffer.allocate(3 * 12 + 1 + 12).order(ByteOrder.LITTLE_ENDIAN)
        for (v in floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)) b.putFloat(v)
        b.put(3.toByte()); b.putInt(0); b.putInt(1); b.putInt(2)
        val all = bytes(header) + b.array()
        val m = CgiImport.load(mapOf("p.ply" to all))
        assertNotNull(m)
        assertEquals(3, m!!.mesh.vertexCount)
        assertEquals(1, m.mesh.triCount)
    }

    @Test
    fun glbReadsPositionsIndicesAndBaseColour() {
        val pos = ByteBuffer.allocate(36).order(ByteOrder.LITTLE_ENDIAN)
        for (v in floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)) pos.putFloat(v)
        val idx = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        idx.putShort(0); idx.putShort(1); idx.putShort(2); idx.putShort(0)
        val bin = pos.array() + idx.array().copyOf(6)
        val json = "{\"asset\":{\"version\":\"2.0\"},\"buffers\":[{\"byteLength\":42}]," +
            "\"bufferViews\":[{\"buffer\":0,\"byteOffset\":0,\"byteLength\":36},{\"buffer\":0,\"byteOffset\":36,\"byteLength\":6}]," +
            "\"accessors\":[{\"bufferView\":0,\"componentType\":5126,\"count\":3,\"type\":\"VEC3\"}," +
            "{\"bufferView\":1,\"componentType\":5123,\"count\":3,\"type\":\"SCALAR\"}]," +
            "\"meshes\":[{\"primitives\":[{\"attributes\":{\"POSITION\":0},\"indices\":1,\"material\":0}]}]," +
            "\"materials\":[{\"pbrMetallicRoughness\":{\"baseColorFactor\":[0,1,0,1]}}]}"
        val jsonBytes = json.toByteArray(Charsets.UTF_8).let { it + ByteArray((4 - it.size % 4) % 4) { 0x20 } }
        val glb = ByteBuffer.allocate(12 + 8 + jsonBytes.size + 8 + bin.size).order(ByteOrder.LITTLE_ENDIAN)
        glb.put("glTF".toByteArray()); glb.putInt(2); glb.putInt(glb.capacity())
        glb.putInt(jsonBytes.size); glb.putInt(0x4E4F534A); glb.put(jsonBytes)
        glb.putInt(bin.size); glb.putInt(0x004E4942); glb.put(bin)
        val m = CgiImport.load(mapOf("m.glb" to glb.array()))
        assertNotNull(m)
        assertEquals(3, m!!.mesh.vertexCount)
        assertEquals(1, m.mesh.triCount)
        assertEquals(0xFF00FF00.toInt(), m.colour)
    }

    @Test
    fun unknownFormatIsRefused() {
        assertNull(CgiImport.load(mapOf("thing.fbx" to ByteArray(16))))
    }
}
