package com.gisli.photoinbox

import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal const val SAFETY = "仅用于可信局域网  ·  FTP 明文传输"

internal data class Receiver(
    val ip: String? = null, val pin: String? = null, val starting: Boolean = false,
    val count: Int = 0, val status: String = SAFETY, val progress: Int = -1,
    val folder: String = "应用内相册", val notifications: Boolean = true
) {
    val online get() = pin != null
    val busy get() = progress != -1
}

internal class Actions(
    val toggle: () -> Unit = {}, val network: () -> Unit = {},
    val folder: () -> Unit = {}, val notifications: () -> Unit = {},
    val help: () -> Unit = {}, val export: (PhotoEntry) -> Unit = {}
)

// Activity-scoped session values never enter saved state. Only screen choices survive recreation.
class InboxUi {
    private var receiver by mutableStateOf(Receiver())
    private var revision by mutableIntStateOf(0)
    private var returnToTransfer by mutableIntStateOf(0)

    fun folder(label: String?) { receiver = receiver.copy(folder = label ?: "应用内相册") }
    fun notifications(on: Boolean) { receiver = receiver.copy(notifications = on) }
    fun address(ip: String?) {
        receiver = receiver.copy(ip = ip, status = if (receiver.status.startsWith("未找到局域网")) SAFETY else receiver.status)
    }
    fun notice(text: String) { receiver = receiver.copy(status = text) }
    fun refresh() { revision++ }
    fun showTransfer() { returnToTransfer++ }
    fun update(ip: String?, code: String?, starting: Boolean, count: Int, status: String, progress: Int) {
        receiver = receiver.copy(ip = ip, pin = code, starting = starting,
            count = count, status = status, progress = progress)
    }

    fun install(owner: MainActivity) {
        owner.enableEdgeToEdge(
            androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            owner.window.isNavigationBarContrastEnforced = false
        }
        val actions = Actions(owner::toggle, owner::switchNetwork, owner::chooseAlbum,
            owner::openNotifications, owner::help) { PhotoExport.save(owner, it) }
        owner.setContent {
            InboxTheme {
                val library = rememberLibrary(owner.applicationContext) { revision }
                Inbox(receiver, actions, library, returnToTransfer)
            }
        }
    }
}

private val Ink = Color(0xFF101417)
private val Lime = Color(0xFFD3F574)
private val Palette = darkColorScheme(
    primary = Lime, onPrimary = Color(0xFF1D2905), primaryContainer = Color(0xFF334323),
    onPrimaryContainer = Color(0xFFE1F6AB), secondary = Color(0xFFBFD1E1),
    secondaryContainer = Color(0xFF36432A), onSecondaryContainer = Lime,
    surface = Ink, background = Ink, surfaceContainer = Color(0xFF1B2125),
    surfaceContainerHigh = Color(0xFF272F34), surfaceVariant = Color(0xFF293137),
    onSurface = Color(0xFFF1F5F6), onBackground = Color(0xFFF1F5F6),
    onSurfaceVariant = Color(0xFFB6C2C8), outlineVariant = Color(0xFF364047)
)

@Composable internal fun InboxTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Palette, content = content)
}

@Composable
internal fun Inbox(receiver: Receiver, actions: Actions, library: Library, notification: Int = 0) {
    var album by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    val scroll = rememberScrollState()
    val grid = rememberLazyGridState()
    val thumbnails = remember { Thumbnails() }
    var viewer by remember { mutableStateOf<Viewer?>(null) }
    BackHandler(album || viewer != null) {
        if (viewer != null) viewer = null else album = false
    }
    LaunchedEffect(notification) {
        if (notification > 0) { viewer = null; album = false }
    }
    val snapshot = viewer
    if (snapshot != null) {
        PhotoBrowser(snapshot, actions.export) { viewer = null }
        return
    }
    val cs = MaterialTheme.colorScheme
    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            InboxNavigation(album, receiver) { album = it }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 20.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (!album) {
                    Image(painterResource(R.drawable.ic_launcher), null, Modifier.size(32.dp))
                    Spacer(Modifier.width(10.dp))
                }
                Text(if (album) "相册" else "相机收片", modifier = Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                if (album) Text("共 ${library.photos.size} 张", color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                IconButton(onClick = actions.help) {
                    Icon(painterResource(R.drawable.ic_help), "帮助与关于", tint = cs.onSurfaceVariant)
                }
            }
            AnimatedContent(album, Modifier.weight(1f).fillMaxWidth(), transitionSpec = {
                val direction = if (targetState) 1 else -1
                (fadeIn(tween(190)) + slideInHorizontally(tween(230)) { direction * it / 10 })
                    .togetherWith(fadeOut(tween(130)) + slideOutHorizontally(tween(160)) { -direction * it / 12 })
            }, label = "page") { showAlbum ->
                if (showAlbum) AlbumPage(library, thumbnails, grid, filter, { filter = it },
                    { list, index -> viewer = Viewer(list, index) }, { album = false })
                else TransferPage(receiver, actions, scroll)
            }
        }
    }
}

