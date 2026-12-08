package com.fitztv.player

import com.fitztv.data.Channel

/** In-memory hand-off of the zap list to the player (too big for an Intent). */
object PlaybackQueue {
    var channels: List<Channel> = emptyList()
        private set
    var index: Int = 0
    var gameId: String? = null
        private set

    /** Set by "From start": the player rewinds to kick-off once the stream is playing. */
    @Volatile var fromStartPending = false

    /** Opens the player; [host] is the launching Context on Android. Set by the host app. */
    @Volatile var launcher: ((host: Any) -> Unit)? = null

    fun launch(host: Any, channels: List<Channel>, index: Int = 0, gameId: String? = null) {
        if (channels.isEmpty()) return
        this.channels = channels
        this.index = index.coerceIn(0, channels.lastIndex)
        this.gameId = gameId
        launcher?.invoke(host)
    }

    fun replace(channels: List<Channel>, index: Int, gameId: String?) {
        this.channels = channels
        this.index = index.coerceIn(0, (channels.size - 1).coerceAtLeast(0))
        this.gameId = gameId
    }
}
