package io.github.raashid07.knotlocate

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PhotoLocationTest {
    private fun ascii(s: String) = s.toByteArray(Charsets.ISO_8859_1)

    private fun join(vararg parts: ByteArray) = ByteArrayOutputStream().also { o -> parts.forEach { o.write(it) } }.toByteArray()

    /** EXIF block with orientation 6 and a made-up position 12°34'56" N. */
    private fun tiff(): ByteArray {
        val b = ByteBuffer.allocate(8 + 30 + 30 + 24).order(ByteOrder.LITTLE_ENDIAN)
        b.put(ascii("II")).putShort(42).putInt(8)
        b.putShort(2)
        b.putShort(0x0112).putShort(3).putInt(1).putInt(6)
        b.putShort(0x8825.toShort()).putShort(4).putInt(1).putInt(38)
        b.putInt(0)
        b.putShort(2)
        b.putShort(1).putShort(2).putInt(2).putInt('N'.code)
        b.putShort(2).putShort(5).putInt(3).putInt(68)
        b.putInt(0)
        for (v in intArrayOf(12, 34, 56)) b.putInt(v).putInt(1)
        return b.array()
    }

    private fun segment(marker: Int, body: ByteArray) =
        join(byteArrayOf(0xFF.toByte(), marker.toByte(), ((body.size + 2) shr 8).toByte(), (body.size + 2).toByte()), body)

    private val pixels = join(byteArrayOf(0xFF.toByte(), 0xDA.toByte()), ascii("picture-data"), byteArrayOf(0xFF.toByte(), 0xD9.toByte()))

    private fun jpeg(vararg segments: ByteArray) = join(byteArrayOf(0xFF.toByte(), 0xD8.toByte()), *segments, pixels)

    private fun text(b: ByteArray) = String(b, Charsets.ISO_8859_1)

    @Test
    fun gpsIsRemovedAndOrientationAndPictureStay() {
        val photo = jpeg(segment(0xE1, join(ascii("Exif\u0000\u0000"), tiff())))
        val out = photo.copyOf()
        PhotoLocation.scrub(out)
        assertEquals(photo.size, out.size)
        val t = ByteBuffer.wrap(out, 12, tiff().size).slice().order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(6, t.getShort(18).toInt()) // orientation
        assertEquals(0, t.getShort(38).toInt()) // no GPS entries left
        assertTrue((40 until t.limit()).all { t.get(it) == 0.toByte() }) // and no coordinates anywhere
        assertArrayEquals(pixels, out.copyOfRange(out.size - pixels.size, out.size))
    }

    @Test
    fun xmpPositionAndPlaceNamesAreBlanked() {
        val xmp = "http://ns.adobe.com/xap/1.0/\u0000<x><rdf:RDF exif:GPSLatitude=\"12,34N\"></rdf:RDF></x>"
        val out = jpeg(segment(0xE1, ascii(xmp)), segment(0xED, ascii("Photoshop 3.0\u0000City:Testville")))
        PhotoLocation.scrub(out)
        assertFalse(text(out).contains("GPS"))
        assertFalse(text(out).contains("12,34N"))
        assertFalse(text(out).contains("Testville"))
    }

    @Test
    fun aPhotoWithoutLocationIsNotChanged() {
        val photo = jpeg(segment(0xE1, ascii("http://ns.adobe.com/xap/1.0/\u0000<rdf:RDF rating=\"5\"></rdf:RDF>")))
        val out = photo.copyOf()
        PhotoLocation.scrub(out)
        assertArrayEquals(photo, out)
    }

    @Test
    fun pngExifAndTextBlocksAreCleanedWithValidChecksums() {
        fun chunk(type: String, body: ByteArray): ByteArray {
            val crc = java.util.zip.CRC32().apply { update(ascii(type)); update(body) }.value.toInt()
            return join(ByteBuffer.allocate(4).putInt(body.size).array(), ascii(type), body, ByteBuffer.allocate(4).putInt(crc).array())
        }
        val signature = byteArrayOf(0x89.toByte(), 80, 78, 71, 13, 10, 26, 10)
        val out = join(signature, chunk("eXIf", tiff()), chunk("tEXt", ascii("GPSPosition\u000012,34")))
        PhotoLocation.scrub(out)
        assertFalse(text(out).contains("12,34"))
        var i = signature.size
        while (i < out.size) {
            val length = ByteBuffer.wrap(out, i, 4).int
            val crc = java.util.zip.CRC32().apply { update(out, i + 4, 4 + length) }.value.toInt()
            assertEquals(crc, ByteBuffer.wrap(out, i + 8 + length, 4).int)
            i += 12 + length
        }
    }

    @Test
    fun theLocationOfAMotionPhotoVideoIsRemoved() {
        val box = join(ByteBuffer.allocate(4).putInt(30).array(), ascii("©xyz"), ascii("\u0000\u0012\u0015Ç+12.3456+065.4321/"))
        val out = join(jpeg(), box)
        PhotoLocation.scrub(out)
        assertFalse(text(out).contains("+12.3456"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun aDamagedPositionBlockIsRefused() {
        val broken = tiff().also { it[30] = 0x7F; it[31] = 0x7F } // GPS pointer far outside the file
        PhotoLocation.scrub(jpeg(segment(0xE1, join(ascii("Exif\u0000\u0000"), broken))))
    }

    @Test
    fun photosAreRecognisedByContent() {
        assertTrue(PhotoLocation.looksLikePhoto(jpeg()))
        assertTrue(PhotoLocation.looksLikePhoto(join(ByteArray(4), ascii("ftypheic0000"))))
        assertFalse(PhotoLocation.looksLikePhoto(ascii("%PDF-1.7 ........")))
    }
}
