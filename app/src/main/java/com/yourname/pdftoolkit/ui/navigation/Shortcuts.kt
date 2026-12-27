package com.yourname.pdftoolkit.ui.navigation

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.MainActivity

/** What holding the app's icon offers. */
object Shortcuts {
    private const val TOOL = "com.yourname.pdftoolkit.SHORTCUT_TOOL"

    private val OFFERED = listOf(
        Triple("scan_to_pdf", R.string.add_scan, R.drawable.ic_shortcut_scan),
        Triple("view_pdf", R.string.home_open, R.drawable.ic_shortcut_open),
        Triple("merge", R.string.add_merge, R.drawable.ic_shortcut_merge)
    )

    fun publish(context: Context) {
        try {
            ShortcutManagerCompat.setDynamicShortcuts(context, OFFERED.mapIndexed { index, (tool, name, icon) ->
                ShortcutInfoCompat.Builder(context, tool)
                    .setShortLabel(context.getString(name)).setLongLabel(context.getString(name))
                    .setIcon(IconCompat.createWithResource(context, icon)).setRank(index)
                    .setIntent(
                        Intent(Intent.ACTION_MAIN).setClass(context, MainActivity::class.java).putExtra(TOOL, tool)
                            // Opens on top of what is there. A PDF with unsaved changes must not be closed for it.
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    ).build()
            })
        } catch (e: Exception) {
            // Some launchers have none, and some limit how often they may change.
            Log.w("Shortcuts", "Not offered: ${e.javaClass.simpleName}")
        }
    }

    /** The tool [intent] asks for. Other apps can start this activity too, so only what is offered counts. */
    fun toolFrom(intent: Intent?): String? =
        intent?.getStringExtra(TOOL)?.takeIf { asked -> OFFERED.any { it.first == asked } }
}
