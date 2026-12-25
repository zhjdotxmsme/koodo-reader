package com.koodoreader.reader.reader

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koodoreader.reader.epubhost.FoliateHostBridge
import com.koodoreader.reader.shell.t
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Full-book illustration gallery (Foliate track): loads image descriptors once,
 * then fetches small JPEG thumbnails on demand from JS (never ships whole-book
 * bitmap payloads over the bridge).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderBookImagesSheet(
    loadImages: suspend () -> List<FoliateHostBridge.BookImageEntry>,
    loadThumb: suspend (Int) -> String,
    onSelectImage: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var images by remember { mutableStateOf<List<FoliateHostBridge.BookImageEntry>?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    val bitmaps = remember { mutableStateMapOf<Int, androidx.compose.ui.graphics.ImageBitmap>() }

    LaunchedEffect(Unit) {
        try {
            val list = withContext(Dispatchers.IO) { loadImages() }
            images = list
        } catch (_: Throwable) {
            loadFailed = true
            images = emptyList()
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 320.dp, max = 680.dp)
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    t("Book illustrations"),
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                images?.let {
                    Text(t("{count} images").replace("{count}", it.size.toString()), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            val current = images
            when {
                current == null -> Box(
                    modifier = Modifier.fillMaxWidth().height(260.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(10.dp))
                        Text(t("Loading illustrations..."), fontSize = 13.sp)
                    }
                }
                loadFailed || current.isEmpty() -> Box(
                    modifier = Modifier.fillMaxWidth().height(200.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(t("No illustrations found in this book"), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(current, key = { it.id }) { entry ->
                        LaunchedEffect(entry.id) {
                            if (!bitmaps.containsKey(entry.id)) {
                                val dataUrl = try {
                                    withContext(Dispatchers.IO) { loadThumb(entry.id) }
                                } catch (ce: kotlinx.coroutines.CancellationException) {
                                    throw ce
                                } catch (_: Throwable) {
                                    ""
                                }
                                if (dataUrl.isNotBlank()) {
                                    // Base64 + bitmap decode off the UI thread: scrolling the
                                    // grid used to decode thumbnails on main and drop frames.
                                    val bmp = withContext(Dispatchers.Default) {
                                        runCatching {
                                            val comma = dataUrl.indexOf(',')
                                            val b64 = if (dataUrl.startsWith("data:") && comma > 0) {
                                                dataUrl.substring(comma + 1)
                                            } else {
                                                dataUrl
                                            }
                                            if (b64.isBlank()) return@runCatching null
                                            val bytes = Base64.decode(b64, Base64.DEFAULT)
                                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                        }.getOrNull()
                                    }
                                    if (bmp != null && !bitmaps.containsKey(entry.id)) {
                                        bitmaps[entry.id] = bmp.asImageBitmap()
                                    }
                                }
                            }
                        }
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                                .clickable { onSelectImage(entry.id) }
                                .padding(6.dp),
                        ) {
                            Box(
                                modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surface),
                                contentAlignment = Alignment.Center,
                            ) {
                                val bmp = bitmaps[entry.id]
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp,
                                        contentDescription = entry.label,
                                        modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                                        contentScale = ContentScale.Fit,
                                    )
                                } else {
                                    Text("#${entry.id + 1}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = entry.label.ifBlank { t("Illustration {n}").replace("{n}", (entry.id + 1).toString()) },
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            if (entry.sectionTitle.isNotBlank()) {
                                Text(
                                    text = entry.sectionTitle,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text(t("Close"))
            }
        }
    }
}
