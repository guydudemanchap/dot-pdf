package app.dottools.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

data class ToolIconVariant(
    val alias: String,
    val label: String,
    val dotArgb: Long,
    val enabledByDefault: Boolean = false,
)

/** Selectable adaptive launcher icon focal dot colors for Dot Tools. */
object ToolIcons {
    val all = listOf(
        ToolIconVariant("LauncherRed", "Red", 0xFFD71921, enabledByDefault = true),
        ToolIconVariant("LauncherWhite", "White", 0xFFF0F0F2),
        ToolIconVariant("LauncherAmber", "Amber", 0xFFF59E0B),
        ToolIconVariant("LauncherGreen", "Green", 0xFF22C55E),
    )

    private fun component(context: Context, icon: ToolIconVariant) =
        ComponentName(context.packageName, "app.dottools.${icon.alias}")

    private fun isOn(context: Context, icon: ToolIconVariant): Boolean =
        when (context.packageManager.getComponentEnabledSetting(component(context, icon))) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> icon.enabledByDefault
            else -> false
        }

    fun current(context: Context): ToolIconVariant = all.firstOrNull { isOn(context, it) } ?: all.first()

    fun select(context: Context, icon: ToolIconVariant) {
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
