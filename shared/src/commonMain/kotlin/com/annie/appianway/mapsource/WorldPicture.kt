package com.annie.appianway.mapsource

import appianway.shared.generated.resources.Res
import com.annie.appianway.map.OfflineTileSource
import com.annie.appianway.map.TileKey
import kotlin.coroutines.cancellation.CancellationException

// base world photo that comes with the app when there's no imagery
// U.S. Geological Survey's National Map ("USGS Imagery Only" base map), public domain
object WorldPicture {
    const val ID = "world_picture"

    const val DEEPEST_LEVEL = 3

    private const val DIRECTORY = "files/worldpicture"

    val source = MapSource(
        id = ID,
        name = "World picture (USGS)",
        urlTemplate = "",
        minZoom = 0,
        maxZoom = DEEPEST_LEVEL,
        tileType = "jpg",
        backgroundColor = 0xFF0B1630,
        viewableTo = MapSource.DEFAULT_MAX_ZOOM,
    )

    internal fun pathOf(z: Int, x: Int, y: Int): String = "$DIRECTORY/$z/$x/$y.jpg"

    val tiles: OfflineTileSource = Tiles { path -> Res.readBytes(path) }

    internal class Tiles(private val readFile: suspend (path: String) -> ByteArray) : OfflineTileSource {

        override suspend fun read(key: TileKey): ByteArray? {
            if (key.sourceId != ID) return null
            val across = 1 shl key.z.coerceIn(0, DEEPEST_LEVEL)
            if (key.z !in 0..DEEPEST_LEVEL || key.x !in 0 until across || key.y !in 0 until across) return NO_TILE
            return try {
                readFile(pathOf(key.z, key.x, key.y))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                NO_TILE
            }
        }

        override fun mayHave(key: TileKey): Boolean = key.sourceId == ID
    }

    private val NO_TILE = ByteArray(0)
}
