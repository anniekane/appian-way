package com.annie.appianway.sync

//ways of reaching server from app
object Transport {

    fun isEncrypted(address: String): Boolean = address.startsWith("https://", ignoreCase = true) || hostOf(address).let(::isThisMachine)

    fun isAllowed(address: String): Boolean = when {
        address.startsWith("https://", ignoreCase = true) -> true
        address.startsWith("http://", ignoreCase = true) -> isOnLocalNetwork(hostOf(address))
        else -> false
    }

    fun hostOf(address: String): String {
        val authority = address.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
        val host = if (authority.startsWith("[")) authority.substringAfter('[').substringBefore(']') else authority.substringBeforeLast(':', authority).ifEmpty { authority }
        return host.lowercase().removeSuffix(".")
    }

    private fun isThisMachine(host: String): Boolean = host == "localhost" || host == "::1" || ipv4(host)?.let { it[0] == 127 } == true

    fun isOnLocalNetwork(host: String): Boolean {
        if (host.isEmpty()) return false
        if (isThisMachine(host)) return true
        ipv4(host)?.let { return isPrivate(it) }
        if (':' in host) return isPrivateIpv6(host)
        if (host.all { it.isDigit() || it == '.' || it == 'x' || it in 'a'..'f' } && host.first().isDigit()) return false
        if ('.' !in host) return host.any { it.isLetter() } // "nas" "raspberrypi" etc.
        return LOCAL_SUFFIXES.any { host.endsWith(it) }
    }

    private fun ipv4(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val numbers = IntArray(4)
        for ((index, part) in parts.withIndex()) {
            if (part.isEmpty() || part.length > 3 || !part.all { it.isDigit() } || (part.length > 1 && part[0] == '0')) return null
            numbers[index] = part.toInt().also { if (it > 255) return null }
        }
        return numbers
    }

    private fun isPrivate(address: IntArray): Boolean {
        val (a, b) = address
        return a == 10 || a == 127 ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) ||
            (a == 169 && b == 254) || 
            (a == 100 && b in 64..127)
    }

    private fun isPrivateIpv6(host: String): Boolean {
        val address = host.substringBefore('%')
        if (address.startsWith("::ffff:") && '.' in address) return ipv4(address.removePrefix("::ffff:"))?.let(::isPrivate) == true
        val first = address.substringBefore(':').ifEmpty { return address == "::1" }
        val leading = first.toIntOrNull(16) ?: return false
        if (first.length > 4) return false
        return (leading and 0xfe00) == 0xfc00 || 
            (leading and 0xffc0) == 0xfe80 
    }

    private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home", ".home.arpa", ".internal", ".localdomain", ".localhost")

    const val REFUSED =
        "This server answers without encryption (http://), and is not on the network this device is on. The app does not sign in that way. Whoever runs the server can give it HTTPS. If attempting to run a server on your network at home, use the address it has there."
}
