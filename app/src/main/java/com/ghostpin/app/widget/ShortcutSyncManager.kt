package com.ghostpin.app.widget

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.ghostpin.app.MainActivity
import com.ghostpin.app.R
import com.ghostpin.app.data.db.FavoriteEntity

/**
 * Publishes Android Dynamic App Shortcuts (Emergency Kill Switch + top 3 favorites)
 * when long-pressing the GhostPin launcher icon (#60).
 */
object ShortcutSyncManager {

    fun syncDynamicShortcuts(context: Context, favorites: List<FavoriteEntity>) {
        runCatching {
            val shortcuts = buildList {
                add(
                    ShortcutInfoCompat.Builder(context, "shortcut_kill_switch")
                        .setShortLabel(context.getString(R.string.shortcut_kill_short))
                        .setLongLabel(context.getString(R.string.shortcut_kill_long))
                        .setIcon(IconCompat.createWithResource(context, R.drawable.ic_tile_ghostpin))
                        .setIntent(
                            Intent(context, MainActivity::class.java).apply {
                                action = MainActivity.ACTION_SHORTCUT_KILL
                                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                            }
                        )
                        .build()
                )
                favorites.take(3).forEach { fav ->
                    add(
                        ShortcutInfoCompat.Builder(context, "shortcut_fav_${fav.id}")
                            .setShortLabel(fav.name.take(20))
                            .setLongLabel(fav.name)
                            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_tile_ghostpin))
                            .setIntent(
                                Intent(context, MainActivity::class.java).apply {
                                    action = MainActivity.ACTION_SHORTCUT_TELEPORT
                                    putExtra("lat", fav.lat)
                                    putExtra("lng", fav.lng)
                                    putExtra("name", fav.name)
                                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                                }
                            )
                            .build()
                    )
                }
            }
            ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
        }
    }
}
