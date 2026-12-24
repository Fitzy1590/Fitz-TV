package com.fitztv.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.upstream.DefaultAllocator

/** [DefaultLoadControl] that fills harder after a stall; see [StallBoost]. */
@OptIn(UnstableApi::class)
class AdaptiveLoadControl(
    private val memory: DefaultAllocator = DefaultAllocator(/* trimOnReset = */ true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
    minBufferMs: Int,
    maxBufferMs: Int,
    startMs: Int,
    rebufferMs: Int,
    targetBytes: Int,
    backBufferMs: Int,
    private val boost: StallBoost,
) : DefaultLoadControl(
    memory, minBufferMs, maxBufferMs, startMs, rebufferMs, targetBytes,
    /* prioritizeTimeOverSizeThresholds = */ false, backBufferMs, /* retainBackBufferFromKeyframe = */ true,
) {
    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        // Always ask the parent first: it tracks its own loading state.
        val normal = super.shouldContinueLoading(parameters)
        return normal || boost.keepFilling(parameters.bufferedDurationUs / 1000, memory.totalBytesAllocated)
    }
}
