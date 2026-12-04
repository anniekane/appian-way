package com.annie.appianway.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class ReorderGroup(val id: Any, val keys: List<Any>)

// drag rows of lazylist into another ordering
@Stable
class ReorderState internal constructor(
    val list: LazyListState,
    private val scope: CoroutineScope,
) {
    internal var groupOf: (key: Any) -> ReorderGroup? = { null }
    internal var onMoved: (group: ReorderGroup, key: Any, toIndex: Int) -> Unit = { _, _, _ -> }
    internal var onLifted: () -> Unit = {}
    internal var handleZonePx = 0f
    internal var handleAtStart = false
    internal var handleOnly = false
    internal var rightToLeft = false

    private var group: ReorderGroup? by mutableStateOf(null)

    private var members: Set<Any> by mutableStateOf(emptySet())

    private var working: List<Any>? by mutableStateOf(null)

    var draggedKey: Any? by mutableStateOf(null)
        private set

    private var draggedTop by mutableFloatStateOf(0f)

    private var carried = 0f

    private var settlingKey: Any? by mutableStateOf(null)
    private var settling by mutableStateOf(Animatable(0f))

    private var scrolling: Job? = null

    fun <T> ordered(groupId: Any, items: List<T>, keyOf: (T) -> Any): List<T> {
        val order = working
        if (order == null || group?.id != groupId) return items
        val byKey = HashMap<Any, T>(items.size * 2)
        for (item in items) byKey[keyOf(item)] = item
        val result = ArrayList<T>(items.size)
        for (key in order) byKey.remove(key)?.let(result::add)
        if (byKey.isNotEmpty()) for (item in items) if (keyOf(item) in byKey) result += item
        return result
    }

    fun lifted(key: Any): Boolean = key == draggedKey || key == settlingKey

    fun makesRoom(key: Any): Boolean = key in members && key != draggedKey && key != settlingKey

    internal fun offsetOf(key: Any): Float = when (key) {
        draggedKey -> row(key)?.let { draggedTop - it.offset } ?: 0f
        settlingKey -> settling.value
        else -> 0f
    }

    private fun row(key: Any?): LazyListItemInfo? = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    private fun rowAt(position: Offset): LazyListItemInfo? {
        val y = position.y + list.layoutInfo.viewportStartOffset
        return list.layoutInfo.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size }
    }

    private fun onHandle(position: Offset): Boolean {
        if (handleZonePx <= 0f) return false
        val width = list.layoutInfo.viewportSize.width
        return if (handleAtStart != rightToLeft) position.x <= handleZonePx else position.x >= width - handleZonePx
    }

    internal enum class Grip { None, Handle, Row }

    internal fun gripAt(position: Offset): Grip {
        val key = rowAt(position)?.key ?: return Grip.None
        if (groupOf(key) == null) return Grip.None
        return when {
            onHandle(position) -> Grip.Handle
            handleOnly -> Grip.None
            else -> Grip.Row
        }
    }

    internal fun lift(position: Offset): Boolean {
        val row = rowAt(position) ?: return false
        val found = groupOf(row.key) ?: return false
        settlingKey = null
        group = found
        members = found.keys.toHashSet()
        working = found.keys
        draggedTop = row.offset.toFloat()
        carried = 0f
        draggedKey = row.key
        onLifted()
        return true
    }

    internal fun dragBy(dy: Float) {
        if (draggedKey == null) return
        draggedTop += dy
        carried += dy
        follow()
        scrollAtTheEdges()
    }

    private fun follow() {
        val key = draggedKey ?: return
        val order = working ?: return
        val info = list.layoutInfo
        val dragged = row(key) ?: return
        val rows = info.visibleItemsInfo.filter { it.key in members }
        val first = rows.firstOrNull() ?: return
        val last = rows.last()
        val highest = if (first.key == order.first()) first.offset.toFloat() else info.viewportStartOffset - dragged.size.toFloat()
        val lowest = if (last.key == order.last()) (last.offset + last.size - dragged.size).toFloat() else info.viewportEndOffset.toFloat()
        draggedTop = if (lowest >= highest) draggedTop.coerceIn(highest, lowest) else highest

        val middle = draggedTop + dragged.size / 2f
        val target = rows.firstOrNull { it.key != key && middle >= it.offset && middle < it.offset + it.size } ?: return
        val from = order.indexOf(key)
        val to = order.indexOf(target.key)
        if (from < 0 || to < 0) return
        if ((from < to) != (dragged.index < target.index)) return
        if (dragged.index == list.firstVisibleItemIndex || target.index == list.firstVisibleItemIndex) {
            list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        }
        working = order.toMutableList().apply { add(to, removeAt(from)) }
    }

    private fun scrollAtTheEdges() {
        if (scrolling?.isActive == true) return
        scrolling = scope.launch {
            while (true) {
                val dragged = row(draggedKey) ?: break
                val info = list.layoutInfo
                val edge = minOf(dragged.size.toFloat(), (info.viewportEndOffset - info.viewportStartOffset) / 4f)
                val over = when {
                    carried < 0f && draggedTop < info.viewportStartOffset + edge -> draggedTop - (info.viewportStartOffset + edge)
                    carried > 0f && draggedTop + dragged.size > info.viewportEndOffset - edge ->
                        draggedTop + dragged.size - (info.viewportEndOffset - edge)
                    else -> 0f
                }
                if (over == 0f || list.scrollBy(over * SCROLL_SHARE) == 0f) break
                withFrameNanos { }
                follow()
            }
        }
    }

    internal fun drop() {
        val key = draggedKey ?: return
        val found = group
        val order = working
        val away = offsetOf(key)
        val around = members
        release()
        members = around
        settling = Animatable(away)
        settlingKey = key
        if (found != null && order != null && order != found.keys) onMoved(found, key, order.indexOf(key))
        val landing = settling
        scope.launch {
            try {
                landing.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
            } finally {
                if (settling === landing) {
                    settlingKey = null
                    if (draggedKey == null) members = emptySet()
                }
            }
        }
    }

    internal fun cancel() = release()

    private fun release() {
        scrolling?.cancel()
        scrolling = null
        draggedKey = null
        group = null
        members = emptySet()
        working = null
    }

    private companion object {
        const val SCROLL_SHARE = 0.3f
    }
}

