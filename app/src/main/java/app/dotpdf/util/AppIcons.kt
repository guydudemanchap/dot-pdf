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
    @param:DrawableRes val foreground: Int,
    val dotArgb: Long = 0xFFD71921,
    val enabledByDefault: Boolean = false,
)

object AppIcons {
    /** 4 matching accent-color presets (Nothing Red, Pure White, Signal Amber, OLED Minimal). */
    val colorVariants = listOf(
        AppIcon("MainActivity", "Red", R.drawable.ic_icon_foldmark_fg, dotArgb = 0xFFD71921, enabledByDefault = true),
        AppIcon("IconWhite", "White", R.drawable.ic_icon_color_white_fg, dotArgb = 0xFFF0F0F2),
        AppIcon("IconAmber", "Amber", R.drawable.ic_icon_color_amber_fg, dotArgb = 0xFFF59E0B),
        AppIcon("IconOled", "OLED", R.drawable.ic_icon_color_oled_fg, dotArgb = 0xFF3A3A40),
    )

    val shapes = listOf(
        AppIcon("IconFold", "Fold", R.drawable.ic_icon_fold_fg),
        AppIcon("IconMark", "Mark", R.drawable.ic_icon_mark_fg),
        AppIcon("IconDee", "D.", R.drawable.ic_icon_dee_fg),
        AppIcon("IconPdf", "PDF.", R.drawable.ic_icon_pdf_fg),
        AppIcon("IconSheet", "Sheet", R.drawable.ic_icon_sheet_fg),
    )

    val all = colorVariants + shapes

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
