package io.github.colonelpanic8.freefall.skydive

import kotlinx.coroutines.channels.Channel
import org.webrtc.VideoFrame
import java.io.Closeable

internal interface ScreenPeer : Closeable {
    val events: Channel<String>
    val connected: Boolean
    val mediaStats: SkydiveMediaStats?

    fun sampleMedia()

    fun listen(enabled: Boolean)

    fun frame(frame: VideoFrame)

    fun send(text: String): Boolean
}
