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