@Composable
private fun InboxNavigation(album: Boolean, receiver: Receiver, selectAlbum: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    NavigationBar(containerColor = cs.surfaceContainer, tonalElevation = 0.dp) {
        listOf("传输", "相册").forEachIndexed { index, label ->
            val transfer = index == 0
            val showStatus = transfer && album && receiver.online
            NavigationBarItem(
                selected = album != transfer,
                onClick = { selectAlbum(!transfer) },
                modifier = Modifier.testTag(if (transfer) "transferTab" else "albumTab"),
                icon = {
                    BadgedBox(badge = {
                        if (showStatus) Badge(containerColor = cs.primary)
                    }) {
                        Icon(painterResource(if (transfer) R.drawable.ic_transfer else R.drawable.ic_photos), null)
                    }
                },
                label = {
                    Text(when {
                        !showStatus || !receiver.busy -> label
                        receiver.progress < 0 -> "传输中"
                        else -> "传输 · ${receiver.progress}%"
                    })
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = cs.primary, selectedTextColor = cs.primary,
                    indicatorColor = cs.secondaryContainer
                )
            )
        }
    }
}

@Composable
private fun TransferPage(r: Receiver, actions: Actions, scroll: ScrollState) {
    val cs = MaterialTheme.colorScheme
    var confirmStop by remember { mutableStateOf(false) }
    if (confirmStop && r.online && r.busy) {
        AlertDialog(onDismissRequest = { confirmStop = false },
            title = { Text("停止手机接收？") },
            text = { Text("手机立即停止会中断当前照片。要传完这张再停，请在相机上按 MENU。") },
            confirmButton = { TextButton(onClick = { confirmStop = false; actions.toggle() }) { Text("立即停止") } },
            dismissButton = { TextButton(onClick = { confirmStop = false }) { Text("继续接收") } })
    }
    LaunchedEffect(r.busy) { if (!r.busy) confirmStop = false }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().verticalScroll(scroll)
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))
                .background(Brush.linearGradient(listOf(cs.surfaceContainerHigh, cs.surfaceContainer)))
                .padding(horizontal = 20.dp, vertical = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val tint by animateColorAsState(if (r.online) cs.primary else cs.onSurfaceVariant, label = "signal")
                    Box(Modifier.size(9.dp).background(tint, CircleShape))
                    Spacer(Modifier.width(9.dp))
                    Text(when { r.starting -> "正在开启"; r.online -> "接收已开启"; else -> "接收未开启" },
                        style = MaterialTheme.typography.titleMedium, color = tint,
                        modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                    LinkMark(r.online, r.busy)
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
                    KeyLabel("C1", "手机 IP", Modifier.weight(1f))
                    if (!r.online && !r.starting) TextButton(onClick = actions.network,
                        contentPadding = PaddingValues(horizontal = 6.dp)) { Text("切换网络") }
                }
                if (r.ip == null) Text("未连接", style = MaterialTheme.typography.headlineSmall)
                else SelectionContainer { Digits(r.ip, false) }
                HorizontalDivider(Modifier.padding(vertical = 17.dp), color = cs.outlineVariant)
                KeyLabel("C2", "配对码", Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Crossfade(r.pin, animationSpec = tween(180), label = "code") { pin ->
                    if (pin != null) Digits(pin, true)
                    else Text(if (r.starting) "正在生成配对码" else "开启接收后显示",
                        style = MaterialTheme.typography.titleMedium, color = cs.onSurfaceVariant,
                        modifier = Modifier.heightIn(min = 36.dp).wrapContentHeight())
                }
                Spacer(Modifier.height(18.dp))
                Button(onClick = {
                    if (r.busy && r.online) confirmStop = true else actions.toggle()
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("toggle"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (r.starting || r.online) cs.surfaceVariant else cs.primary,
                        contentColor = if (r.starting || r.online) cs.onSurface else cs.onPrimary
                    ), shape = RoundedCornerShape(18.dp)) {
                    if (r.starting) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else if (r.online) Box(Modifier.size(14.dp).background(cs.onSurface, RoundedCornerShape(3.dp)))
                    else Icon(painterResource(R.drawable.ic_transfer), null, Modifier.size(21.dp))
                    Spacer(Modifier.width(9.dp))
                    Text(when { r.starting -> "取消开启"; r.online -> "停止接收"; else -> "开启接收" },
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
            }
            AnimatedVisibility(r.online || r.starting || (r.status != SAFETY && r.status.isNotBlank())) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp).animateContentSize()) {
                    if (r.online) {
                        Text("本次已保存 ${r.count} 张", style = MaterialTheme.typography.titleMedium, color = cs.primary)
                        Spacer(Modifier.height(6.dp))
                    }
                    if (r.status != SAFETY) Text(r.status, style = MaterialTheme.typography.bodyMedium)
                    if (r.busy) {
                        Spacer(Modifier.height(10.dp))
                        if (r.progress < 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else {
                            val amount by animateFloatAsState(r.progress / 100f, tween(160), label = "batch")
                            LinearProgressIndicator(progress = { amount }, modifier = Modifier.fillMaxWidth())
                            Text("整批进度  ${r.progress}%", style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(top = 5.dp), color = cs.onSurfaceVariant)
                        }
                    }
                }
            }
            Surface(onClick = actions.folder, enabled = !r.online && !r.starting,
                shape = RoundedCornerShape(19.dp), color = cs.surfaceContainer) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_folder), null, tint = cs.secondary)
                    Column(Modifier.weight(1f).padding(horizontal = 13.dp)) {
                        Text("保存位置", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                        Text(r.folder, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    }
                    if (!r.online && !r.starting) Text("更改", style = MaterialTheme.typography.labelLarge, color = cs.primary)
                }
            }
            Column(Modifier.padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (r.online) "在相机上按 C1 输入手机 IP，C2 输入配对码。"
                    else "让相机连接同一 Wi-Fi 或手机的 2.4 GHz 热点。", style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant)
                Text(SAFETY, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                if (!r.notifications) TextButton(onClick = actions.notifications) { Text("开启通知，查看后台进度") }
            }
        }
    }
}

