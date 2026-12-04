package com.annie.appianway.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

object AppIcons {
    val ArrowBack by icon(SymbolPaths.ARROW_BACK, autoMirror = true)
    val ArrowForward by icon(SymbolPaths.ARROW_BACK, autoMirror = true, flipped = true)
    val Close by icon(SymbolPaths.CLOSE)
    val Search by icon(SymbolPaths.SEARCH)
    val MoreVert by icon(SymbolPaths.MORE_VERT)
    val Add by icon(SymbolPaths.ADD)
    val Remove by icon(SymbolPaths.REMOVE)
    val Check by icon(SymbolPaths.CHECK)
    val Delete by icon(SymbolPaths.DELETE)
    val Edit by icon(SymbolPaths.EDIT)
    val Layers by icon(SymbolPaths.LAYERS)
    val AddLocation by icon(SymbolPaths.ADD_LOCATION)
    val LocationOn by icon(SymbolPaths.LOCATION_ON)
    val Directions by icon(SymbolPaths.DIRECTIONS)
    val Undo by icon(SymbolPaths.UNDO, autoMirror = true)
    val Redo by icon(SymbolPaths.REDO, autoMirror = true)
    val ContentCopy by icon(SymbolPaths.CONTENT_COPY)
    val ZoomOutMap by icon(SymbolPaths.ZOOM_OUT_MAP)
    val ExpandMore by icon(SymbolPaths.EXPAND_MORE)
    val ExpandLess by icon(SymbolPaths.EXPAND_LESS)
    val ChevronRight by icon(SymbolPaths.CHEVRON_RIGHT, autoMirror = true)
    val Map by icon(SymbolPaths.MAP)
    val Info by icon(SymbolPaths.INFO)
    val Error by icon(SymbolPaths.ERROR)
    val OpenWith by icon(SymbolPaths.OPEN_WITH)
    val ArrowUpward by icon(SymbolPaths.ARROW_UPWARD)
    val ArrowDownward by icon(SymbolPaths.ARROW_DOWNWARD)
    val CloudOff by icon(SymbolPaths.CLOUD_OFF)
    val PinDrop by icon(SymbolPaths.PIN_DROP)
    val MyLocation by icon(SymbolPaths.MY_LOCATION)
    val TravelExplore by icon(SymbolPaths.TRAVEL_EXPLORE)
    val Visibility by icon(SymbolPaths.VISIBILITY)
    val VisibilityOff by icon(SymbolPaths.VISIBILITY_OFF)
    val Settings by icon(SymbolPaths.SETTINGS)
    val History by icon(SymbolPaths.HISTORY)
    val Upload by icon(SymbolPaths.UPLOAD)
    val Download by icon(SymbolPaths.DOWNLOAD)
    val Pause by icon(SymbolPaths.PAUSE)
    val PlayArrow by icon(SymbolPaths.PLAY_ARROW)
    val DownloadForOffline by icon(SymbolPaths.DOWNLOAD_FOR_OFFLINE)
    val OfflinePin by icon(SymbolPaths.OFFLINE_PIN)
    val LassoSelect by icon(SymbolPaths.LASSO_SELECT)
    val Circle by icon(SymbolPaths.CIRCLE)
    val CheckCircle by icon(SymbolPaths.CHECK_CIRCLE)
    val Sync by icon(SymbolPaths.SYNC)
    val Cloud by icon(SymbolPaths.CLOUD)
    val CloudDone by icon(SymbolPaths.CLOUD_DONE)
    val CloudUpload by icon(SymbolPaths.CLOUD_UPLOAD)
    val CloudDownload by icon(SymbolPaths.CLOUD_DOWNLOAD)
    val CloudSync by icon(SymbolPaths.CLOUD_SYNC)
    val SyncProblem by icon(SymbolPaths.SYNC_PROBLEM)
    val Group by icon(SymbolPaths.GROUP)
    val Person by icon(SymbolPaths.PERSON)
    val PersonAdd by icon(SymbolPaths.PERSON_ADD)
    val Lock by icon(SymbolPaths.LOCK)
    val Logout by icon(SymbolPaths.LOGOUT, autoMirror = true)
    val ShieldPerson by icon(SymbolPaths.SHIELD_PERSON)
    val Dns by icon(SymbolPaths.DNS)
    val AccountCircle by icon(SymbolPaths.ACCOUNT_CIRCLE)

    val MapKey by icon(
        "M90-720a95,95 0 1,0 190,0a95,95 0 1,0 -190,0Z" +
            "M100-565h170v170H100Z" +
            "M185-345l105,105 -105,105 -105,-105Z" +
            "M420-760h410a40,40 0 0,1 0,80H420a40,40 0 0,1 0,-80Z" +
            "M420-520h410a40,40 0 0,1 0,80H420a40,40 0 0,1 0,-80Z" +
            "M420-280h410a40,40 0 0,1 0,80H420a40,40 0 0,1 0,-80Z",
    )

    val Polyline: ImageVector by lazy(LazyThreadSafetyMode.NONE) {
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = SYMBOL_VIEWPORT, viewportHeight = SYMBOL_VIEWPORT).apply {
            addGroup(translationY = SYMBOL_VIEWPORT)
            addPath(
                pathData = addPathNodes("M170-250L390-690L590-370L790-710"),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 70f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            addPath(
                pathData = addPathNodes(
                    "M80-250a90,90 0 1,0 180,0a90,90 0 1,0 -180,0Z" +
                        "M300-690a90,90 0 1,0 180,0a90,90 0 1,0 -180,0Z" +
                        "M500-370a90,90 0 1,0 180,0a90,90 0 1,0 -180,0Z" +
                        "M700-710a90,90 0 1,0 180,0a90,90 0 1,0 -180,0Z",
                ),
                fill = SolidColor(Color.Black),
            )
            clearGroup()
        }.build()
    }

    val DragHandle by icon(
        "M290-720a70,70 0 1,0 140,0a70,70 0 1,0 -140,0Z" +
            "M530-720a70,70 0 1,0 140,0a70,70 0 1,0 -140,0Z" +
            "M290-480a70,70 0 1,0 140,0a70,70 0 1,0 -140,0Z" +
            "M530-480a70,70 0 1,0 140,0a70,70 0 1,0 -140,0Z" +
            "M290-240a70,70 0 1,0 140,0a70,70 0 1,0 -140,0Z" +
            "M530-240a70,70 0 1,0 140,0a70,70 0 1,0 -140,0Z",
    )

    private fun icon(pathData: String, autoMirror: Boolean = false, flipped: Boolean = false): Lazy<ImageVector> =
        lazy(LazyThreadSafetyMode.NONE) { symbolVector(pathData, autoMirror, flipped) }
}

const val SYMBOL_VIEWPORT = 960f

fun symbolVector(pathData: String, autoMirror: Boolean = false, flipped: Boolean = false): ImageVector =
    ImageVector.Builder(
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = SYMBOL_VIEWPORT,
        viewportHeight = SYMBOL_VIEWPORT,
        autoMirror = autoMirror,
    ).apply {
        if (flipped) addGroup(scaleX = -1f, translationX = SYMBOL_VIEWPORT, translationY = SYMBOL_VIEWPORT) else addGroup(translationY = SYMBOL_VIEWPORT)
        addPath(pathData = addPathNodes(pathData), fill = SolidColor(Color.Black))
        clearGroup()
    }.build()
