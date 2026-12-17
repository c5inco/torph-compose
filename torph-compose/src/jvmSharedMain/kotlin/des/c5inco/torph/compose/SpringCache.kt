package des.c5inco.torph.compose
// Most overrides in one morph use the same immutable spring. Keep that hit off the LRU lock.
@Volatile private var lastTiming: SpringTiming? = null

internal actual fun MorphEase.Spring.timing(): SpringTiming {
    lastTiming?.let { if (it.spring == this) return it }
    val timing =
        synchronized(settleCache) { settleCache[this] }
            ?: SpringTiming(this).also { synchronized(settleCache) { settleCache[this] = it } }
    lastTiming = timing
    return timing
}

private const val SETTLE_CACHE_MAX = 64

private val settleCache =
    object : LinkedHashMap<MorphEase.Spring, SpringTiming>(SETTLE_CACHE_MAX, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<MorphEase.Spring, SpringTiming>
        ): Boolean = size > SETTLE_CACHE_MAX
    }
