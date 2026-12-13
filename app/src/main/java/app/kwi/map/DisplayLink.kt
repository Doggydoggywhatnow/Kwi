// Port of Shared/Utility/DisplayLink.swift: per-frame callbacks using Choreographer

package app.kwi.map

import android.view.Choreographer

class DisplayLink private constructor() : Choreographer.FrameCallback {
    enum class AnimationId { panSmoothing, zoomSmoothing, rotateScreenSmoothing, screenPanningInertia, pinDragScroll, blink, gpxTrack, other }

    private val blocks = LinkedHashMap<AnimationId, () -> Unit>()
    private var running = false
    private var lastFrame = 0L

    /** Duration of the last frame in seconds */
    var duration: Double = 1.0 / 60
        private set

    fun add(id: AnimationId, block: () -> Unit) {
        blocks[id] = block
        if (!running) {
            running = true
            lastFrame = 0
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun remove(id: AnimationId) {
        blocks.remove(id)
    }

    fun has(id: AnimationId) = blocks.containsKey(id)

    override fun doFrame(frameTimeNanos: Long) {
        if (lastFrame != 0L) duration = (frameTimeNanos - lastFrame) / 1e9
        lastFrame = frameTimeNanos
        for (b in blocks.values.toList()) b()
        if (blocks.isEmpty()) {
            running = false
        } else {
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    companion object {
        val shared = DisplayLink()

        fun now(): Double = System.nanoTime() / 1e9
    }
}
