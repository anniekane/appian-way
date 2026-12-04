package com.annie.appianway.geo

import kotlin.math.abs

data class LatLon(val lat: Double, val lon: Double)

// Turns commonly pasted formats of coordinates into [LatLon]
// UTIL created by Claude Opus 5.5

/**
 * Supported:
 *  - decimal degrees: `40.7128, -74.0060` ; `40.7128 -74.0060` ; `40.7128N 74.0060W` ; `N 40.7128, W 74.0060`
 *  - degrees + decimal minutes: `40° 42.768' N, 74° 0.36' W` ; `40 42.768 N 74 0.36 W`
 *  - degrees, minutes, seconds: `40°42'46.1"N 74°00'21.6"W` ; `40 42 46 N 74 0 21 W` ; `-33°51'25", 151°12'55"`
 *  - labeled pairs: `lat: 40.7128, lng: -74.0060`
 *  - decimal commas, as much of the world writes them: `45,4 9,1` ; `45,4; 9,1`
 *  - `geo:` URIs and map links that embed a position (`…/@40.7128,-74.0060,15z`, `?q=40.7128,-74.0060`, `!3d…!4d…`)
 */
object CoordinateParser {

    fun parse(input: String): LatLon? {
        val text = input.trim()
        if (text.isEmpty() || text.length > 2000) return null

        parseLink(text)?.let { return it }
        if (text.length > 80) return null

        val cleaned = normalize(withDecimalPoints(text)) ?: return null
        val tokens = tokenize(cleaned) ?: return null
        return interpret(tokens)
    }

    private val decimalCommaPair = Regex("""^\s*([-+]?\d{1,3},\d+)\s*[ ;]\s*([-+]?\d{1,3},\d+)\s*$""")

    private fun withDecimalPoints(text: String): String {
        val pair = decimalCommaPair.find(text) ?: return text
        return pair.groupValues[1].replace(',', '.') + " " + pair.groupValues[2].replace(',', '.')
    }

    private const val NUM = """(-?\d{1,3}(?:\.\d+)?)"""
    private val geoUri = Regex("""^geo:\s*$NUM\s*,\s*$NUM""", RegexOption.IGNORE_CASE)
    private val placePin = Regex("""!3d$NUM!4d$NUM""")
    private val queryParam = Regex(
        """[?&](?:q|ll|sll|query|destination|daddr|center|loc|coordinate)=(?:loc:)?$NUM(?:,|%2C)\+?$NUM""",
        RegexOption.IGNORE_CASE,
    )
    private val atViewport = Regex("""@$NUM,$NUM""")

    private fun parseLink(text: String): LatLon? {
        geoUri.find(text)?.let { geo ->
            return queryParam.find(text)?.toLatLon()?.takeIf { geo.groupValues[1].toDoubleOrNull() == 0.0 && geo.groupValues[2].toDoubleOrNull() == 0.0 }
                ?: geo.toLatLon()
        }
        val looksLikeLink = text.contains("://") || text.startsWith("www.", ignoreCase = true) ||
            text.startsWith("maps.", ignoreCase = true)
        if (!looksLikeLink) return null
        placePin.find(text)?.toLatLon()?.let { return it }
        queryParam.find(text)?.toLatLon()?.let { return it }
        atViewport.find(text)?.toLatLon()?.let { return it }
        return null
    }

    private fun MatchResult.toLatLon(): LatLon? {
        val lat = groupValues[1].toDoubleOrNull() ?: return null
        val lon = groupValues[2].toDoubleOrNull() ?: return null
        return validated(lat, lon)
    }

    private val labels = Regex("""\b(LATITUDE|LONGITUDE|LAT|LONG|LNG|LON)\b\s*[:=]?""")

    private fun normalize(text: String): String? {
        val sb = StringBuilder(text.length)
        for (c in text.uppercase()) {
            sb.append(
                when (c) {
                    '′', '’', '‘', 'ʹ', '´', '`' -> '\''
                    '″', '”', '“', 'ʺ' -> '"'
                    'º', '˚', '∘' -> '°'
                    '−' -> '-'
                    '(', ')', '[', ']', '{', '}' -> ' '
                    '，' -> ','
                    else -> c
                },
            )
        }
        val stripped = labels.replace(sb, " ")
        for (c in stripped) {
            val ok = c.isDigit() || c.isWhitespace() || c in ".,;:+-°'\"NSEW"
            if (!ok) return null
        }
        return stripped
    }

    private sealed interface Token
    private data class Num(val value: Double, val negative: Boolean, val hasFraction: Boolean) : Token
    private data class Hemi(val letter: Char) : Token

