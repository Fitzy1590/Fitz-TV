package com.fitztv.data

/** Just enough of an H.264 sequence parameter set to read the picture height and scan type. */
object H264Sps {
    data class Info(val height: Int, val frameMbsOnly: Boolean)

    /** [data] holds the NAL unit; [start] is the first byte after the NAL header byte, [end] exclusive. */
    fun parse(data: ByteArray, start: Int, end: Int): Info? = runCatching {
        // Strip emulation-prevention bytes (00 00 03).
        val rbsp = ArrayList<Byte>(end - start)
        var zeros = 0
        for (i in start until end) {
            val b = data[i]
            if (zeros >= 2 && b == 3.toByte()) { zeros = 0; continue }
            zeros = if (b == 0.toByte()) zeros + 1 else 0
            rbsp += b
        }
        val r = Bits(rbsp.toByteArray())
        val profile = r.u(8); r.u(8); r.u(8)
        r.ue() // seq_parameter_set_id
        var chroma = 1
        if (profile in HIGH_PROFILES) {
            chroma = r.ue()
            if (chroma == 3) r.u(1)
            r.ue(); r.ue(); r.u(1)
            if (r.u(1) == 1) repeat(if (chroma != 3) 8 else 12) { if (r.u(1) == 1) skipScalingList(r, if (it < 6) 16 else 64) }
        }
        r.ue() // log2_max_frame_num_minus4
        when (r.ue()) { // pic_order_cnt_type
            0 -> r.ue()
            1 -> { r.u(1); r.se(); r.se(); repeat(r.ue()) { r.se() } }
        }
        r.ue(); r.u(1) // max_num_ref_frames, gaps_in_frame_num_allowed
        r.ue() // pic_width_in_mbs_minus1
        val mapUnits = r.ue() + 1
        val frameMbsOnly = r.u(1) == 1
        if (!frameMbsOnly) r.u(1)
        r.u(1) // direct_8x8_inference
        var cropTop = 0; var cropBottom = 0
        if (r.u(1) == 1) { r.ue(); r.ue(); cropTop = r.ue(); cropBottom = r.ue() }
        val subHeightC = if (chroma == 1) 2 else 1
        val cropUnitY = (if (chroma == 0) 1 else subHeightC) * (if (frameMbsOnly) 1 else 2)
        Info((if (frameMbsOnly) 1 else 2) * mapUnits * 16 - cropUnitY * (cropTop + cropBottom), frameMbsOnly)
    }.getOrNull()

    private val HIGH_PROFILES = setOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)

    private fun skipScalingList(r: Bits, size: Int) {
        var last = 8; var next = 8
        repeat(size) {
            if (next != 0) { next = (last + r.se() + 256) % 256 }
            last = if (next == 0) last else next
        }
    }

    private class Bits(val d: ByteArray) {
        var pos = 0
        fun u(n: Int): Int { var v = 0; repeat(n) { v = (v shl 1) or bit() }; return v }
        fun bit(): Int { val b = (d[pos shr 3].toInt() shr (7 - (pos and 7))) and 1; pos++; return b }
        fun ue(): Int { var z = 0; while (bit() == 0) { z++; require(z < 32) }; return (1 shl z) - 1 + u(z) }
        fun se(): Int { val k = ue(); return if (k and 1 == 1) (k + 1) / 2 else -(k / 2) }
    }
}
