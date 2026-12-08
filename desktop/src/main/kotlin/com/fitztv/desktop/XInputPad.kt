package com.fitztv.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Structure
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

enum class PadAction { UP, DOWN, LEFT, RIGHT, SELECT, BACK, MENU }

@Structure.FieldOrder("dwPacketNumber", "wButtons", "bLeftTrigger", "bRightTrigger", "sThumbLX", "sThumbLY", "sThumbRX", "sThumbRY")
class XInputState : Structure() {
    @JvmField var dwPacketNumber: Int = 0
    @JvmField var wButtons: Short = 0
    @JvmField var bLeftTrigger: Byte = 0
    @JvmField var bRightTrigger: Byte = 0
    @JvmField var sThumbLX: Short = 0
    @JvmField var sThumbLY: Short = 0
    @JvmField var sThumbRX: Short = 0
    @JvmField var sThumbRY: Short = 0
}

private interface XInputLib : Library { fun XInputGetState(user: Int, state: XInputState): Int }

/**
 * Xbox-style controller (also the built-in pad of most Windows handhelds) through XInput, polled at 60 Hz.
 * D-pad or left stick moves, A selects, B goes back, Start opens the menu; a held direction repeats.
 */
class XInputPad {
    private val _actions = MutableSharedFlow<PadAction>(extraBufferCapacity = 16)
    val actions: SharedFlow<PadAction> = _actions
    /** Number of the first connected pad, or -1 (for the spike overlay). */
    @Volatile var connected = -1
        private set

    private val lib: XInputLib? = listOf("XInput1_4", "XInput1_3", "xinput9_1_0").firstNotNullOfOrNull {
        runCatching { Native.load(it, XInputLib::class.java) }.getOrNull()
    }

    fun start() {
        val l = lib ?: return
        Thread({
            val st = XInputState()
            var prev = 0; var heldSince = 0L; var lastRepeat = 0L
            while (true) {
                var found = -1
                for (u in 0..3) if (l.XInputGetState(u, st) == 0) { found = u; break }
                connected = found
                if (found >= 0) {
                    val b = st.wButtons.toInt() and 0xFFFF
                    var m = b
                    if (st.sThumbLX < -16000) m = m or 0x4 else if (st.sThumbLX > 16000) m = m or 0x8
                    if (st.sThumbLY > 16000) m = m or 0x1 else if (st.sThumbLY < -16000) m = m or 0x2
                    val now = System.currentTimeMillis()
                    val pressed = m and prev.inv()
                    fun fire(mask: Int, a: PadAction) { if (pressed and mask != 0) _actions.tryEmit(a) }
                    fire(0x1, PadAction.UP); fire(0x2, PadAction.DOWN); fire(0x4, PadAction.LEFT); fire(0x8, PadAction.RIGHT)
                    fire(0x1000, PadAction.SELECT); fire(0x2000, PadAction.BACK); fire(0x10, PadAction.MENU)
                    if (pressed != 0) { heldSince = now; lastRepeat = now }
                    else if (m and 0xF != 0 && m == prev && now - heldSince > 400 && now - lastRepeat > 120) {
                        lastRepeat = now
                        when { m and 0x1 != 0 -> PadAction.UP; m and 0x2 != 0 -> PadAction.DOWN; m and 0x4 != 0 -> PadAction.LEFT; else -> PadAction.RIGHT }
                            .let { _actions.tryEmit(it) }
                    }
                    prev = m
                } else prev = 0
                try { Thread.sleep(16) } catch (_: InterruptedException) { return@Thread }
            }
        }, "xinput-poll").apply { isDaemon = true; start() }
    }
}
