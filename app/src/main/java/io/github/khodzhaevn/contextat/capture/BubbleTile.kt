package io.github.khodzhaevn.contextat.capture

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.khodzhaevn.contextat.MainActivity

/** Плитка в шторке: включить и убрать кнопку перевода, не открывая приложение. */
class BubbleTile : TileService() {
    override fun onStartListening() {
        val t = qsTile ?: return
        t.state = if (BubbleService.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.updateTile()
    }

    override fun onClick() { if (isLocked) unlockAndRun { toggle() } else toggle() }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun toggle() {
        if (BubbleService.running) { BubbleService.stop(this); return }
        // без разрешения на показ поверх окон начинать надо в приложении: там всё объяснено
        val i = Intent(this, if (Settings.canDrawOverlays(this)) ConsentActivity::class.java else MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 7, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        else @Suppress("DEPRECATION") startActivityAndCollapse(i)
    }

    companion object {
        fun refresh(c: Context) { try { requestListeningState(c, ComponentName(c, BubbleTile::class.java)) } catch (_: Exception) {} }
    }
}
