package ais.tee.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import ais.tee.R
import ais.tee.navigation.AisteeQuickActionNavigation

internal data class QuickActionsWidgetButton(val label: String, val destination: String, val icon: Int)

/** The toolbar widget shows no conversation data, so it needs no privacy settings. */
internal val QUICK_ACTIONS_WIDGET_BUTTONS = listOf(
    QuickActionsWidgetButton("New chat", AisteeQuickActionNavigation.DESTINATION_NEW_NATIVE_CHAT, R.drawable.ic_widget_new_chat),
    QuickActionsWidgetButton("Web AI", AisteeQuickActionNavigation.DESTINATION_WEB_AI, R.drawable.ic_widget_web),
    QuickActionsWidgetButton("Compare", AisteeQuickActionNavigation.DESTINATION_COMPARE, R.drawable.ic_widget_compare),
    QuickActionsWidgetButton("Library", AisteeQuickActionNavigation.DESTINATION_LIBRARY, R.drawable.ic_widget_library),
)

class AisteeQuickActionsWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent { QuickActionsRow(context) }
    }

    @Composable
    private fun QuickActionsRow(context: Context) {
        Row(
            modifier = GlanceModifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Icons with equal shares: four text buttons do not fit the 2x1 target size.
            QUICK_ACTIONS_WIDGET_BUTTONS.forEach { button ->
                Box(modifier = GlanceModifier.defaultWeight(), contentAlignment = Alignment.Center) {
                    Image(
                        provider = ImageProvider(button.icon),
                        contentDescription = button.label,
                        colorFilter = ColorFilter.tint(GlanceTheme.colors.onPrimary),
                        modifier = GlanceModifier
                            .size(40.dp)
                            .background(GlanceTheme.colors.primary)
                            .cornerRadius(20.dp)
                            // Before the padding, so the whole circle is the touch target.
                            .clickable(
                                actionStartActivity(
                                    AisteeQuickActionNavigation.launchIntent(context, button.destination)
                                )
                            )
                            .padding(9.dp),
                    )
                }
            }
        }
    }
}

class AisteeQuickActionsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = AisteeQuickActionsWidget()
}
