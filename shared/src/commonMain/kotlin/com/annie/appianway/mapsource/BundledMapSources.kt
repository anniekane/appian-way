package com.annie.appianway.mapsource

import appianway.shared.generated.resources.Res
import kotlinx.coroutines.CancellationException

// base map that comes with the app
object BundledMapSources {
    val FILES = listOf("eox_2016_hybrid.xml")

    private const val DIRECTORY = "files/mapsources"

    fun idOf(file: String): String = file.removeSuffix(".xml")

    suspend fun load(): LoadResult {
        val sources = ArrayList<MapSource>()
        val problems = ArrayList<String>()
        for (file in FILES) {
            try {
                val xml = Res.readBytes("$DIRECTORY/$file").decodeToString()
                sources += MobacMapSourceParser.parse(xml, id = idOf(file))
            } catch (e: MapSourceFormatException) {
                problems += "$file: ${e.message}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problems += "Could not load $file: ${e.message ?: e::class.simpleName}"
            }
        }
        return LoadResult(sources, problems)
    }

    class LoadResult(val sources: List<MapSource>, val problems: List<String>)
}
