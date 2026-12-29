package com.gisli.photoinbox

import android.content.Context
import android.graphics.Bitmap
import android.text.format.Formatter
import android.util.LruCache
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal class Library(val photos: List<PhotoEntry>, val loading: Boolean = false)
internal class Viewer(val files: List<PhotoEntry>, val first: Int)

@Composable
internal fun rememberLibrary(context: Context, revision: () -> Int): Library {
    var items by remember { mutableStateOf(Library(emptyList(),true)) }
    LaunchedEffect(context) {
        // Coalesce rapid transfers. A scan in progress completes before starting the next one.
        snapshotFlow { revision() }.collect {
            val scanned = withContext(Dispatchers.IO) { Gallery.scan(context).distinctBy { it.uri } }
            if (items.loading || items.photos != scanned) items = Library(scanned)
        }
    }
    return items
}

internal class Thumbnails : LruCache<PhotoEntry,Bitmap>(
    minOf(16L shl 20, Runtime.getRuntime().maxMemory()/8).toInt()
) {
    override fun sizeOf(key: PhotoEntry, value: Bitmap) = value.allocationByteCount
    val permits = Semaphore(2)
}

@Composable
internal fun AlbumPage(
    library: Library, cache: Thumbnails, grid: LazyGridState, filter: Int, onFilter: (Int) -> Unit,
    open: (List<PhotoEntry>,Int) -> Unit, transfer: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val files = remember(library, filter) {
        if (filter == 0) library.photos
        else library.photos.filter { Gallery.isRaw(it) == (filter == 2) }
    }
    Column(Modifier.fillMaxSize().testTag("album")) {
        if (library.photos.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("全部", "JPEG", "RAW").forEachIndexed { index, label ->
                    FilterChip(selected = filter == index, onClick = {
                        onFilter(index)
                        scope.launch { grid.scrollToItem(0) }
                    }, label = { Text(label) })
                }
            }
        }
        if (library.loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else if (files.isEmpty()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(painterResource(R.drawable.ic_photos), null, Modifier.size(52.dp), tint = cs.primary)
                Spacer(Modifier.height(16.dp))
                Text(if (library.photos.isEmpty()) "还没有收到照片" else "没有匹配的照片",
                    style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                if (library.photos.isEmpty()) {
                    Text("从相机上传的原片会显示在这里。", color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(18.dp))
                    FilledTonalButton(onClick = transfer) { Text("前往传输") }
                } else TextButton(onClick = { onFilter(0) }) { Text("查看全部") }
            }
        } else {
            LazyVerticalGrid(columns = GridCells.Adaptive(100.dp), state = grid,
                contentPadding = PaddingValues(10.dp), horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxSize()) {
                itemsIndexed(files, key = { _, photo -> photo.uri.toString() }) { index, photo ->
                    Thumbnail(photo, cache, Modifier.animateItem()) { open(files,index) }
                }
            }
        }
    }
}

@Composable
private fun Thumbnail(photo: PhotoEntry, cache: Thumbnails, modifier: Modifier, open: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val cs = MaterialTheme.colorScheme
    key(photo) {
        var loaded by remember { mutableStateOf(false) }
        var bitmap by remember { mutableStateOf(cache.get(photo)) }
        LaunchedEffect(photo) {
            if (bitmap == null) {
                bitmap = cache.permits.withPermit {
                    withContext(Dispatchers.IO) { Gallery.decode(context,photo,420) }
                }
                bitmap?.let { cache.put(photo,it) }
            }
            loaded = true
        }
        Box(modifier.aspectRatio(1f).clip(RoundedCornerShape(11.dp)).background(cs.surfaceContainerHigh)
            .clickable(onClickLabel = "查看 ${photo.name}",onClick = open)) {
            val image = bitmap
            if (image != null) Image(image.asImageBitmap(), photo.name, Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop)
            else if (loaded) Text(photo.name, Modifier.align(Alignment.Center).padding(6.dp),
                style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
            if (Gallery.isRaw(photo)) Text("RAW", Modifier.align(Alignment.BottomStart).padding(5.dp)
                .background(Color.Black.copy(alpha = .7f), RoundedCornerShape(5.dp))
                .padding(horizontal = 6.dp,vertical = 2.dp), color = Color.White,
                style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
internal fun PhotoBrowser(viewer: Viewer, export: (PhotoEntry) -> Unit, close: () -> Unit) {
    val pager = rememberPagerState(initialPage = viewer.first) { viewer.files.size }
    val context = LocalContext.current
    val photo = viewer.files[pager.currentPage]
    var chrome by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(state = pager, userScrollEnabled = !zoomed, modifier = Modifier.fillMaxSize()) { page ->
            FullPhoto(viewer.files[page], pager.currentPage == page, { zoomed = it }, { chrome = !chrome })
        }
        AnimatedVisibility(chrome,Modifier.align(Alignment.TopCenter),enter = fadeIn(),exit = fadeOut()) {
            Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha=.72f)).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = close) { Text("关闭") }
                Text("${pager.currentPage+1} / ${viewer.files.size}",Modifier.weight(1f),textAlign = TextAlign.Center)
                TextButton(onClick = { export(photo) }) { Text("导出原图") }
            }
        }
        AnimatedVisibility(chrome,Modifier.align(Alignment.BottomCenter),enter = fadeIn(),exit = fadeOut()) {
            Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha=.72f))
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(8.dp),verticalAlignment = Alignment.CenterVertically) {
                fun move(direction: Int) {
                    zoomed = false
                    scope.launch { pager.animateScrollToPage((pager.currentPage + direction).coerceIn(viewer.files.indices)) }
                }
                TextButton(enabled = pager.currentPage>0, onClick = { move(-1) }) { Text("上一张") }
                Column(Modifier.weight(1f),horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(photo.name, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                    Text(Formatter.formatFileSize(context,photo.length()),style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(enabled = pager.currentPage < viewer.files.lastIndex, onClick = { move(1) }) { Text("下一张") }
            }
        }
    }
}

