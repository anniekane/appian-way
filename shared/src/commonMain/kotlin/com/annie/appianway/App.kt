package com.annie.appianway

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContentPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import com.annie.appianway.location.MyLocation
import com.annie.appianway.platform.PermissionAnswer
import com.annie.appianway.platform.rememberLocalNetworkPermissionRequest
import com.annie.appianway.platform.rememberLocationPermissionRequest
import com.annie.appianway.platform.rememberPlatformServices
import com.annie.appianway.sync.Connection
import com.annie.appianway.ui.editor.EditorScreen
import com.annie.appianway.ui.home.HomeScreen
import com.annie.appianway.ui.icons.AppIcons
import com.annie.appianway.ui.offline.DownloadBarHost
import com.annie.appianway.ui.offline.OfflineScreen
import com.annie.appianway.ui.offline.OfflineStart
import com.annie.appianway.ui.offline.OfflineUi
import com.annie.appianway.ui.sync.ServerScreen
import com.annie.appianway.ui.sync.ServerUi
import com.annie.appianway.ui.sync.SignInForm
import com.annie.appianway.ui.sync.isLocalAddress
import com.annie.appianway.ui.theme.AppTheme
import kotlinx.coroutines.launch

@Composable
fun App() {
    val platform = rememberPlatformServices()
    val graph = remember(platform) { AppGraph.get(platform) }
    LaunchedEffect(graph) { graph.loadMapSources() }
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(graph) {
        val telling = scope.launch {
            graph.loadMapSources()
            graph.offline.appCameToFront()
        }
        onPauseOrDispose { telling.cancel() }
    }
    LifecycleStartEffect(graph) {
        graph.sync.appCameToFront()
        onStopOrDispose { graph.sync.appLeftFront() }
    }
    LocationPermissionHost(graph.myLocation)

    val askForLocalNetwork = rememberLocalNetworkPermissionRequest { answer ->
        if (answer == PermissionAnswer.Granted) graph.sync.connectionRegained()
    }
    val signedInAt = graph.sync.account?.address
    val outOfReach = graph.sync.connection == Connection.Unreachable
    LaunchedEffect(signedInAt, outOfReach) {
        if (signedInAt != null && outOfReach && !graph.askedForLocalNetwork && platform.localNetwork.isBlocked() && isLocalAddress(signedInAt)) {
            graph.askedForLocalNetwork = true
            askForLocalNetwork()
        }
    }

    val offlineUi = remember { OfflineUi() }
    val serverUi = remember { ServerUi() }
    val sync = graph.sync

    AppTheme(graph.settings.themeMode) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            DownloadBarHost(graph.offline, graph.offlineMode, onOpen = { offlineUi.open(OfflineStart(regionId = it.id)) }) {
                when {
                    !graph.mapSourcesLoaded || !sync.hostKnown -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    sync.host != null && sync.account == null -> {
                        LaunchedEffect(Unit) { serverUi.close() }
                        SignInPage(graph)
                    }
                    else -> {
                        var openMapId by rememberSaveable { mutableStateOf<String?>(null) }
                        val offlineOpen = offlineUi.start != null
                        val covered = offlineOpen || serverUi.showing
                        Box(Modifier.fillMaxSize()) {
                            AnimatedContent(
                                targetState = openMapId,
                                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(140)) },
                                label = "screen",
                                modifier = if (covered) Modifier.clearAndSetSemantics { } else Modifier,
                            ) { mapId ->
                                if (mapId == null) {
                                    HomeScreen(graph, offlineUi, serverUi, onOpenMap = { openMapId = it })
                                } else {
                                    EditorScreen(mapId, graph, offlineUi, serverUi, onExit = { openMapId = null })
                                }
                            }
                            AnimatedVisibility(visible = offlineOpen, enter = fadeIn(tween(220)), exit = fadeOut(tween(140))) {
                                val start = offlineUi.lastStart
                                if (start != null) {
                                    key(offlineUi.openings) { OfflineScreen(graph, offlineUi, start, onExit = offlineUi::close) }
                                }
                            }
                            AnimatedVisibility(visible = serverUi.showing, enter = fadeIn(tween(220)), exit = fadeOut(tween(140))) {
                                ServerScreen(
                                    graph = graph,
                                    onOpenMap = { mapId ->
                                        serverUi.close()
                                        openMapId = mapId
                                    },
                                    onExit = serverUi::close,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SignInPage(graph: AppGraph) {
    Box(Modifier.fillMaxSize().safeContentPadding().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp)) {
            Icon(AppIcons.PinDrop, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
            Spacer(Modifier.height(12.dp))
            Text("Appian Way", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(28.dp))
            SignInForm(graph, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun LocationPermissionHost(myLocation: MyLocation) {
    if (!myLocation.available) return
    val ask = rememberLocationPermissionRequest(myLocation::onPermissionAnswer)
    LaunchedEffect(myLocation) { myLocation.onAppOpened() }
    val pending = myLocation.permissionRequestPending
    LaunchedEffect(pending) { if (pending && myLocation.takePermissionRequest()) ask() }
    LifecycleResumeEffect(myLocation) {
        myLocation.refresh()
        onPauseOrDispose { }
    }
}
