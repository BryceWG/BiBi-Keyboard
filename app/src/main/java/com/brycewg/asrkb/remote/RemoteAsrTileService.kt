/**
 * 远程 ASR 服务端快捷设置磁贴：一键启停并同步运行时状态。
 *
 * 归属模块：remote
 */
package com.brycewg.asrkb.remote

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.Prefs

class RemoteAsrTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTile(RemoteAsrServerRuntime.state.value)
    }

    override fun onClick() {
        super.onClick()
        val snapshot = RemoteAsrServerRuntime.state.value
        val shouldStop = snapshot.status == RemoteAsrServerStatus.RUNNING ||
            snapshot.status == RemoteAsrServerStatus.STARTING
        try {
            val prefs = Prefs(this)
            val previousEnabled = prefs.remoteAsrEnabled
            try {
                if (shouldStop) {
                    prefs.remoteAsrEnabled = false
                    RemoteAsrServerService.stop(this)
                    updateTile(snapshot, activeOverride = false)
                } else {
                    prefs.remoteAsrEnabled = true
                    RemoteAsrServerService.start(this)
                    updateTile(snapshot, activeOverride = true)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to toggle remote ASR server from tile", t)
                try {
                    prefs.remoteAsrEnabled = previousEnabled
                } catch (_: Throwable) {
                }
                updateTile(snapshot)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to toggle remote ASR server from tile", t)
        }
    }

    private fun updateTile(snapshot: RemoteAsrServerSnapshot, activeOverride: Boolean? = null) {
        val tile = qsTile ?: return
        val active = activeOverride ?: (
            snapshot.status == RemoteAsrServerStatus.RUNNING ||
                snapshot.status == RemoteAsrServerStatus.STARTING
            )
        try {
            tile.label = getString(R.string.remote_asr_title)
            tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = if (active) {
                    getString(R.string.remote_asr_entry_subtitle_running, snapshot.port)
                } else {
                    getString(R.string.remote_asr_entry_subtitle_off)
                }
            }
            tile.updateTile()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to update remote ASR tile", t)
        }
    }

    companion object {
        private const val TAG = "RemoteAsrTileService"

        fun requestTileUpdate(context: Context) {
            try {
                val appContext = context.applicationContext
                TileService.requestListeningState(
                    appContext,
                    ComponentName(appContext, RemoteAsrTileService::class.java)
                )
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to request remote ASR tile update", t)
            }
        }
    }
}