@Composable
private fun FullPhoto(photo: PhotoEntry, current: Boolean, onZoom: (Boolean) -> Unit, onTap: () -> Unit) {
    val context = LocalContext.current.applicationContext
    var image by remember(photo) { mutableStateOf<Bitmap?>(null) }
    var loaded by remember(photo) { mutableStateOf(false) }
    LaunchedEffect(photo) {
        val side = minOf(2048, kotlin.math.sqrt(Runtime.getRuntime().maxMemory()/64.0).toInt())
        image = withContext(Dispatchers.IO) { Gallery.decode(context,photo,side) }
        loaded = true
    }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val bitmap = image
        if (bitmap == null) {
            Box(Modifier.fillMaxSize().clickable(onClick = onTap).safeDrawingPadding().padding(24.dp),
                contentAlignment = Alignment.Center) {
                if (loaded) Text("暂无可用预览，可导出原图查看", textAlign = TextAlign.Center)
                else CircularProgressIndicator()
            }
        } else {
            var zoom by remember(photo,current) { mutableFloatStateOf(1f) }
            var offset by remember(photo,current) { mutableStateOf(Offset.Zero) }
            val width = constraints.maxWidth.toFloat()
            val height = constraints.maxHeight.toFloat()
            val fit = minOf(width / bitmap.width, height / bitmap.height)
            fun transform(scale: Float, pan: Offset, center: Offset = Offset.Zero) {
                val next = (zoom * scale).coerceIn(1f,6f)
                val x = ((bitmap.width*fit*next-width)/2).coerceAtLeast(0f)
                val y = ((bitmap.height*fit*next-height)/2).coerceAtLeast(0f)
                val shift = offset + pan + (center - offset) * (1f-next/zoom)
                offset = Offset(shift.x.coerceIn(-x,x),shift.y.coerceIn(-y,y))
                zoom = next
                if (current) onZoom(zoom > 1.01f)
            }
            // The activity handles rotation in place. Clamp the pan to the new viewport.
            LaunchedEffect(width, height) { transform(1f, Offset.Zero) }
            val transformState = rememberTransformableState { scale, pan, _ -> transform(scale,pan) }
            Image(bitmap.asImageBitmap(),photo.name,Modifier.fillMaxSize()
                .pointerInput(photo, current, width, height) {
                    detectTapGestures(onTap = { onTap() }, onDoubleTap = {
                        transform(if (zoom > 1f) 1f / zoom else 2.5f,Offset.Zero,it-Offset(width/2,height/2))
                    })
                }
                .transformable(state = transformState, canPan = { zoom > 1f })
                .graphicsLayer { scaleX=zoom; scaleY=zoom; translationX=offset.x; translationY=offset.y },
                contentScale = ContentScale.Fit)
        }
    }
}

@Preview(widthDp = 360, heightDp = 740)
@Composable private fun EmptyLibraryPreview() {
    InboxTheme { Surface { AlbumPage(Library(emptyList()), remember { Thumbnails() },
        rememberLazyGridState(), 0, {}, { _,_ -> }, {}) } }
}
