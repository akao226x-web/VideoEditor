package com.example.videoeditor

/** Speed ramps: maps between time in the piece (after speed change) and time in the source. Pure, so it can be tested. */
internal object Pacing {
    fun srcFromLocal(localMs: Long, lengthMs: Long, spanMs: Long, speed: Float, velocity: Int): Long {
        if (velocity == 0 || spanMs <= 0) return (localMs * speed).toLong()
        val prof = Velocity.profile(velocity)
        val f = (localMs.toFloat() / lengthMs.coerceAtLeast(1)).coerceIn(0f, 1f) * 16
        val i = f.toInt().coerceAtMost(15)
        var acc = 0f
        for (j in 0 until i) acc += prof[j]
        acc += prof[i] * (f - i)
        return (acc / 16f * spanMs).toLong()
    }

    fun localFromSrc(srcMs: Long, lengthMs: Long, spanMs: Long, speed: Float, velocity: Int): Long {
        if (velocity == 0 || spanMs <= 0) return (srcMs / speed).toLong()
        val prof = Velocity.profile(velocity)
        val target = (srcMs.toFloat() / spanMs).coerceIn(0f, 1f) * 16
        var j = 0
        var acc = 0f
        while (j < 15 && acc + prof[j] < target) {
            acc += prof[j]
            j++
        }
        val frac = ((target - acc) / prof[j]).coerceIn(0f, 1f)
        return ((j + frac) / 16f * lengthMs).toLong()
    }
}

/** A value read from a curve once per step, so a per-sample caller does not rebuild it for every sample. */
internal class StepCurve(private val stepMs: Long, private val curve: (Long) -> Float) {
    private var step = Long.MIN_VALUE
    private var value = 0f
    var reads = 0
        private set

    fun at(ms: Long): Float {
        val current = ms / stepMs
        if (current != step) {
            step = current
            reads++
            value = curve(current * stepMs)
        }
        return value
    }
}

/** Keeps a value inside [low, high]; a high below low is treated as low, instead of throwing. */
internal fun clampTrim(value: Long, low: Long, high: Long): Long = value.coerceIn(low, maxOf(low, high))

/**
 * The files that no project uses and that are old enough to be removed. A file written within recentMs is kept:
 * it may belong to a project that has not been saved yet.
 */
internal fun unusedMedia(files: Map<String, Long>, used: Set<String>, now: Long, recentMs: Long): List<String> =
    files.filter { (path, modified) -> path !in used && now - modified > recentMs }.keys.toList()

/**
 * A map that keeps only the most recently used entries, so a long session cannot grow it without limit.
 * Evicted values are only dropped, never recycled, because a picture may still be on its way to the screen.
 * getOrPut does not hold the lock while the value is made, so a slow render never blocks the UI thread.
 */
internal class BoundedCache<K, V>(private val limit: Int) {
    private val map = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > limit
    }

    @Synchronized operator fun get(key: K): V? = map[key]
    @Synchronized operator fun set(key: K, value: V) { map[key] = value }
    @Synchronized operator fun contains(key: K): Boolean = map.containsKey(key)

    fun getOrPut(key: K, make: () -> V): V {
        get(key)?.let { return it }
        val made = make()
        set(key, made)
        return made
    }
}