@Composable
private fun KeyLabel(key: String, name: String, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(key, Modifier.border(1.dp, colors.outlineVariant, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace, color = colors.secondary)
        Spacer(Modifier.width(8.dp))
        Text(name, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun Digits(text: String, pin: Boolean) {
    // Keep the full value and allow wrapping if even the minimum size would not fit.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val limit = if (pin) 38.sp else 34.sp
        val maxSize = with(density) {
            val width = (maxWidth.toPx() - 2.dp.toPx()).coerceAtLeast(1f)
            val px = width / (text.length * if (pin) .72f else .61f)
            px.toSp().value.coerceIn(14f, limit.value).sp
        }
        BasicText(text, modifier = Modifier.fillMaxWidth().testTag(if (pin) "pin" else "ip"),
            style = TextStyle(fontSize = maxSize, fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.Monospace, textDirection = TextDirection.Ltr,
                letterSpacing = if (pin) .09.sp * maxSize.value else 0.sp,
                color = if (pin) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface))
    }
}

@Composable
private fun LinkMark(online: Boolean, moving: Boolean) {
    val cs = MaterialTheme.colorScheme
    val color by animateColorAsState(if (online) cs.primary else cs.onSurfaceVariant, label = "link")
    val phase = if (moving) rememberInfiniteTransition(label = "packet").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1150,easing = LinearEasing)), label = "travel"
    ) else null
    Canvas(Modifier.size(96.dp,34.dp)) {
        val s = size.height / 34
        val line = Stroke(1.8f*s, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val camera = Path().apply {
            moveTo(4*s,9*s); lineTo(9*s,9*s); lineTo(12*s,5*s); lineTo(21*s,5*s)
            lineTo(24*s,9*s); lineTo(30*s,9*s); lineTo(30*s,28*s); lineTo(4*s,28*s); close()
        }
        drawPath(camera,color,style = line)
        drawCircle(color,6*s,Offset(17*s,18*s),style = line)
        drawRoundRect(color,Offset(74*s,3*s),Size(17*s,28*s),
            androidx.compose.ui.geometry.CornerRadius(3*s),style = line)
        drawLine(color,Offset(81*s,27*s),Offset(84*s,27*s),2*s,StrokeCap.Round)
        repeat(5) { drawCircle(color.copy(alpha=.5f),1.3f*s,Offset((38+it*7)*s,17*s)) }
        if (phase != null) drawCircle(color,3*s,Offset((38+28*phase.value)*s,17*s))
    }
}

@Preview(widthDp = 320,heightDp = 680,fontScale = 1.4f)
@Composable private fun NarrowPreview() {
    InboxTheme { Inbox(Receiver(ip = "192.168.255.254"), Actions(), Library(emptyList())) }
}
@Preview(widthDp = 393,heightDp = 840)
@Composable private fun ReceivingPreview() {
    InboxTheme { Inbox(Receiver("192.168.43.1","001234",false,12,"正在接收 DSC01234.ARW",46),
        Actions(),Library(emptyList())) }
}
