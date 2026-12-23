package io.github.raashid07.knotlocate

/**
 * Removes where-it-was-taken information from a photo before a website gets it. Everything is blanked in place, so no
 * offset in the file moves and the picture, its orientation and its colour profile stay exactly as they were.
 * Covers EXIF GPS tags, XMP that mentions GPS, IPTC place names, PNG text blocks and the location box of the short
 * video inside a "motion photo". Kept free of Android types so it can be unit tested.
 */
object PhotoLocation {
    private val EXIF = "Exif\u0000\u0000".bytes()
    private val RDF_OPEN = "<rdf:RDF".bytes()
    private val RDF_CLOSE = "</rdf:RDF>".bytes()
    private val GPS = "GPS".bytes()
    private val PNG = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10)
    private val PHOTO_BRANDS = setOf("heic", "heix", "hevc", "heim", "heis", "mif1", "msf1", "avif", "avis")

    private fun String.bytes() = toByteArray(Charsets.ISO_8859_1)

    /** True if the first bytes of a file say it is a photo. */
    fun looksLikePhoto(head: ByteArray): Boolean =
        isJpeg(head) || startsAt(head, 0, PNG) || isTiff(head, 0) || startsAt(head, 0, "GIF8".bytes()) ||
            (startsAt(head, 0, "RIFF".bytes()) && startsAt(head, 8, "WEBP".bytes())) ||
            (startsAt(head, 4, "ftyp".bytes()) && head.size >= 12 && String(head, 8, 4, Charsets.ISO_8859_1) in PHOTO_BRANDS)

    /** Blanks the location information in [data]. Throws if the file is damaged in a way that makes that uncertain. */
    fun scrub(data: ByteArray) {
        if (isTiff(data, 0)) scrubTiff(data, 0)
        var at = indexOf(data, EXIF, 0)
        while (at >= 0) {
            if (isTiff(data, at + EXIF.size)) scrubTiff(data, at + EXIF.size)
            at = indexOf(data, EXIF, at + 1)
        }
        if (isJpeg(data)) scrubJpegSegments(data)
        if (startsAt(data, 0, PNG)) scrubPng(data)
        if (startsAt(data, 0, "RIFF".bytes()) && startsAt(data, 8, "WEBP".bytes())) scrubWebp(data)
        scrubXmp(data)
        scrubVideoLocation(data)
    }

    private fun isJpeg(d: ByteArray) = d.size > 3 && d[0] == 0xFF.toByte() && d[1] == 0xD8.toByte() && d[2] == 0xFF.toByte()

    private fun isTiff(d: ByteArray, at: Int) =
        startsAt(d, at, byteArrayOf(0x49, 0x49, 0x2A, 0)) || startsAt(d, at, byteArrayOf(0x4D, 0x4D, 0, 0x2A))

    private fun startsAt(d: ByteArray, at: Int, what: ByteArray): Boolean {
        if (at < 0 || at + what.size > d.size) return false
        for (i in what.indices) if (d[at + i] != what[i]) return false
        return true
    }

    private fun indexOf(d: ByteArray, what: ByteArray, from: Int, to: Int = d.size): Int {
        var i = from
        while (i <= to - what.size) {
            if (d[i] == what[0] && startsAt(d, i, what)) return i
            i++
        }
        return -1
    }

    private fun u(d: ByteArray, at: Int, count: Int, little: Boolean): Long {
        require(at >= 0 && at + count <= d.size) { "damaged photo" }
        var v = 0L
        for (i in 0 until count) v = (v shl 8) or (d[at + if (little) count - 1 - i else i].toLong() and 0xFF)
        return v
    }

    private fun wipe(d: ByteArray, from: Long, length: Long, with: Byte = 0) {
        require(from >= 0 && length >= 0 && from + length <= d.size) { "damaged photo" }
        d.fill(with, from.toInt(), (from + length).toInt())
    }

    /** Empties the GPS directory of an EXIF/TIFF block, wherever one of its image directories points to it. */
    private fun scrubTiff(d: ByteArray, base: Int) {
        val le = d[base] == 0x49.toByte()
        var ifd = u(d, base + 4, 4, le)
        val seen = HashSet<Long>()
        while (ifd != 0L && seen.add(ifd) && seen.size <= 16) {
            val start = base + ifd
            require(start < d.size) { "damaged photo" }
            val count = u(d, start.toInt(), 2, le).toInt()
            for (i in 0 until count) {
                val entry = start.toInt() + 2 + 12 * i
                if (u(d, entry, 2, le) == 0x8825L) scrubGps(d, base, base + u(d, entry + 8, 4, le), le)
            }
            ifd = u(d, start.toInt() + 2 + 12 * count, 4, le)
        }
    }

    private fun scrubGps(d: ByteArray, base: Int, gps: Long, le: Boolean) {
        require(gps >= 0 && gps < d.size) { "damaged photo" }
        val count = u(d, gps.toInt(), 2, le).toInt()
        for (i in 0 until count) {
            val entry = gps.toInt() + 2 + 12 * i
            val unit = when (u(d, entry + 2, 2, le).toInt()) {
                3, 8 -> 2
                4, 9, 11, 13 -> 4
                5, 10, 12 -> 8
                else -> 1
            }
            val length = unit * u(d, entry + 4, 4, le)
            if (length > 4) wipe(d, base + u(d, entry + 8, 4, le), length)
            wipe(d, entry.toLong(), 12)
        }
        wipe(d, gps, 2) // the directory now has no entries
    }

    /** XMP that mentions GPS (kept in its own segments) and IPTC place names. */
    private fun scrubJpegSegments(d: ByteArray) {
        val adobe = "http://ns.adobe.com/".bytes()
        val iptc = "Photoshop 3.0\u0000".bytes()
        val xmp = ArrayList<IntRange>()
        var mentionsGps = false
        var i = 2
        while (i + 4 <= d.size && d[i] == 0xFF.toByte()) {
            val marker = d[i + 1].toInt() and 0xFF
            if (marker == 0xDA || marker == 0xD9) break // picture data starts here
            val length = u(d, i + 2, 2, false).toInt()
            val end = i + 2 + length
            require(length >= 2 && end <= d.size) { "damaged photo" }
            val body = i + 4
            if (marker == 0xE1 && startsAt(d, body, adobe)) {
                xmp.add(body until end)
                if (indexOf(d, GPS, body, end) >= 0) mentionsGps = true
            }
            if (marker == 0xED && startsAt(d, body, iptc)) wipe(d, (body + iptc.size).toLong(), (end - body - iptc.size).toLong())
            i = end
        }
        // A long XMP block is split over several segments, so one mention blanks them all.
        if (mentionsGps) for (r in xmp) {
            val nameEnd = indexOf(d, byteArrayOf(0), r.first, r.last + 1)
            if (nameEnd >= 0) wipe(d, nameEnd + 1L, (r.last - nameEnd).toLong(), ' '.code.toByte())
        }
    }

    private fun scrubPng(d: ByteArray) {
        var i = PNG.size
        while (i + 12 <= d.size) {
            val length = u(d, i, 4, false)
            require(i + 12 + length <= d.size) { "damaged photo" }
            val type = String(d, i + 4, 4, Charsets.ISO_8859_1)
            val body = i + 8
            val end = body + length.toInt()
            var changed = false
            if (type == "eXIf" && isTiff(d, body)) {
                scrubTiff(d, body)
                changed = true
            }
            if (type == "tEXt" || type == "zTXt" || type == "iTXt") {
                // Text blocks can hold XMP or EXIF, often compressed: drop them without looking inside.
                "prVt".bytes().copyInto(d, i + 4)
                wipe(d, body.toLong(), length)
                changed = true
            }
            if (changed) {
                val crc = java.util.zip.CRC32().apply { update(d, i + 4, 4 + length.toInt()) }.value
                for (k in 0 until 4) d[end + k] = (crc shr (24 - 8 * k)).toByte()
            }
            i = end + 4
        }
    }

    private fun scrubWebp(d: ByteArray) {
        var i = 12
        while (i + 8 <= d.size) {
            val length = u(d, i + 4, 4, true)
            require(i + 8 + length <= d.size) { "damaged photo" }
            if (String(d, i, 4, Charsets.ISO_8859_1) == "EXIF" && isTiff(d, i + 8)) scrubTiff(d, i + 8)
            i += 8 + length.toInt() + (length.toInt() and 1)
        }
    }

    private fun scrubXmp(d: ByteArray) {
        var from = indexOf(d, RDF_OPEN, 0)
        while (from >= 0) {
            val close = indexOf(d, RDF_CLOSE, from)
            val to = if (close < 0) d.size else close + RDF_CLOSE.size
            if (close >= 0 && indexOf(d, GPS, from, to) >= 0) d.fill(' '.code.toByte(), from, to)
            from = indexOf(d, RDF_OPEN, from + 1)
        }
    }

    /** The MP4 boxes phones use to store where a video was recorded. */
    private fun scrubVideoLocation(d: ByteArray) {
        for (name in listOf("©xyz", "loci")) {
            val type = name.bytes()
            var at = indexOf(d, type, 4)
            while (at >= 0) {
                val size = u(d, at - 4, 4, false)
                if (size in 12..256 && at - 4 + size <= d.size) {
                    "free".bytes().copyInto(d, at)
                    wipe(d, at + 4L, size - 8)
                }
                at = indexOf(d, type, at + 1)
            }
        }
    }
}
