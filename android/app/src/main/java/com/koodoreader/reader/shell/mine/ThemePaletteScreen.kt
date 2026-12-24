package com.koodoreader.reader.shell.mine

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koodoreader.core.designsystem.ShellColorPalette
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.ShellAppearancePrefs
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedBackBar
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedIcon

@Composable
fun ThemePaletteScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val prefs = remember(context) { ShellAppearancePrefs(context) }
    DisposableEffect(prefs) {
        onDispose { prefs.close() }
    }

    val selected by prefs.accentPaletteFlow.collectAsStateWithLifecycle()
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Reed.pageBg),
    ) {
        ReedBackBar(title = t("Theme Colors"), onBack = onBack)

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(ShellColorPalette.entries, key = { it.name }) { palette ->
                val tokens = palette.tokens(isDark)
                val isSelected = selected == palette
                val subtitle = when (palette) {
                    ShellColorPalette.REEDEN_PURPLE -> t("Default Reeden purple")
                    ShellColorPalette.BRAND_BLUE -> t("Calm classic brand blue")
                    ShellColorPalette.FOREST_GREEN -> t("Fresh forest green accent")
                    ShellColorPalette.WARM_SEPIA -> t("Warm paper-like sepia tone")
                    ShellColorPalette.ROSE -> t("Soft rose pink accent")
                }
                ReedCard(
                    onClick = { prefs.accentPalette = palette },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(68.dp)
                                .height(40.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .align(Alignment.CenterStart)
                                    .offset(x = 0.dp)
                                    .clip(CircleShape)
                                    .background(Color(tokens.primary)),
                            )
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .align(Alignment.CenterStart)
                                    .offset(x = 20.dp)
                                    .clip(CircleShape)
                                    .background(Color(tokens.surfaceContainerLow))
                                    .border(2.dp, Reed.cardBg, CircleShape),
                            )
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .align(Alignment.CenterStart)
                                    .offset(x = 38.dp)
                                    .clip(CircleShape)
                                    .background(Color(tokens.primaryContainer))
                                    .border(1.dp, Reed.cardBorder, CircleShape),
                            )
                        }
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = t(palette.labelKey),
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Medium,
                                color = Reed.primaryText,
                            )
                            Text(
                                text = subtitle,
                                fontSize = 13.sp,
                                color = Reed.secondaryText,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        if (isSelected) {
                            Spacer(Modifier.width(8.dp))
                            ReedIcon(R.drawable.ic_r_check_circle, Modifier.size(24.dp), Reed.primary)
                        }
                    }
                }
            }
        }
    }
}
