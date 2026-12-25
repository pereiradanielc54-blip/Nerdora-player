package com.nerdora.player.ui

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.nerdora.player.MediaPermissions
import com.nerdora.player.model.MediaKind
import com.nerdora.player.model.NerdoraMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale

private const val GALLERY_PAGE_SIZE = 400

private data class GalleryItem(
    val id: Long,
    val uri: Uri,
    val kind: MediaKind,
    val title: String,
    val bucketId: String,
    val bucketName: String,
    val dateAddedSeconds: Long,
    val dateModifiedSeconds: Long,
    val sizeBytes: Long,
    val mimeType: String,
    val durationMs: Long,
    val width: Int,
    val height: Int
) {
    val key: String get() = "${kind.name}-$id"

    fun toMedia(): NerdoraMedia = NerdoraMedia(
        id = "gallery-${kind.name.lowercase()}-$id",
        kind = kind,
        url = uri.toString(),
        thumbnailUrl = if (kind == MediaKind.IMAGE) uri.toString() else null,
        title = title,
        description = bucketName,
        durationMs = durationMs,
        dateAddedSeconds = dateAddedSeconds,
        dateModifiedSeconds = dateModifiedSeconds,
        folder = bucketName,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        width = width,
        height = height
    )
}

private data class GalleryAlbum(
    val bucketId: String,
    val name: String,
    val items: List<GalleryItem>
)

@Composable
fun GalleryScreen(
    onOpenItems: (List<NerdoraMedia>, Int) -> Unit,
    onRequestPermissions: () -> Unit
) {
    val context = LocalContext.current
    var filterName by rememberSaveable { mutableStateOf("ALL") }
    var viewName by rememberSaveable { mutableStateOf("DATES") }
    var selectedBucket by rememberSaveable { mutableStateOf<String?>(null) }
    var limit by rememberSaveable { mutableIntStateOf(GALLERY_PAGE_SIZE) }
    var refreshEpoch by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var allItems by remember { mutableStateOf<List<GalleryItem>>(emptyList()) }

    val hasPhotoAccess = MediaPermissions.hasPhotoAccess(context)
    val hasVideoAccess = MediaPermissions.hasVideoAccess(context)
    val hasAccess = hasPhotoAccess || hasVideoAccess

    LaunchedEffect(limit, refreshEpoch, hasPhotoAccess, hasVideoAccess) {
        if (!hasAccess) {
            allItems = emptyList()
            loading = false
            return@LaunchedEffect
        }
        loading = true
        loadError = null
        val result = withContext(Dispatchers.IO) {
            runCatching { loadGalleryItems(context, limit, hasPhotoAccess, hasVideoAccess) }
        }
        result.onSuccess { allItems = it }
            .onFailure { loadError = it.message ?: "Não foi possível ler a galeria do aparelho." }
        loading = false
    }

    val filtered = remember(allItems, filterName) {
        when (filterName) {
            "IMAGE" -> allItems.filter { it.kind == MediaKind.IMAGE }
            "VIDEO" -> allItems.filter { it.kind == MediaKind.VIDEO }
            else -> allItems
        }
    }
    val albums = remember(filtered) {
        filtered.groupBy { it.bucketId }
            .map { (bucketId, items) ->
                GalleryAlbum(bucketId, items.first().bucketName.ifBlank { "Sem álbum" }, items)
            }
            .sortedWith(compareByDescending<GalleryAlbum> { it.items.maxOfOrNull { item -> item.dateAddedSeconds } ?: 0L }
                .thenBy { it.name.lowercase() })
    }
    val selectedAlbum = albums.firstOrNull { it.bucketId == selectedBucket }

    BackHandler(enabled = selectedAlbum != null) { selectedBucket = null }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        selectedAlbum?.name ?: "Galeria",
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        when {
                            selectedAlbum != null -> "${selectedAlbum.items.size} item(ns) neste álbum"
                            filtered.isNotEmpty() -> "${filtered.size} foto(s) e vídeo(s) recentes"
                            else -> "Fotos e vídeos do aparelho"
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                }
                IconButton(onClick = { refreshEpoch++ }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Atualizar galeria")
                }
            }

            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = filterName == "ALL",
                    onClick = { filterName = "ALL"; selectedBucket = null },
                    label = { Text("Tudo") }
                )
                FilterChip(
                    selected = filterName == "IMAGE",
                    onClick = { filterName = "IMAGE"; selectedBucket = null },
                    label = { Text("Fotos") },
                    leadingIcon = { Icon(Icons.Rounded.Image, null, Modifier.size(18.dp)) }
                )
                FilterChip(
                    selected = filterName == "VIDEO",
                    onClick = { filterName = "VIDEO"; selectedBucket = null },
                    label = { Text("Vídeos") },
                    leadingIcon = { Icon(Icons.Rounded.Movie, null, Modifier.size(18.dp)) }
                )
                FilterChip(
                    selected = viewName == "DATES",
                    onClick = { viewName = "DATES"; selectedBucket = null },
                    label = { Text("Por data") }
                )
                FilterChip(
                    selected = viewName == "ALBUMS",
                    onClick = { viewName = "ALBUMS" },
                    label = { Text("Álbuns") },
                    leadingIcon = { Icon(Icons.Rounded.Collections, null, Modifier.size(18.dp)) }
                )
            }

            when {
                !hasAccess -> GalleryEmpty(
                    title = "Permita acesso às fotos e vídeos",
                    message = "A galeria lê somente o índice de mídia do Android. Nada é enviado para a internet.",
                    actionLabel = "Permitir",
                    onAction = onRequestPermissions
                )
                loading && allItems.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text("Carregando galeria…")
                    }
                }
                loadError != null && allItems.isEmpty() -> GalleryEmpty(
                    title = "Não foi possível abrir a galeria",
                    message = loadError.orEmpty(),
                    actionLabel = "Tentar de novo",
                    onAction = { refreshEpoch++ }
                )
                filtered.isEmpty() -> GalleryEmpty(
                    title = "Nada por aqui ainda",
                    message = "Quando houver fotos ou vídeos neste aparelho, eles aparecem nesta galeria.",
                    actionLabel = "Atualizar",
                    onAction = { refreshEpoch++ }
                )
                selectedAlbum != null -> GalleryGrid(
                    items = selectedAlbum.items,
                    groupedByDate = true,
                    canLoadMore = allItems.size >= limit,
                    loadingMore = loading,
                    onLoadMore = { limit += GALLERY_PAGE_SIZE },
                    onOpenItems = onOpenItems
                )
                viewName == "ALBUMS" -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 150.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(albums, key = { it.bucketId }) { album ->
                        Column(Modifier.clickable { selectedBucket = album.bucketId }) {
                            GalleryThumbnail(
                                item = album.items.first(),
                                modifier = Modifier.fillMaxWidth().aspectRatio(1.25f)
                                    .clip(RoundedCornerShape(14.dp))
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                album.name,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${album.items.size} item(ns)",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp
                            )
                        }
                    }
                    if (allItems.size >= limit) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            GalleryLoadMore(loading) { limit += GALLERY_PAGE_SIZE }
                        }
                    }
                }
                else -> GalleryGrid(
                    items = filtered,
                    groupedByDate = true,
                    canLoadMore = allItems.size >= limit,
                    loadingMore = loading,
                    onLoadMore = { limit += GALLERY_PAGE_SIZE },
                    onOpenItems = onOpenItems
                )
            }
        }
    }
}

