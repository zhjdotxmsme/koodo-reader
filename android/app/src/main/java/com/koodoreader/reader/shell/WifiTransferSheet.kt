package com.koodoreader.reader.shell

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.koodoreader.core.designsystem.SpaceTokens

/**
 * The Wi-Fi transfer sheet: turn the phone into a tiny web server, show the
 * address, let the user stop it.
 *
 * ## The QR code and why the URL is still shown as text
 *
 * The QR symbol is generated with zxing core ([QrCodeEncoder]) — pure Java,
 * zero .so, AGPL-clean. The monospaced URL text is kept alongside it on
 * purpose: a laptop QR scanner that decodes a slightly misfocused symbol
 * fails silently, while typed text always works, so both paths coexist.
 *
 * ## The warning is not optional
 *
 * The transfer is plaintext HTTP on the local network: anything on the same
 * Wi-Fi can upload a file. That is inherent to the feature, so the sheet says
 * so in the same breath as the address, not in a footnote.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun WifiTransferSheet(
    state: WifiTransferState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = { androidx.compose.material3.BottomSheetDefaults.DragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = SpaceTokens.lg.dp)
                .padding(bottom = SpaceTokens.lg.dp)
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = t("Send books over Wi-Fi"),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(SpaceTokens.sm.dp))
            Text(
                text = t(
                    "Start the server, then open the address in a browser on " +
                        "the same network and choose a file.",
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(SpaceTokens.md.dp))

            when {
                state.isStarting -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(SpaceTokens.sm.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.width(18.dp).height(18.dp),
                            strokeWidth = 2.dp,
                        )
                        Text(t("Starting…"), style = MaterialTheme.typography.bodyMedium)
                    }
                }

                state.url != null -> {
                    Text(
                        text = t("Open this address:"),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(SpaceTokens.sm.dp))
                    // The QR symbol: black-on-white inside a white card so every
                    // camera (laptop scanner, phone) sees a high-contrast quiet
                    // zone regardless of the app theme. The bitmap is painted
                    // once per URL — remember() keeps it out of every
                    // recomposition of the sheet (sheetState, scroll, text).
                    val qrBitmap = remember(state.url) {
                        state.url?.let { url -> runCatching { QrCodeEncoder.bitmap(url, 512) }.getOrNull() }
                    }
                    if (qrBitmap != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White)
                                .padding(10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                bitmap = qrBitmap.asImageBitmap(),
                                contentDescription = t("QR code with the upload address"),
                                modifier = Modifier.size(190.dp),
                            )
                        }
                        Spacer(Modifier.height(SpaceTokens.xs.dp))
                        Text(
                            text = t("Scan with a computer to open this page."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(SpaceTokens.xs.dp))
                    }
                    Text(
                        text = state.url,
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(SpaceTokens.sm.dp))
                    Text(
                        text = t(
                            "The transfer runs over plain HTTP on this network. " +
                                "Only do it on a network you trust.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (state.lastUpload != null) {
                        Spacer(Modifier.height(SpaceTokens.md.dp))
                        Text(
                            text = "${t("Received")}: ${state.lastUpload}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Spacer(Modifier.height(SpaceTokens.md.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(SpaceTokens.sm.dp)) {
                        Button(onClick = onStop) { Text(t("Stop")) }
                        OutlinedButton(onClick = onDismiss) { Text(t("Done")) }
                    }
                }

                state.error != null -> {
                    Text(
                        text = state.error,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(SpaceTokens.md.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(SpaceTokens.sm.dp)) {
                        Button(onClick = onStart) { Text(t("Try again")) }
                        TextButton(onClick = onDismiss) { Text(t("Close")) }
                    }
                }

                else -> {
                    Button(onClick = onStart) { Text(t("Start the server")) }
                    Spacer(Modifier.height(SpaceTokens.xs.dp))
                    Text(
                        text = t(
                            "The phone must be on the same Wi-Fi network as the " +
                                "computer sending the file.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * The state of the Wi-Fi transfer server, as the sheet sees it.
 *
 * @param isStarting the socket is being bound.
 * @param url the address to open, or null when the server is not running.
 * @param error why the server could not start, or null.
 * @param lastUpload the name of the file that arrived last, or null.
 */
data class WifiTransferState(
    val isStarting: Boolean = false,
    val url: String? = null,
    val error: String? = null,
    val lastUpload: String? = null,
) {
    companion object {
        /** The state before the user starts anything. */
        val IDLE = WifiTransferState()
    }
}
