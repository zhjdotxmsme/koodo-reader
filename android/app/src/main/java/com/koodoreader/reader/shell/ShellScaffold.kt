package com.koodoreader.reader.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.runtime.DisposableEffect
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.koodoreader.reader.R

@Composable
fun ShellScaffold(
    assets: ReaderAssetHost = ReaderAssetHost.NONE,
    initialBookKey: String? = null,
) {
    val navController = rememberNavController()
    ShellScaffold(navController = navController, assets = assets, initialBookKey = initialBookKey)
}

@Composable
fun ShellScaffold(
    navController: NavHostController,
    assets: ReaderAssetHost = ReaderAssetHost.NONE,
    initialBookKey: String? = null,
) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val route = backStackEntry?.destination?.route
    val selectedTab = ShellNav.topLevelFor(route)

    // Refresh reading sessions / progress whenever the shell returns to the
    // foreground (e.g. closing the reader back to 首页 or 统计).
    val context = LocalContext.current
    val hub = remember(context) { ShellDataHub.get(context.applicationContext as android.app.Application) }
    // In single-Activity Compose NavHost, popping back from the reader does NOT
    // fire Activity ON_RESUME — observe the route transition instead.
    androidx.compose.runtime.LaunchedEffect(route) {
        if (route != null && !ShellNav.isReader(route)) hub.refresh()
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, hub) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) hub.refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (!ShellNav.hidesBottomBar(route)) {
                ReedBottomBar(selectedTab = selectedTab, onSelect = { navController.switchToTab(it) })
            }
        },
    ) { padding ->
        ShellNavHost(
            navController = navController,
            assets = assets,
            initialBookKey = initialBookKey,
            modifier = if (ShellNav.usesOuterContentPadding(route)) {
                Modifier.padding(padding)
            } else {
                Modifier
            },
        )
        // Global progress-conflict chooser so D-SYN-04 dialogs also surface while reading,
        // not only on the Backup page (dialog uses its own window so Scaffold slot is fine).
        SyncConflictHost()
    }
}

@Composable
private fun ReedBottomBar(selectedTab: ShellTab?, onSelect: (ShellTab) -> Unit) {
    val i18n = LocalI18n.current
    val primary = MaterialTheme.colorScheme.primary
    val unselected = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        color = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f), thickness = 0.6.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(top = 6.dp, bottom = 4.dp),
            ) {
                for (tab in ShellTab.barOrder()) {
                    val selected = tab == selectedTab
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onSelect(tab) }
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        // Reeden bottom bar: outline icon + gray label when idle,
                        // solid icon + purple label when selected — no purple
                        // tile behind the icon and no underline bar.
                        Icon(
                            painter = painterResource(if (selected) tab.filledIconRes() else tab.iconRes()),
                            contentDescription = i18n.localization.t(tab.labelKey),
                            tint = if (selected) primary else unselected,
                            modifier = Modifier.size(24.dp),
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = i18n.localization.t(tab.labelKey),
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                            color = if (selected) primary else unselected,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

internal fun NavHostController.switchToTab(tab: ShellTab) {
    // Flat NavHost: never save/restore whole leaf+reader segments between tabs,
    // which caused bottom-bar clicks to land on stale leaves or resurrect readers.
    // Always pop back to start (HOME) and open the target tab root -> stack is
    // strictly [home, targetTab] with predictable Back and highlight behaviour.
    navigate(tab.route) {
        popUpTo(ShellTab.START.route) { inclusive = false }
        launchSingleTop = true
    }
}

internal fun ShellTab.iconRes(): Int = when (this) {
    ShellTab.LIBRARY -> R.drawable.ic_r_library
    ShellTab.STATS -> R.drawable.ic_r_chart
    ShellTab.HOME -> R.drawable.ic_r_home
    ShellTab.MINE -> R.drawable.ic_r_user
    ShellTab.NOTES -> R.drawable.ic_r_note
}

internal fun ShellTab.filledIconRes(): Int = when (this) {
    ShellTab.LIBRARY -> R.drawable.ic_f_library
    ShellTab.STATS -> R.drawable.ic_f_chart
    ShellTab.HOME -> R.drawable.ic_f_home
    ShellTab.MINE -> R.drawable.ic_f_user
    ShellTab.NOTES -> R.drawable.ic_f_note
}
