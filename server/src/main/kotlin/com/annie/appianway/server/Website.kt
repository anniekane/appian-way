package com.annie.appianway.server

import io.ktor.http.ContentType
import io.ktor.http.content.EntityTagVersion
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.versions
import io.ktor.http.defaultForFilePath
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.jvm.javaio.toByteReadChannel
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.net.JarURLConnection
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

// Website: web version of the app hosted by server
internal class Website private constructor(private val find: (String) -> Found?) {

    private class Found(val file: String, val stamp: String, val open: () -> InputStream) //file when found
    private class Measured(val stamp: String, val tag: String, val length: Long, val policy: String?) //file data
    class Served(val content: OutgoingContent, val policy: String?) //website file

    private val measured = ConcurrentHashMap<String, Measured>()

    fun page(path: String): Served? {
        val name = path.ifEmpty { INDEX }
        val found = find(name) ?: return null
        val known = measured[found.file]?.takeIf { it.stamp == found.stamp }
            ?: measure(name, found).also { measured[found.file] = it }
        val content = Page(ContentType.defaultForFilePath(name), known.length, found.open).apply {
            versions = listOf(EntityTagVersion(known.tag))
        }
        return Served(content, known.policy)
    }

    private fun measure(name: String, found: Found): Measured {
        val digest = MessageDigest.getInstance("SHA-256")
        val isPage = name.endsWith(".html", ignoreCase = true) || name.endsWith(".htm", ignoreCase = true)
        val kept = java.io.ByteArrayOutputStream()
        var length = 0L
        found.open().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
                length += read
                if (isPage && length <= MAX_PAGE_BYTES) kept.write(buffer, 0, read)
            }
        }
        val tag = digest.digest().take(16).joinToString("") { "%02x".format(it) }
        val policy = if (isPage) policyFor(if (length <= MAX_PAGE_BYTES) kept.toString(Charsets.UTF_8) else "") else null
        return Measured(found.stamp, tag, length, policy)
    }

    private class Page(
        override val contentType: ContentType,
        override val contentLength: Long,
        private val open: () -> InputStream,
    ) : OutgoingContent.ReadChannelContent() {
        override fun readFrom(): ByteReadChannel = open().toByteReadChannel()
    }

    companion object {
        private const val INDEX = "index.html"

        private const val MAX_PAGE_BYTES = 1024 * 1024

        private val SCRIPT = Regex("""<script\b([^>]*)>(.*?)</script\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val HAS_SOURCE = Regex("""\bsrc\s*=""", RegexOption.IGNORE_CASE)

        internal fun policyFor(page: String): String {
            val hashes = SCRIPT.findAll(page)
                .filter { !HAS_SOURCE.containsMatchIn(it.groupValues[1]) && it.groupValues[2].isNotBlank() }
                .map { script ->
                    val text = script.groupValues[2].replace("\r\n", "\n").replace('\r', '\n')
                    "'sha256-" + Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))) + "'"
                }
                .distinct()
                .joinToString("") { " $it" }
            return listOf(
                "default-src 'none'",
                "script-src 'self' 'wasm-unsafe-eval'$hashes",
                "style-src 'self' 'unsafe-inline'",
                "img-src 'self' data: blob:",
                "font-src 'self' data:",
                "connect-src * data: blob:",
                "worker-src 'self' blob:",
                "manifest-src 'self'",
                "base-uri 'none'",
                "form-action 'none'",
                "frame-ancestors 'none'",
            ).joinToString("; ")
        }

        const val BUNDLED = "web"

        fun inFolder(folder: File): Website {
            val root = folder.canonicalFile
            return Website { name ->
                val plain = name.split('/').none { part -> part.isEmpty() || part.startsWith(".") || part.any { it == '\\' || it == ':' || it.isISOControl() } }
                val file = if (plain) runCatching { File(root, name).canonicalFile }.getOrNull() else null
                val hidden = file != null && file.startsWith(root) && file.relativeTo(root).invariantSeparatorsPath.split('/').any { it.startsWith(".") }
                if (file == null || !file.startsWith(root) || hidden || !file.isFile) null
                else Found(file.path, "${file.lastModified()}:${file.length()}") { file.inputStream() }
            }
        }

        fun bundled(loader: ClassLoader = Website::class.java.classLoader): Website? {
            val index = loader.getResource("$BUNDLED/$INDEX") ?: return null
            val names: List<String> = when (index.protocol) {
                "jar" -> (index.openConnection() as JarURLConnection).jarFile.entries().asSequence()
                    .filter { !it.isDirectory && it.name.startsWith("$BUNDLED/") }
                    .map { it.name.removePrefix("$BUNDLED/") }
                    .toList()
                "file" -> File(index.toURI()).parentFile.let { root ->
                    root.walkTopDown().filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath }.toList()
                }
                else -> return null
            }
            val files = names.associateWith { name ->
                Found(name, "packed") { loader.getResourceAsStream("$BUNDLED/$name") ?: throw FileNotFoundException("$BUNDLED/$name") }
            }
            return Website { files[it] }
        }
    }
}