    private fun tokenize(s: String): List<Token>? {
        val out = ArrayList<Token>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == 'N' || c == 'S' || c == 'E' || c == 'W' -> {
                    out += Hemi(c); i++
                }
                c.isDigit() || (c == '.' && i + 1 < s.length && s[i + 1].isDigit()) ||
                    ((c == '-' || c == '+') && isSignAt(s, i)) -> {
                    var j = i
                    var negative = false
                    if (s[j] == '-' || s[j] == '+') {
                        negative = s[j] == '-'; j++
                    }
                    val start = j
                    while (j < s.length && s[j].isDigit()) j++
                    var hasFraction = false
                    if (j < s.length && s[j] == '.' && j + 1 < s.length && s[j + 1].isDigit()) {
                        hasFraction = true
                        j++
                        while (j < s.length && s[j].isDigit()) j++
                    }
                    val value = s.substring(start, j).toDoubleOrNull() ?: return null
                    out += Num(value, negative, hasFraction)
                    i = j
                }
                else -> i++ 
            }
        }
        return out
    }

    private fun isSignAt(s: String, i: Int): Boolean {
        if (i + 1 >= s.length) return false
        val next = s[i + 1]
        if (!(next.isDigit() || next == '.')) return false
        var p = i - 1
        while (p >= 0 && s[p] == ' ') p--
        if (p < 0) return true
        val prev = s[p]
        return if (p == i - 1) !(prev.isDigit() || prev == '°' || prev == '\'' || prev == '"') else true
    }

    private fun interpret(tokens: List<Token>): LatLon? {
        val hemis = tokens.filterIsInstance<Hemi>()
        val nums = tokens.filterIsInstance<Num>()
        if (nums.size !in setOf(2, 4, 6)) return null

        return when (hemis.size) {
            0 -> {
                val half = nums.size / 2
                val a = toDegrees(nums.subList(0, half), null) ?: return null
                val b = toDegrees(nums.subList(half, nums.size), null) ?: return null
                if (abs(a) > 90.0 && abs(b) <= 90.0) validated(b, a) else validated(a, b)
            }
            2 -> {
                val groups = splitByHemisphere(tokens) ?: return null
                var lat: Double? = null
                var lon: Double? = null
                for ((letter, groupNums) in groups) {
                    val value = toDegrees(groupNums, letter) ?: return null
                    if (letter == 'N' || letter == 'S') {
                        if (lat != null) return null
                        lat = value
                    } else {
                        if (lon != null) return null
                        lon = value
                    }
                }
                validated(lat ?: return null, lon ?: return null)
            }
            else -> null
        }
    }

    private fun splitByHemisphere(tokens: List<Token>): List<Pair<Char, List<Num>>>? {
        val prefix = tokens.first() is Hemi
        val suffix = tokens.last() is Hemi
        if (prefix == suffix) return null
        val ordered = if (prefix) tokens else tokens.asReversed()
        val result = ArrayList<Pair<Char, List<Num>>>()
        var currentLetter: Char? = null
        var current = ArrayList<Num>()
        for (t in ordered) {
            when (t) {
                is Hemi -> {
                    currentLetter?.let { result += it to current }
                    currentLetter = t.letter
                    current = ArrayList()
                }
                is Num -> current += t
            }
        }
        currentLetter?.let { result += it to current }
        if (result.size != 2) return null
        return result.map { (letter, list) ->
            if (list.isEmpty() || list.size > 3) return null
            letter to (if (prefix) list else list.asReversed())
        }
    }

    private fun toDegrees(parts: List<Num>, hemisphere: Char?): Double? {
        if (parts.isEmpty() || parts.size > 3) return null
        val d = parts[0]
        var value = d.value
        if (parts.size >= 2) {
            val m = parts[1]
            if (d.hasFraction || m.negative || m.value >= 60.0) return null
            value += m.value / 60.0
            if (parts.size == 3) {
                val s = parts[2]
                if (m.hasFraction || s.negative || s.value >= 60.0) return null
                value += s.value / 3600.0
            }
        }
        val negative = when (hemisphere) {
            null -> d.negative
            'S', 'W' -> true
            else -> false
        }
        return if (negative) -value else value
    }

    private fun validated(lat: Double, lon: Double): LatLon? {
        if (lat.isNaN() || lon.isNaN()) return null
        if (lat < -90.0 || lat > 90.0 || lon < -180.0 || lon > 180.0) return null
        return LatLon(lat, lon)
    }
}
