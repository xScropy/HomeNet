package net.homenet.core

/**
 * Without Shizuku the system gives a Wi-Fi total and a mobile total per hour, not which network. While our service
 * runs it samples the same system counters at every network change, which says how to divide those totals.
 */
class Attribution {
    data class Sample(val timeMs: Long, val key: String?, val counter: Bytes)

    companion object {
        /** Bytes between two samples of one transport, spread over the hours between them. */
        fun between(a: Sample, b: Sample): List<Pair<Long, Bytes>> {
            if (b.timeMs <= a.timeMs) return emptyList()
            // Counters start again from zero after a restart.
            val d = if (b.counter.rx < a.counter.rx || b.counter.tx < a.counter.tx) b.counter else b.counter - a.counter
            if (d.total == 0L) return emptyList()
            return NetstatsDump.split(a.timeMs / 1000, maxOf(1, (b.timeMs - a.timeMs) / 1000), d)
        }

        /**
         * Divides [total] (the system's figure, always kept exact) among the networks [observed] in that hour.
         * What was not observed goes to [unknown], unless the service watched the whole hour and saw one network.
         */
        fun divide(total: Bytes, observed: Map<String, Bytes>, wholeHour: Boolean, unknown: String): Map<String, Bytes> {
            if (total.total == 0L) return emptyMap()
            val seen = observed.filterValues { it.total > 0 }
            if (seen.isEmpty()) return mapOf(unknown to total)
            if (wholeHour && seen.size == 1) return mapOf(seen.keys.first() to total)
            val sum = seen.values.fold(Bytes(), Bytes::plus)
            val gap = total - sum
            // Small differences are rounding between the two counters, not another network.
            val close = gap.total <= maxOf(1_000_000L, total.total / 50)
            val out = LinkedHashMap<String, Bytes>()
            fun scale(part: Long, of: Long, to: Long) = if (of == 0L) 0L else (part.toDouble() / of * to).toLong()
            for ((k, v) in seen) out[k] =
                if (close || sum.rx > total.rx || sum.tx > total.tx) Bytes(
                    if (close || sum.rx > total.rx) scale(v.rx, sum.rx, total.rx) else v.rx,
                    if (close || sum.tx > total.tx) scale(v.tx, sum.tx, total.tx) else v.tx) else v
            val rest = total - out.values.fold(Bytes(), Bytes::plus)
            if (rest.total > 0) {
                val to = if (close) seen.maxBy { it.value.total }.key else unknown
                out.merge(to, rest, Bytes::plus)
            }
            return out
        }
    }
}
