package io.github.ray.greatpowers.shared.map

/**
 * Parses a map.json path (`M x y l dx dy … z`, integer coordinates, possibly several
 * subpaths) into closed rings of absolute vertices `x0, y0, x1, y1, …`. A closing vertex equal
 * to the first one is dropped.
 */
fun parseMapPath(d: String): List<IntArray> {
    val rings = mutableListOf<IntArray>()
    val ring = IntList()
    var i = 0
    var cmd = ' '
    var x = 0
    var y = 0
    var startX = 0
    var startY = 0

    fun finishRing() {
        if (ring.size >= 6) {
            if (ring[0] == ring[ring.size - 2] && ring[1] == ring[ring.size - 1]) ring.dropLast(2)
            rings += ring.toIntArray()
        }
        ring.clear()
    }

    fun readInt(): Int {
        while (i < d.length && (d[i] == ' ' || d[i] == ',' || d[i] == '\n')) i++
        val start = i
        if (i < d.length && (d[i] == '-' || d[i] == '+')) i++
        while (i < d.length && d[i].isDigit()) i++
        require(i > start) { "bad map path near index $start" }
        return d.substring(start, i).toInt()
    }

    while (i < d.length) {
        val c = d[i]
        when {
            c == ' ' || c == ',' || c == '\n' -> i++
            c.isLetter() -> {
                cmd = c
                i++
                if (c == 'z' || c == 'Z') {
                    finishRing()
                    x = startX
                    y = startY
                }
            }
            else -> {
                val a = readInt()
                val b = readInt()
                when (cmd) {
                    'M' -> {
                        finishRing()
                        x = a; y = b
                        startX = x; startY = y
                        ring.add(x, y)
                        cmd = 'L'
                    }
                    'm' -> {
                        finishRing()
                        x += a; y += b
                        startX = x; startY = y
                        ring.add(x, y)
                        cmd = 'l'
                    }
                    'L' -> { x = a; y = b; ring.add(x, y) }
                    'l' -> { x += a; y += b; ring.add(x, y) }
                    else -> error("unsupported map path command '$cmd'")
                }
            }
        }
    }
    finishRing()
    return rings
}

private class IntList {
    private var data = IntArray(256)
    var size = 0
        private set

    operator fun get(i: Int) = data[i]

    fun add(a: Int, b: Int) {
        if (size + 2 > data.size) data = data.copyOf(data.size * 2)
        data[size++] = a
        data[size++] = b
    }

    fun dropLast(n: Int) {
        size -= n
    }

    fun clear() {
        size = 0
    }

    fun toIntArray(): IntArray = data.copyOf(size)
}
