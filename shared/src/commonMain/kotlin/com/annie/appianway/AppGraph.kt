package com.annie.appianway

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.annie.appianway.data.KeyValueStore
import com.annie.appianway.data.MapImport
import com.annie.appianway.data.MapRepository
import com.annie.appianway.location.MyLocation
import com.annie.appianway.map.MapTextSize
import com.annie.appianway.map.TileLoader
import com.annie.appianway.mapsource.BaseMaps
import com.annie.appianway.mapsource.BundledMapSources
import com.annie.appianway.mapsource.ImportedMapSources
import com.annie.appianway.mapsource.MapSource
import com.annie.appianway.mapsource.WorldPicture
import com.annie.appianway.model.MapDocument
import com.annie.appianway.offline.OfflineEstimator
import com.annie.appianway.offline.OfflineMaps
import com.annie.appianway.platform.HttpPurpose
import com.annie.appianway.platform.PickedFile
import com.annie.appianway.platform.PlatformServices
import com.annie.appianway.platform.refusingWhen
import com.annie.appianway.search.PlaceSearch
import com.annie.appianway.sync.ServerSync
import com.annie.appianway.sync.SyncDevice
import com.annie.appianway.ui.theme.ThemeMode
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class AppGraph private constructor(val platform: PlatformServices) {

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    val repository = MapRepository(platform.store, scope)

    val settings = AppSettings(platform.store)

    private fun http(purpose: HttpPurpose): HttpClient = platform.createHttpClient(purpose).refusingWhen { offlineMode }

    private val offlineHttp by lazy { http(HttpPurpose.OfflineTiles) }

    val offline = OfflineMaps(
        files = platform.offlineFiles,
        store = platform.store,
        scope = scope,
        mapSources = { mapSources },
        createHttpClient = { offlineHttp },
        background = platform.backgroundDownloads,
        networkAllowed = { !offlineMode },
    )

    val offlineMode: Boolean get() = offline.available && settings.offlineMode

    fun setOfflineMode(on: Boolean) {
        if (on == settings.offlineMode) return
        settings.updateOfflineMode(on)
        offline.networkAccessChanged()
        tiles.networkAccessChanged()
        sync.networkAccessChanged()
        if (on) {
            scope.launch(Dispatchers.Default) {
                platform.closeIdleConnections()
                delay(CLOSE_AGAIN_AFTER_MILLIS)
                platform.closeIdleConnections()
            }
        }
    }

    val sync: ServerSync by lazy {
        ServerSync(
            repository = repository,
            store = platform.store,
            secrets = platform.secrets,
            createHttpClient = { http(HttpPurpose.Sync) },
            scope = scope,
            device = SyncDevice(
                clientName = platform.syncClientName,
                hostedAt = platform.hostedAt,
                hasBaseMap = { id -> mapSources.any { it.id == id } },
                defaultBaseMapId = { defaultBaseMapId },
            ),
            networkAllowed = { !offlineMode },
        )
    }

    val offlineEstimator = OfflineEstimator(
        http = { offlineHttp },
        layerOf = { layerId -> mapSources.firstNotNullOfOrNull { source -> source.layers.firstOrNull { it.id == layerId } } },
    )

    val tiles: TileLoader by lazy {
        TileLoader(
            http(HttpPurpose.Tiles),
            scope,
            isOnline = { platform.isOnline },
            offline = offline.takeIf { it.available },
            networkAllowed = { !offlineMode },
            opaqueFailures = platform.restrictsCrossOriginRequests,
            builtIn = WorldPicture.tiles,
        )
    }

    val places: PlaceSearch by lazy { PlaceSearch(http(HttpPurpose.Api)) }

    val myLocation = MyLocation(platform.location, settings)

    val importedSources = ImportedMapSources(platform.store)

    val baseMaps = BaseMaps(platform.store, importedSources)

    val mapSources: List<MapSource> get() = baseMaps.sources

    var mapSourceProblems: List<String> by mutableStateOf(emptyList())
        private set

    var mapSourcesLoaded: Boolean by mutableStateOf(false)
        private set

    private val loadingMapSources = Mutex()

    suspend fun loadMapSources() {
        if (mapSourcesLoaded) return
        loadingMapSources.withLock {
            if (mapSourcesLoaded) return
            val result = BundledMapSources.load()
            mapSourceProblems = result.problems
            baseMaps.builtInRead(result.sources)
            mapSourcesLoaded = true
        }
    }

    fun mapSource(id: String): MapSource = baseMaps.find(id) ?: defaultMapSource

    val defaultMapSource: MapSource get() = mapSources.firstOrNull() ?: WorldPicture.source

    val defaultBaseMapId: String get() = mapSources.firstOrNull()?.id ?: MapDocument.DEFAULT_BASE_MAP_ID

    val baseMapTroubleSetAside = mutableStateListOf<String>()

    internal var askedForLocalNetwork = false

    val creditsShown = mutableStateListOf<String>()

    suspend fun importMap(file: PickedFile): MapImport = repository.importFile(
        file,
        hasBaseMap = { id -> mapSources.any { it.id == id } },
        defaultBaseMapId = defaultBaseMapId,
    )

    init {
        sync.start()
        platform.whenConnected { sync.connectionRegained() }
    }

    companion object {
        private const val CLOSE_AGAIN_AFTER_MILLIS = 3_000L

        private var instance: AppGraph? = null

        fun get(platform: PlatformServices): AppGraph = instance ?: AppGraph(platform).also { instance = it }
    }
}

