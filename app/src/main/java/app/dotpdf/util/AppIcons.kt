package app.dotpdf.util

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import app.dotpdf.R

/** One launcher icon = one <activity-alias> in the manifest. */
data class AppIcon(
    val alias: String,
    val name: String,
    @DrawableRes val foreground: Int,
    val enabledByDefault: Boolean = false,
)

object AppIcons {
    val all = listOf(
        AppIcon("MainActivity", "Fold + Mark", R.drawable.ic_icon_foldmark_fg, enabledByDefault = true),
        AppIcon("IconFold", "Fold", R.drawable.ic_icon_fold_fg),
        AppIcon("IconMark", "Mark", R.drawable.ic_icon_mark_fg),
        AppIcon("IconDee", "D.", R.drawable.ic_icon_dee_fg),
        AppIcon("IconPdf", "PDF.", R.drawable.ic_icon_pdf_fg),
        AppIcon("IconSheet", "Sheet", R.drawable.ic_icon_sheet_fg),
    )

    private fun component(context: Context, icon: AppIcon) =
        ComponentName(context.packageName, "app.dotpdf.${icon.alias}")

    private fun isOn(context: Context, icon: AppIcon): Boolean =
        when (context.packageManager.getComponentEnabledSetting(component(context, icon))) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> icon.enabledByDefault
            else -> false
        }

    fun current(context: Context): AppIcon = all.firstOrNull { isOn(context, it) } ?: all.first()

    /** Turns the chosen icon on first, then the rest off, so there is never a moment with no launcher entry. */
    fun select(context: Context, icon: AppIcon) {
        val pm = context.packageManager
        pm.setComponentEnabledSetting(
            component(context, icon),
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP,
        )
        for (other in all) {
            if (other == icon) continue
            pm.setComponentEnabledSetting(
                component(context, other),
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
    }
}
