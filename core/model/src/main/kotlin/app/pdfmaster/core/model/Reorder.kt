package app.pdfmaster.core.model

/**
 * Move one item to another index, returning a new list.
 *
 * A page must survive every drag: out-of-range indices are clamped rather than
 * throwing or dropping, so a gesture that ends over nothing simply leaves the
 * list as it was. The result always has the same items as the input.
 */
fun <T> List<T>.moveItem(from: Int, to: Int): List<T> {
    if (isEmpty()) return this
    val fromIndex = from.coerceIn(0, lastIndex)
    val toIndex = to.coerceIn(0, lastIndex)
    if (fromIndex == toIndex) return this
    val mutable = toMutableList()
    val item = mutable.removeAt(fromIndex)
    mutable.add(toIndex, item)
    return mutable
}

/**
 * Puts [items] in at [index], clamped to the list, so "insert after the last
 * page" and a stale index both land somewhere real instead of throwing.
 */
fun <T> List<T>.insertAt(index: Int, items: List<T>): List<T> {
    if (items.isEmpty()) return this
    val at = index.coerceIn(0, size)
    return subList(0, at) + items + subList(at, size)
}

/**
 * Untangles a double-sided document scanned as two passes: every front in
 * order, then every back as the stack came out — last back first.
 *
 * With fronts 1 3 5 and backs 6 4 2 the list arrives as 1 3 5 6 4 2 and comes
 * out 1 2 3 4 5 6. The same rule as Stirling-PDF's duplex sort: take one from
 * the front of the list and one from the back, in turn; an odd page out is a
 * front with no back and goes last.
 */
fun <T> List<T>.duplexInterleave(): List<T> {
    val out = ArrayList<T>(size)
    for (i in 0 until size / 2) {
        out += this[i]
        out += this[size - 1 - i]
    }
    if (size % 2 == 1) out += this[size / 2]
    return out
}