class AppSettings(private val store: KeyValueStore) {

    var mapTextSize: MapTextSize by mutableStateOf(
        runCatching { store.read(KEY_TEXT_SIZE)?.let { MapTextSize.valueOf(it) } }.getOrNull() ?: MapTextSize.Medium,
    )
        private set

    var imperialUnits: Boolean by mutableStateOf(runCatching { store.read(KEY_UNITS) }.getOrNull() == "imperial")
        private set

    var offlineMode: Boolean by mutableStateOf(runCatching { store.read(KEY_OFFLINE_MODE) }.getOrNull() == "on")
        private set

    fun updateOfflineMode(value: Boolean) {
        offlineMode = value
        runCatching { store.write(KEY_OFFLINE_MODE, if (value) "on" else "off") }
    }

    var themeMode: ThemeMode by mutableStateOf(ThemeMode.fromStored(runCatching { store.read(KEY_THEME) }.getOrNull()))
        private set

    fun updateThemeMode(value: ThemeMode) {
        themeMode = value
        runCatching { store.write(KEY_THEME, value.storedName) }
    }

    fun updateMapTextSize(value: MapTextSize) {
        mapTextSize = value
        runCatching { store.write(KEY_TEXT_SIZE, value.name) }
    }

    var showMyLocation: Boolean by mutableStateOf(runCatching { store.read(KEY_MY_LOCATION) }.getOrNull() != "off")
        private set

    var locationPermissionAsked: Boolean = runCatching { store.read(KEY_LOCATION_ASKED) }.getOrNull() == "yes"
        private set

    fun updateImperialUnits(value: Boolean) {
        imperialUnits = value
        runCatching { store.write(KEY_UNITS, if (value) "imperial" else "metric") }
    }

    fun updateShowMyLocation(value: Boolean) {
        showMyLocation = value
        runCatching { store.write(KEY_MY_LOCATION, if (value) "on" else "off") }
    }

    fun markLocationPermissionAsked() {
        locationPermissionAsked = true
        runCatching { store.write(KEY_LOCATION_ASKED, "yes") }
    }

    private companion object {
        const val KEY_TEXT_SIZE = "setting_map_text_size"
        const val KEY_UNITS = "setting_units"
        const val KEY_THEME = "setting_theme"
        const val KEY_MY_LOCATION = "setting_my_location"
        const val KEY_LOCATION_ASKED = "setting_location_asked"
        const val KEY_OFFLINE_MODE = "setting_offline_mode"
    }
}
