package app.tripgator.core.nav

/**
 * Reads the part after "geo:" of a link. Links come from other apps and web pages, so everything in them is
 * untrusted: coordinates must be real, and the label is shortened and stripped of control characters.
 */
object GeoLink {
    private const val MAX_LABEL = 60
    private const val NUM = """(-?\d{1,3}(?:\.\d{1,15})?)"""
    private val query = Regex("""q=$NUM,\s*$NUM(?![\d.])""")
    private val head = Regex("""^$NUM,\s*$NUM(?![\d.])""")
    private val name = Regex("""\(([^)]+)\)""")

    data class Place(val at: LatLon, val label: String?)

    fun parse(ssp: String): Place? {
        if (ssp.length > 2_000) return null
        val m = query.find(ssp) ?: head.find(ssp) ?: return null
        val lat = m.groupValues[1].toDouble()
        val lon = m.groupValues[2].toDouble()
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || (lat == 0.0 && lon == 0.0)) return null
        val label = name.find(ssp)?.groupValues?.get(1)
            ?.filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }
            ?.trim()?.take(MAX_LABEL)?.ifBlank { null }
        return Place(LatLon(lat, lon), label)
    }
}