@Composable
private fun GalleryGrid(
    items: List<GalleryItem>,
    groupedByDate: Boolean,
    canLoadMore: Boolean,
    loadingMore: Boolean,
    onLoadMore: () -> Unit,
    onOpenItems: (List<NerdoraMedia>, Int) -> Unit
) {
    val mediaItems = remember(items) { items.map { it.toMedia() } }
    val groups = remember(items, groupedByDate) {
        if (groupedByDate) items.groupBy { galleryDateLabel(it.dateAddedSeconds) }
        else mapOf("" to items)
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 104.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(4.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        groups.forEach { (label, groupItems) ->
            if (label.isNotBlank()) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "header-$label") {
                    Text(
                        label,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        modifier = Modifier.padding(start = 10.dp, top = 16.dp, bottom = 8.dp)
                    )
                }
            }
            itemsIndexed(groupItems, key = { _, item -> item.key }) { _, item ->
                Box(
                    Modifier.aspectRatio(1f).clip(RoundedCornerShape(6.dp))
                        .clickable {
                            val index = items.indexOfFirst { it.key == item.key }.coerceAtLeast(0)
                            onOpenItems(mediaItems, index)
                        }
                ) {
                    GalleryThumbnail(item = item, modifier = Modifier.fillMaxSize())
                    if (item.kind == MediaKind.VIDEO) {
                        Row(
                            Modifier.align(Alignment.BottomEnd).padding(5.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.Black.copy(alpha = 0.62f))
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                            if (item.durationMs > 0L) {
                                Text(
                                    formatGalleryDuration(item.durationMs),
                                    color = Color.White,
                                    fontSize = 10.sp
                                )
                            }
                        }
                    }
                }
            }
        }
        if (canLoadMore) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "load-more") {
                GalleryLoadMore(loadingMore, onLoadMore)
            }
        }
    }
}

