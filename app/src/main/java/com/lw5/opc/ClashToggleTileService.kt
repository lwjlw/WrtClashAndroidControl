package com.lw5.opc

import android.graphics.drawable.Icon
import android.os.SystemClock
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine

class ClashToggleTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null
    private var displayed: Status? = null

    override fun onStartListening() {
        super.onStartListening()
        observer?.cancel()
        // Opening the shade alone must never send credentials or trigger a notification.
        observer = scope.launch {
            combine(Router.state, Router.busy) { snapshot, busy -> snapshot to busy }
                .collect { (snapshot, busy) -> render(snapshot, busy) }
        }
    }

    private fun render(snapshot: Snapshot, busy: Boolean) {
        val stale = SystemClock.elapsedRealtime() - snapshot.time > 30000
        val status = if (stale && !busy) Status.UNKNOWN else snapshot.status
        displayed = status.takeIf { opposite(it) != null }
        qsTile?.apply {
            label = if (packageName.endsWith(".debug")) "WrtClash 测试" else "OpenClash"
            subtitle = when {
                busy && status !in listOf(Status.STARTING, Status.STOPPING) -> "确认中"
                status == Status.UNKNOWN -> "点击检查并切换"
                else -> status.label
            }
            state = when {
                busy -> Tile.STATE_UNAVAILABLE
                status == Status.RUNNING -> Tile.STATE_ACTIVE
                else -> Tile.STATE_INACTIVE
            }
            val iconId = when (status) {
                Status.RUNNING -> R.drawable.ic_clash_active
                Status.STOPPED -> R.drawable.ic_clash_inactive
                else -> R.drawable.ic_clash_unknown
            }
            icon = Icon.createWithResource(this@ClashToggleTileService, iconId)
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        Router.toggle(this, displayed)
    }

    override fun onStopListening() {
        observer?.cancel()
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
