package com.bumki.frontal

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * 빠른 설정 버튼 '말로 일정': 화면 위에서 내려 누르면 잠금을 풀지 않고 바로 마이크가 켜져요.
 * (잠금화면 바로가기는 갤럭시가 지문을 먼저 요구하지만, 빠른 설정은 잠금 위로 바로 열 수 있어요)
 */
class QuickCalTile : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "말로 일정"
            if (Build.VERSION.SDK_INT >= 29) subtitle = "잠금 그대로"
            updateTile()
        }
    }

    override fun onClick() {
        val i = Intent(this, QuickCalActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 9201, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(i)
        }
    }
}