@Composable
private fun GalleryThumbnail(item: GalleryItem, modifier: Modifier = Modifier) {
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (item.kind == MediaKind.IMAGE) {
            AsyncImage(
                model = item.uri,
                contentDescription = item.title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            val context = LocalContext.current
            val bitmap by produceState<Bitmap?>(initialValue = null, item.uri) {
                value = withContext(Dispatchers.IO) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        runCatching {
                            context.contentResolver.loadThumbnail(item.uri, Size(360, 360), null)
                        }.getOrNull()
                    } else {
                        null
                    }
                }
            }
            val thumb = bitmap
            if (thumb != null) {
                Image(
                    bitmap = thumb.asImageBitmap(),
                    contentDescription = item.title,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Rounded.Movie,
                        contentDescription = item.title,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(34.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun GalleryLoadMore(loading: Boolean, onLoadMore: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().padding(vertical = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(28.dp))
        } else {
            TextButton(onClick = onLoadMore) { Text("Carregar mais antigos") }
        }
    }
}

@Composable
private fun GalleryEmpty(
    title: String,
    message: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Rounded.Collections,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(52.dp)
            )
            Spacer(Modifier.height(14.dp))
            Text(title, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                message,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp
            )
            Spacer(Modifier.height(18.dp))
            Button(onClick = onAction) { Text(actionLabel) }
        }
    }
}

private fun loadGalleryItems(
    context: Context,
    limit: Int,
    includeImages: Boolean,
    includeVideos: Boolean
): List<GalleryItem> {
    val result = ArrayList<GalleryItem>()
    if (includeImages) {
        result += queryGalleryCollection(
            context = context,
            collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            kind = MediaKind.IMAGE,
            limit = limit
        )
    }
    if (includeVideos) {
        result += queryGalleryCollection(
            context = context,
            collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            kind = MediaKind.VIDEO,
            limit = limit
        )
    }
    return result
        .sortedByDescending { it.dateAddedSeconds }
        .take(limit)
}

private fun queryGalleryCollection(
    context: Context,
    collection: Uri,
    kind: MediaKind,
    limit: Int
): List<GalleryItem> {
    val projection = arrayOf(
        MediaStore.MediaColumns._ID,
        MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.DATE_ADDED,
        MediaStore.MediaColumns.DATE_MODIFIED,
        MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.MIME_TYPE,
        MediaStore.MediaColumns.BUCKET_ID,
        MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
        MediaStore.MediaColumns.WIDTH,
        MediaStore.MediaColumns.HEIGHT
    ) + if (kind == MediaKind.VIDEO) arrayOf(MediaStore.Video.Media.DURATION) else emptyArray()
    val args = Bundle().apply {
        putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, limit)
        putStringArray(
            android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS,
            arrayOf(MediaStore.MediaColumns.DATE_ADDED)
        )
        putInt(
            android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION,
            android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING
        )
    }
    val items = ArrayList<GalleryItem>()
    context.contentResolver.query(collection, projection, args, null)?.use { cursor ->
        val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
        val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
        val addedCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
        val modifiedCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
        val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
        val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
        val bucketIdCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.BUCKET_ID)
        val bucketNameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
        val widthCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH)
        val heightCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT)
        val durationCol = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)

        while (cursor.moveToNext()) {
            val id = cursor.getLong(idCol)
            val bucketName = cursor.getString(bucketNameCol).orEmpty()
            items += GalleryItem(
                id = id,
                uri = ContentUris.withAppendedId(collection, id),
                kind = kind,
                title = cursor.getString(nameCol).orEmpty().ifBlank { "Sem nome" },
                bucketId = cursor.getString(bucketIdCol).orEmpty().ifBlank { bucketName },
                bucketName = bucketName,
                dateAddedSeconds = cursor.getLong(addedCol),
                dateModifiedSeconds = cursor.getLong(modifiedCol),
                sizeBytes = cursor.getLong(sizeCol),
                mimeType = cursor.getString(mimeCol).orEmpty(),
                durationMs = if (kind == MediaKind.VIDEO && durationCol >= 0) {
                    cursor.getLong(durationCol)
                } else {
                    0L
                },
                width = cursor.getInt(widthCol),
                height = cursor.getInt(heightCol)
            )
        }
    }
    return items
}

private fun galleryDateLabel(dateAddedSeconds: Long): String {
    if (dateAddedSeconds <= 0L) return "Sem data"
    val itemDay = Calendar.getInstance().apply {
        timeInMillis = dateAddedSeconds * 1000L
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val today = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val yesterday = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
    val monthStart = (today.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1) }
    return when {
        !itemDay.before(today) -> "Hoje"
        !itemDay.before(yesterday) -> "Ontem"
        !itemDay.before(monthStart) -> "Este mês"
        else -> {
            val month = itemDay.getDisplayName(Calendar.MONTH, Calendar.LONG, Locale("pt", "BR"))
                ?.replaceFirstChar { it.titlecase(Locale("pt", "BR")) }
                .orEmpty()
            "$month de ${itemDay.get(Calendar.YEAR)}"
        }
    }
}

private fun formatGalleryDuration(durationMs: Long): String {
    val totalSeconds = durationMs / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}