@Composable
fun rememberReorderState(
    list: LazyListState,
    handleZone: Dp = 0.dp,
    handleAtStart: Boolean = false,
    handleOnly: Boolean = false,
    groupOf: (key: Any) -> ReorderGroup?,
    onMoved: (group: ReorderGroup, key: Any, toIndex: Int) -> Unit,
): ReorderState {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val handleZonePx = with(LocalDensity.current) { handleZone.toPx() }
    val rightToLeft = LocalLayoutDirection.current == LayoutDirection.Rtl
    val state = remember(list) { ReorderState(list, scope) }
    SideEffect {
        state.groupOf = groupOf
        state.onMoved = onMoved
        state.onLifted = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
        state.handleZonePx = handleZonePx
        state.handleAtStart = handleAtStart
        state.handleOnly = handleOnly
        state.rightToLeft = rightToLeft
    }
    return state
}

fun Modifier.reorderable(state: ReorderState, enabled: Boolean = true): Modifier =
    if (!enabled) {
        this
    } else {
        pointerInput(state) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val grip = state.gripAt(down.position)
                if (grip == ReorderState.Grip.None) return@awaitEachGesture
                val mouse = down.type == PointerType.Mouse
                if (mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                val start = when {
                    mouse -> movedOff(down)
                    grip == ReorderState.Grip.Handle -> down.takeIf { held(down, HANDLE_HOLD_MILLIS) }
                    else -> down.takeIf { held(down, viewConfiguration.longPressTimeoutMillis) }
                } ?: return@awaitEachGesture
                if (!state.lift(down.position)) return@awaitEachGesture
                try {
                    state.dragBy(start.position.y - down.position.y)
                    var last = start.position.y
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id }
                        event.changes.forEach { it.consume() }
                        if (change == null || !change.pressed) break
                        state.dragBy(change.position.y - last)
                        last = change.position.y
                    }
                    state.drop()
                } catch (e: CancellationException) {
                    state.cancel()
                    throw e
                }
            }
        }
    }

private const val HANDLE_HOLD_MILLIS = 130L

private suspend fun AwaitPointerEventScope.movedOff(down: PointerInputChange): PointerInputChange? {
    val slop = viewConfiguration.touchSlop
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val change = event.changes.firstOrNull { it.id == down.id } ?: return null
        if (!change.pressed) return null
        if ((change.position - down.position).getDistance() > slop) return change
    }
}

private suspend fun AwaitPointerEventScope.held(down: PointerInputChange, millis: Long): Boolean {
    val slop = viewConfiguration.touchSlop
    val gaveUp = withTimeoutOrNull(millis) {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id }
            if (change == null || !change.pressed || event.changes.size > 1) break
            if ((change.position - down.position).getDistance() > slop) break
        }
        true
    }
    return gaveUp == null
}

fun Modifier.reorderRow(state: ReorderState, key: Any): Modifier =
    if (!state.lifted(key)) this else zIndex(1f).graphicsLayer { translationY = state.offsetOf(key) }
