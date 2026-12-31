package com.music.bitchord.agent

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import coil3.compose.AsyncImage
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.BrowseItem
import com.music.bitchord.data.model.PlaylistPrivacy
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.MusicLink
import com.music.bitchord.playback.SleepTimer
import com.music.bitchord.playback.rememberMediaController
import com.music.bitchord.ui.icons.SfIcons
import com.music.bitchord.ui.motion.AuroraColors
import com.music.bitchord.ui.motion.rememberAuroraPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder

private data class PlaylistCard(
    val playlistId: String,
    val title: String,
    val trackCount: Int,
    val privacyLabel: String,
    val thumbnailUrl: String?,
)

private data class InfoCard(
    val title: String,
    val snippet: String,
    val url: String,
    val source: String,
)

private data class Line(
    val mine: Boolean,
    val text: String,
    val error: Boolean = false,
    val albums: List<BrowseItem> = emptyList(),
    val playlists: List<PlaylistCard> = emptyList(),
    val infos: List<InfoCard> = emptyList(),
)

/** Giữ hội thoại khi đóng màn hình, mất khi tắt app. */
private val chat = mutableStateListOf<Line>()

/** Sống cùng app: đóng màn trợ lý giữa chừng thì yêu cầu vẫn chạy tiếp. */
private val agentScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
private var agentBusy by mutableStateOf(false)
private var agentStatus by mutableStateOf("")
private var latestController: MediaController? = null

/** Nút mở trợ lý: quả cầu cực quang xoay mềm. */
@Composable
fun AgentButton(height: Dp) {
    var open by remember { mutableStateOf(false) }
    Box(
        Modifier.size(height).clip(CircleShape).clickable { open = true },
        contentAlignment = Alignment.Center,
    ) {
        AuroraOrb(height * 0.64f, fast = false)
    }
    if (open) AgentDialog(onDismiss = { open = false })
}

private val Aurora = AuroraColors

/** Góc xoay lấy từ nhịp cực quang chung; turns là số vòng nguyên mỗi chu kỳ. */
@Composable
private fun auroraAngle(turns: Int): State<Float> {
    val phase = rememberAuroraPhase()
    val count by rememberUpdatedState(turns)
    return remember(phase) { derivedStateOf { phase.value * 360f * count % 360f } }
}

@Composable
private fun AuroraOrb(size: Dp, fast: Boolean) {
    val angle by auroraAngle(if (fast) 10 else 3)
    Canvas(Modifier.size(size)) {
        rotate(angle) {
            drawCircle(Brush.sweepGradient(Aurora))
            drawCircle(
                Brush.radialGradient(
                    listOf(Color.White.copy(alpha = 0.88f), Color.Transparent),
                    radius = this.size.minDimension * 0.44f,
                ),
            )
        }
    }
}

@Composable
private fun TypingDots(status: String) {
    val wave = rememberInfiniteTransition(label = "dots")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp, 18.dp, 18.dp, 6.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .border(0.75.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(18.dp, 18.dp, 18.dp, 6.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            repeat(3) { i ->
                val up by wave.animateFloat(
                    0f, 1f,
                    infiniteRepeatable(tween(420), RepeatMode.Reverse, initialStartOffset = StartOffset(i * 140)),
                    label = "dot",
                )
                Box(Modifier.offset(y = (-4.5f * up).dp).size(7.dp).clip(CircleShape).background(Aurora[i % Aurora.size]))
            }
        }
        if (status.isNotBlank()) {
            Text(
                status,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
            )
        }
    }
}

@Composable
private fun GlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    Box(
        modifier = modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(onSurface.copy(alpha = 0.09f))
            .border(0.75.dp, Color.White.copy(alpha = 0.18f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

private fun openAlbum(item: BrowseItem) {
    MusicLink.consume(Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/browse/${item.browseId}")))
}

private fun openPlaylist(playlistId: String) {
    MusicLink.consume(Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/playlist?list=${playlistId.removePrefix("VL")}")))
}

private fun openExternalUrl(context: Context, url: String) {
    if (url.startsWith("https://") || url.startsWith("http://")) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

/** Trợ lý AI dạng pop-up thiết kế Material 3 pha lẫn Liquid Glass. */
@Composable
fun AgentDialog(onDismiss: () -> Unit) {
    val controller = rememberMediaController()
    val lines = chat
    var dialogAlive by remember { mutableStateOf(true) }
    SideEffect { latestController = controller }
    DisposableEffect(Unit) {
        onDispose {
            dialogAlive = false
            latestController = null
        }
    }

    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("agent_ai", Context.MODE_PRIVATE) }
    var urlInput by remember { mutableStateOf(prefs.getString("url", "").orEmpty()) }
    var keyInput by remember { mutableStateOf(prefs.getString("key", "").orEmpty()) }
    var modelInput by remember { mutableStateOf(prefs.getString("model", "").orEmpty()) }
    var setup by remember { mutableStateOf(keyInput.isBlank()) }
    var input by remember { mutableStateOf("") }
    val list = rememberLazyListState()

    val cs = MaterialTheme.colorScheme
    val isDark = cs.surface.red * 0.299f + cs.surface.green * 0.587f + cs.surface.blue * 0.114f < 0.5f
    val glassBase = if (isDark) Color(0xFF14161E).copy(alpha = 0.80f) else Color(0xFFF6F7FB).copy(alpha = 0.84f)
    val cardBorder = Brush.verticalGradient(
        if (isDark) listOf(Color.White.copy(alpha = 0.26f), Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = 0.14f))
        else listOf(Color.White.copy(alpha = 0.85f), Color.Black.copy(alpha = 0.08f), Color.White.copy(alpha = 0.55f)),
    )

    LaunchedEffect(lines.size, agentBusy) {
        if (lines.isNotEmpty()) list.animateScrollToItem(lines.lastIndex)
    }

    fun send(customText: String? = null) {
        val text = (customText ?: input).trim()
        if (text.isEmpty() || agentBusy) return
        val url = prefs.getString("url", "").orEmpty()
        val key = prefs.getString("key", "").orEmpty()
        val model = prefs.getString("model", "").orEmpty()
        lines += Line(true, text)
        if (customText == null) input = ""
        if (key.isEmpty()) {
            lines += Line(false, "Chưa có API key cho trợ lý. Bấm biểu tượng cài đặt ở góc trên để nhập.", error = true)
            return
        }
        agentBusy = true
        agentStatus = "Đang suy nghĩ…"
        val playing = controller?.currentMediaItem?.mediaMetadata?.let { "${it.title ?: ""} - ${it.artist ?: ""}" }.orEmpty()
        val history = lines.filterNot { it.error }.takeLast(12).dropWhile { !it.mine }
        agentScope.launch {
            val outcome = runCatching {
                var json = withContext(Dispatchers.IO) { ask(url, key, model, history, playing) }
                var actions = json.optJSONArray("actions")

                // Tra thông tin web/Wikipedia nếu AI yêu cầu
                val searchQueries = extractWebQueries(actions)
                val infoCards = if (searchQueries.isNotEmpty()) {
                    agentStatus = "Đang tra thông tin…"
                    withContext(Dispatchers.IO) { searchQueries.flatMap { lookupInfo(it) }.distinctBy { it.url }.take(4) }
                } else emptyList()

                if (infoCards.isNotEmpty() && shouldSynthesize(json.optString("reply"))) {
                    agentStatus = "Đang tổng hợp…"
                    val facts = infoCards.joinToString("\n\n") { "[${it.source}] ${it.title}: ${it.snippet}" }
                    val followHistory = history + Line(false, "Đã tìm thấy dữ liệu tham khảo:\n$facts\nHãy trả lời ngắn gọn, tự nhiên câu hỏi cuối của người dùng dựa trên dữ liệu này (không cần gọi web_search nữa).")
                    val refined = runCatching { withContext(Dispatchers.IO) { ask(url, key, model, followHistory, playing) } }.getOrNull()
                    if (refined != null) {
                        json = refined
                        actions = refined.optJSONArray("actions")
                    }
                }

                // Tạo playlist tự động trên YouTube Music
                val createdPlaylists = if (hasAction(actions, "create_playlist")) {
                    agentStatus = "Đang tạo playlist…"
                    createPlaylistsFromActions(actions)
                } else emptyList<PlaylistCard>() to ""

                val albums = findAlbums(actions)
                val done = perform(actions, latestController)
                val replyText = listOf(json.optString("reply"), done.text, createdPlaylists.second)
                    .filter { it.isNotBlank() }
                    .joinToString("\n")
                Triple(
                    Line(
                        mine = false,
                        text = replyText.ifBlank { "Xong rồi nhé!" },
                        albums = albums,
                        playlists = createdPlaylists.first,
                        infos = infoCards,
                    ),
                    actions,
                    createdPlaylists.first,
                )
            }
            agentBusy = false
            agentStatus = ""
            outcome.onSuccess { (line, actions, created) ->
                lines += line
                if (dialogAlive) {
                    val wantsOpenAlbum = hasAction(actions, "open_album")
                    if (wantsOpenAlbum) {
                        line.albums.firstOrNull()?.let { openAlbum(it); onDismiss(); return@onSuccess }
                    }
                    val wantsOpenPlaylist = (0 until (actions?.length() ?: 0)).any {
                        val a = actions?.optJSONObject(it)
                        a?.optString("type") == "create_playlist" && a.optBoolean("open", false)
                    }
                    if (wantsOpenPlaylist) {
                        created.firstOrNull()?.let { openPlaylist(it.playlistId); onDismiss() }
                    }
                }
            }.onFailure {
                lines += Line(false, "Không gọi được AI: ${it.message}", error = true)
            }
        }
    }

    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = if (isDark) 0.42f else 0.24f))
                .systemBarsPadding()
                .imePadding()
                .padding(horizontal = 12.dp, vertical = 14.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss))
            AnimatedVisibility(
                visibleState = shown,
                enter = scaleIn(spring(dampingRatio = 0.78f, stiffness = 320f), 0.88f, TransformOrigin(0.5f, 1f)) +
                    slideInVertically(spring(dampingRatio = 0.8f, stiffness = 300f)) { it / 4 } + fadeIn(tween(200)),
            ) {
                val angle by auroraAngle(2)
                val shellShape = RoundedCornerShape(32.dp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(0.76f)
                        .clip(shellShape)
                        .background(glassBase)
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    Aurora[0].copy(alpha = if (isDark) 0.11f else 0.08f),
                                    Color.Transparent,
                                    Aurora[3].copy(alpha = if (isDark) 0.12f else 0.07f),
                                ),
                            ),
                        )
                        .drawWithContent {
                            drawContent()
                            // Lớp phản chiếu đỉnh kính Liquid Glass
                            drawRect(
                                Brush.verticalGradient(
                                    listOf(Color.White.copy(alpha = if (isDark) 0.14f else 0.35f), Color.Transparent),
                                    startY = 0f,
                                    endY = size.height * 0.16f,
                                ),
                            )
                            // Viền cực quang mảnh sang trọng
                            val shift = angle / 360f * size.width * 2f
                            drawRoundRect(
                                Brush.linearGradient(
                                    Aurora.map { it.copy(alpha = if (isDark) 0.75f else 0.65f) },
                                    Offset(shift, 0f),
                                    Offset(shift + size.width, size.height),
                                    TileMode.Mirror,
                                ),
                                cornerRadius = CornerRadius(32.dp.toPx()),
                                style = Stroke(1.35.dp.toPx()),
                            )
                        }
                        .border(0.75.dp, cardBorder, shellShape)
                        .clickable(remember { MutableInteractionSource() }, null) {},
                ) {
                    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp)) {
                        // Thanh tiêu đề Liquid Glass
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = if (isDark) 0.08f else 0.55f))
                                    .border(0.75.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                AuroraOrb(24.dp, fast = agentBusy)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "Trợ lý AI",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = cs.onSurface,
                                )
                                Text(
                                    when {
                                        agentBusy && agentStatus.isNotBlank() -> agentStatus
                                        urlInput.isNotBlank() -> "API tùy chỉnh • Đa năng"
                                        else -> "Gemini • Nhạc, Playlist & Tra cứu"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurface.copy(alpha = 0.62f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (lines.isNotEmpty() && !setup) {
                                GlassIconButton(onClick = { chat.clear() }) {
                                    Icon(SfIcons.DeleteSweep, contentDescription = "Xóa hội thoại", tint = cs.onSurface.copy(alpha = 0.85f), modifier = Modifier.size(17.dp))
                                }
                            }
                            GlassIconButton(onClick = { setup = !setup }) {
                                Icon(
                                    SfIcons.Settings,
                                    contentDescription = "Cài đặt API",
                                    tint = if (setup) cs.primary else cs.onSurface.copy(alpha = 0.85f),
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                            GlassIconButton(onClick = onDismiss) {
                                Icon(SfIcons.Close, contentDescription = "Đóng", tint = cs.onSurface.copy(alpha = 0.85f), modifier = Modifier.size(17.dp))
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        Box(Modifier.fillMaxWidth().height(0.75.dp).background(cs.onSurface.copy(alpha = 0.08f)))

                        if (setup) {
                            Column(
                                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    "Cấu hình API riêng cho trợ lý",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = cs.onSurface.copy(alpha = 0.85f),
                                )
                                OutlinedTextField(
                                    value = urlInput,
                                    onValueChange = { urlInput = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(18.dp),
                                    label = { Text("Địa chỉ API (để trống = Gemini)") },
                                    singleLine = true,
                                )
                                OutlinedTextField(
                                    value = keyInput,
                                    onValueChange = { keyInput = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(18.dp),
                                    label = { Text("API key của trợ lý") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    singleLine = true,
                                )
                                OutlinedTextField(
                                    value = modelInput,
                                    onValueChange = { modelInput = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(18.dp),
                                    label = { Text("Mã model (Gemini có thể để trống)") },
                                    singleLine = true,
                                )
                                Spacer(Modifier.height(4.dp))
                                Button(
                                    onClick = {
                                        prefs.edit()
                                            .putString("url", urlInput.trim())
                                            .putString("key", keyInput.trim())
                                            .putString("model", modelInput.trim())
                                            .apply()
                                        setup = false
                                    },
                                    enabled = keyInput.isNotBlank(),
                                    shape = RoundedCornerShape(20.dp),
                                    modifier = Modifier.fillMaxWidth().height(46.dp),
                                ) {
                                    Text("Lưu cấu hình", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        } else {
                            LazyColumn(
                                state = list,
                                modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (lines.isEmpty()) item {
                                    Column(
                                        Modifier.fillMaxWidth().padding(top = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text(
                                            "Bạn cần mình giúp gì hôm nay?",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = cs.onSurface.copy(alpha = 0.85f),
                                        )
                                        val suggestions = listOf(
                                            "Tạo playlist nhạc chill đêm 8 bài",
                                            "Gợi ý vài album buồn hay nhất",
                                            "Giải thích cực quang hình thành thế nào?",
                                            "Mở album 1989 của Taylor Swift",
                                            "Hẹn giờ tắt nhạc sau 30 phút",
                                        )
                                        suggestions.forEach { hint ->
                                            Row(
                                                Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(18.dp))
                                                    .background(cs.onSurface.copy(alpha = if (isDark) 0.08f else 0.05f))
                                                    .border(0.75.dp, Color.White.copy(alpha = if (isDark) 0.14f else 0.5f), RoundedCornerShape(18.dp))
                                                    .clickable { send(hint) }
                                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                Icon(
                                                    when {
                                                        hint.startsWith("Tạo playlist") -> SfIcons.AddToPlaylist
                                                        hint.startsWith("Giải thích") -> Icons.Rounded.Public
                                                        hint.startsWith("Hẹn giờ") -> SfIcons.History
                                                        else -> SfIcons.AutoAwesome
                                                    },
                                                    contentDescription = null,
                                                    tint = cs.primary,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                                Text(
                                                    hint,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = cs.onSurface.copy(alpha = 0.90f),
                                                )
                                            }
                                        }
                                    }
                                }

                                items(lines) { line ->
                                    Column(
                                        Modifier.fillMaxWidth().animateItem(),
                                        horizontalAlignment = if (line.mine) Alignment.End else Alignment.Start,
                                    ) {
                                        val bubbleShape = if (line.mine) {
                                            RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp)
                                        } else {
                                            RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp)
                                        }
                                        Box(
                                            Modifier
                                                .widthIn(max = 310.dp)
                                                .clip(bubbleShape)
                                                .background(
                                                    when {
                                                        line.error -> Brush.linearGradient(
                                                            listOf(cs.errorContainer.copy(alpha = 0.72f), cs.errorContainer.copy(alpha = 0.55f)),
                                                        )
                                                        line.mine -> Brush.linearGradient(
                                                            listOf(cs.primary.copy(alpha = 0.85f), Color(0xFF4C7CFF).copy(alpha = 0.82f)),
                                                        )
                                                        else -> Brush.linearGradient(
                                                            if (isDark) listOf(Color.White.copy(alpha = 0.11f), Color.White.copy(alpha = 0.06f))
                                                            else listOf(Color.White.copy(alpha = 0.78f), Color.White.copy(alpha = 0.56f)),
                                                        )
                                                    },
                                                )
                                                .border(
                                                    0.75.dp,
                                                    if (line.mine) Color.White.copy(alpha = 0.28f) else Color.White.copy(alpha = if (isDark) 0.15f else 0.7f),
                                                    bubbleShape,
                                                )
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                        ) {
                                            Text(
                                                line.text,
                                                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                                                color = when {
                                                    line.error -> cs.onErrorContainer
                                                    line.mine -> Color.White
                                                    else -> cs.onSurface
                                                },
                                            )
                                        }

                                        // Thẻ playlist vừa tạo tự động
                                        line.playlists.forEach { pl ->
                                            Spacer(Modifier.height(8.dp))
                                            Row(
                                                Modifier
                                                    .fillMaxWidth(0.92f)
                                                    .clip(RoundedCornerShape(20.dp))
                                                    .background(cs.onSurface.copy(alpha = if (isDark) 0.10f else 0.06f))
                                                    .border(0.75.dp, Color.White.copy(alpha = 0.20f), RoundedCornerShape(20.dp))
                                                    .clickable { openPlaylist(pl.playlistId); onDismiss() }
                                                    .padding(10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                if (!pl.thumbnailUrl.isNullOrBlank()) {
                                                    AsyncImage(
                                                        pl.thumbnailUrl,
                                                        pl.title,
                                                        Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)),
                                                        contentScale = ContentScale.Crop,
                                                    )
                                                } else {
                                                    Box(
                                                        Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(cs.primary.copy(alpha = 0.22f)),
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        Icon(SfIcons.PlaylistPlay, null, tint = cs.primary, modifier = Modifier.size(22.dp))
                                                    }
                                                }
                                                Column(Modifier.weight(1f)) {
                                                    Text(pl.title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis, color = cs.onSurface)
                                                    Text("${pl.trackCount} bài • ${pl.privacyLabel}", style = MaterialTheme.typography.labelSmall, color = cs.onSurface.copy(alpha = 0.65f))
                                                }
                                                Box(
                                                    Modifier
                                                        .clip(RoundedCornerShape(14.dp))
                                                        .background(cs.primary.copy(alpha = 0.22f))
                                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                                ) {
                                                    Text("Mở", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = cs.primary)
                                                }
                                            }
                                        }

                                        // Thẻ thông tin tra cứu ngoài nhạc
                                        line.infos.forEach { info ->
                                            Spacer(Modifier.height(6.dp))
                                            Column(
                                                Modifier
                                                    .fillMaxWidth(0.94f)
                                                    .clip(RoundedCornerShape(16.dp))
                                                    .background(cs.onSurface.copy(alpha = if (isDark) 0.08f else 0.05f))
                                                    .border(0.75.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(16.dp))
                                                    .clickable { openExternalUrl(context, info.url) }
                                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                                verticalArrangement = Arrangement.spacedBy(3.dp),
                                            ) {
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Icon(Icons.Rounded.Public, null, tint = cs.primary, modifier = Modifier.size(14.dp))
                                                    Text(info.title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, color = cs.onSurface)
                                                    Icon(Icons.Rounded.OpenInNew, null, tint = cs.onSurface.copy(alpha = 0.5f), modifier = Modifier.size(13.dp))
                                                }
                                                if (info.snippet.isNotBlank()) {
                                                    Text(info.snippet, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis, color = cs.onSurface.copy(alpha = 0.74f))
                                                }
                                                Text(info.source, style = MaterialTheme.typography.labelSmall, color = cs.primary.copy(alpha = 0.85f))
                                            }
                                        }

                                        // Thẻ album gợi ý
                                        if (line.albums.isNotEmpty()) LazyRow(
                                            Modifier.padding(top = 8.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            items(line.albums) { album ->
                                                Column(
                                                    Modifier
                                                        .width(114.dp)
                                                        .clip(RoundedCornerShape(16.dp))
                                                        .background(cs.onSurface.copy(alpha = if (isDark) 0.08f else 0.05f))
                                                        .border(0.75.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(16.dp))
                                                        .clickable { openAlbum(album); onDismiss() }
                                                        .padding(6.dp),
                                                ) {
                                                    AsyncImage(
                                                        album.thumbnailUrl,
                                                        album.title,
                                                        Modifier.size(102.dp).clip(RoundedCornerShape(12.dp)),
                                                        contentScale = ContentScale.Crop,
                                                    )
                                                    Spacer(Modifier.height(5.dp))
                                                    Text(
                                                        album.title,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = cs.onSurface,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                if (agentBusy) item { TypingDots(agentStatus) }
                            }

                            // Thanh chip gợi ý nhanh khi đã có hội thoại
                            if (lines.isNotEmpty()) {
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    listOf("Tạo playlist từ bài đang phát", "Phát tiếp nhạc tương tự", "Tra cứu bài đang nghe").forEach { chip ->
                                        Box(
                                            Modifier
                                                .clip(RoundedCornerShape(50))
                                                .background(cs.onSurface.copy(alpha = if (isDark) 0.09f else 0.06f))
                                                .border(0.75.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(50))
                                                .clickable(enabled = !agentBusy) { send(chip) }
                                                .padding(horizontal = 12.dp, vertical = 6.dp),
                                        ) {
                                            Text(chip, style = MaterialTheme.typography.labelSmall, color = cs.onSurface.copy(alpha = 0.85f))
                                        }
                                    }
                                }
                            }

                            // Thanh nhập Liquid Glass nổi
                            val inputShape = RoundedCornerShape(28.dp)
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(inputShape)
                                    .background(cs.onSurface.copy(alpha = if (isDark) 0.10f else 0.06f))
                                    .border(0.85.dp, Color.White.copy(alpha = if (isDark) 0.22f else 0.72f), inputShape)
                                    .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                    if (input.isEmpty()) {
                                        Text(
                                            "Nhắn, tạo playlist hoặc tra cứu…",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = cs.onSurface.copy(alpha = 0.45f),
                                        )
                                    }
                                    BasicTextField(
                                        value = input,
                                        onValueChange = { input = it },
                                        modifier = Modifier.fillMaxWidth(),
                                        textStyle = TextStyle(color = cs.onSurface, fontSize = 15.sp, lineHeight = 20.sp),
                                        cursorBrush = SolidColor(cs.primary),
                                        maxLines = 3,
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                        keyboardActions = KeyboardActions(onSend = { send() }),
                                    )
                                }
                                val canSend = !agentBusy && input.isNotBlank()
                                Box(
                                    Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (canSend) Brush.linearGradient(listOf(Aurora[0], Aurora[2], Aurora[3]))
                                            else Brush.linearGradient(listOf(cs.onSurface.copy(alpha = 0.14f), cs.onSurface.copy(alpha = 0.14f))),
                                        )
                                        .clickable(enabled = canSend) { send() },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.Rounded.ArrowUpward,
                                        contentDescription = "Gửi",
                                        tint = if (canSend) Color.White else cs.onSurface.copy(alpha = 0.42f),
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun hasAction(actions: JSONArray?, type: String): Boolean =
    actions != null && (0 until actions.length()).any { actions.optJSONObject(it)?.optString("type") == type }

private fun extractWebQueries(actions: JSONArray?): List<String> {
    if (actions == null) return emptyList()
    return (0 until minOf(actions.length(), 4))
        .mapNotNull { actions.optJSONObject(it) }
        .filter { it.optString("type") == "web_search" }
        .map { it.optString("query").trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(2)
}

private fun shouldSynthesize(reply: String): Boolean {
    val clean = reply.trim().lowercase()
    return clean.isEmpty() || clean.length < 40 || clean.contains("đang tra") || clean.contains("chờ chút") || clean.contains("để mình tìm")
}

private fun lookupInfo(query: String): List<InfoCard> {
    val results = mutableListOf<InfoCard>()
    // 1) Tìm trên Wikipedia tiếng Việt, nếu ít thì bổ sung tiếng Anh
    for (lang in listOf("vi", "en")) {
        if (results.size >= 3) break
        runCatching {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val api = "https://$lang.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&srlimit=2&utf8=1&format=json"
            val raw = httpGet(api)
            val arr = JSONObject(raw).getJSONObject("query").getJSONArray("search")
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val title = obj.optString("title").trim()
                val snippet = obj.optString("snippet")
                    .replace(Regex("<[^>]+>"), "")
                    .replace("&quot;", "\"")
                    .replace("&amp;", "&")
                    .replace("&#039;", "'")
                    .trim()
                if (title.isNotEmpty()) {
                    val pageUrl = "https://$lang.wikipedia.org/wiki/${URLEncoder.encode(title.replace(' ', '_'), "UTF-8")}"
                    results += InfoCard(title, snippet, pageUrl, "Wikipedia (${lang.uppercase()})")
                }
            }
        }
    }
    // 2) Bổ sung DuckDuckGo Instant Answer nếu vẫn chưa có kết quả
    if (results.isEmpty()) {
        runCatching {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val raw = httpGet("https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1")
            val obj = JSONObject(raw)
            val abs = obj.optString("AbstractText").trim()
            val heading = obj.optString("Heading").ifBlank { query }
            val absUrl = obj.optString("AbstractURL").trim()
            if (abs.isNotEmpty() && absUrl.isNotEmpty()) {
                results += InfoCard(heading, abs, absUrl, obj.optString("AbstractSource").ifBlank { "Web" })
            }
        }
    }
    return results.distinctBy { it.url }.take(3)
}

private suspend fun createPlaylistsFromActions(actions: JSONArray?): Pair<List<PlaylistCard>, String> {
    if (actions == null) return emptyList<PlaylistCard>() to ""
    val cards = mutableListOf<PlaylistCard>()
    val notes = mutableListOf<String>()
    for (i in 0 until minOf(actions.length(), 3)) {
        val action = actions.optJSONObject(i) ?: continue
        if (action.optString("type") != "create_playlist") continue
        val title = action.optString("title").trim().ifEmpty { "Playlist AI" }
        val privacy = when (action.optString("privacy").uppercase()) {
            "PUBLIC" -> PlaylistPrivacy.PUBLIC
            "UNLISTED" -> PlaylistPrivacy.UNLISTED
            else -> PlaylistPrivacy.PRIVATE
        }
        val queryArr = action.optJSONArray("queries") ?: JSONArray()
        val queries = (0 until minOf(queryArr.length(), 15))
            .map { queryArr.optString(it).trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        val foundSongs = mutableListOf<Pair<String, String?>>()
        val seenIds = mutableSetOf<String>()
        for (q in queries) {
            val hit = YtMusicRepository.search(q, SearchFilter.SONGS).getOrNull()
                ?.filterIsInstance<SearchResult.Track>()
                ?.firstOrNull()?.song ?: continue
            if (seenIds.add(hit.videoId)) {
                foundSongs += hit.videoId to hit.thumbnailUrl
            }
        }
        val videoIds = foundSongs.map { it.first }
        val res = YtMusicRepository.createPlaylist(title, privacy, videoIds)
        res.onSuccess { pid ->
            val privacyVi = when (privacy) {
                PlaylistPrivacy.PUBLIC -> "Công khai"
                PlaylistPrivacy.UNLISTED -> "Không công khai"
                PlaylistPrivacy.PRIVATE -> "Riêng tư"
            }
            cards += PlaylistCard(pid, title, videoIds.size, privacyVi, foundSongs.firstOrNull()?.second)
            notes += "✓ Đã tạo playlist “$title” (${videoIds.size} bài)"
        }.onFailure { err ->
            notes += "✕ Không tạo được playlist “$title”: ${err.message ?: "chưa đăng nhập YouTube Music"}"
        }
    }
    return cards to notes.joinToString("\n")
}

private suspend fun findAlbums(actions: JSONArray?): List<BrowseItem> {
    if (actions == null) return emptyList()
    val found = mutableListOf<BrowseItem>()
    for (i in 0 until minOf(actions.length(), 8)) {
        val action = actions.optJSONObject(i) ?: continue
        val type = action.optString("type")
        val query = action.optString("query").trim()
        if ((type != "albums" && type != "open_album") || query.isEmpty()) continue
        val hits = YtMusicRepository.search(query, SearchFilter.ALBUMS).getOrNull()
            ?.filterIsInstance<SearchResult.Browse>()?.map { it.item }.orEmpty()
        found += hits.take(if (type == "albums") 4 else 1)
    }
    return found.distinctBy { it.browseId }.take(12)
}

private const val RULES = """Bạn là trợ lý AI đa năng thông minh được tích hợp trong app nghe nhạc BitChord.
Bạn có thể trả lời MỌI chủ đề theo yêu cầu người dùng (kiến thức, khoa học, công nghệ, học tập, đời sống, tin tức, dịch thuật, viết lách, v.v.), không chỉ giới hạn về âm nhạc.
Trả lời tự nhiên, ngắn gọn, rõ ràng bằng ngôn ngữ của người dùng.
Chỉ trả về JSON: {"reply": "...", "actions": [...]}. Các action hợp lệ:
- {"type":"play","query":"tên bài ca sĩ"} phát ngay một bài.
- {"type":"queue","query":"tên bài ca sĩ"} thêm vào hàng chờ (tối đa 20).
- {"type":"create_playlist","title":"Tên playlist","privacy":"PRIVATE|UNLISTED|PUBLIC","open":false,"queries":["bài 1 ca sĩ","bài 2 ca sĩ",...]} tạo playlist YouTube Music thật và tự động thêm danh sách bài phù hợp (tối đa 15 bài). Dùng action này khi người dùng nhờ tạo/lập playlist tự động.
- {"type":"web_search","query":"từ khóa tra cứu"} tra thông tin nhanh trên Wikipedia/Web (nhạc, nghệ sĩ, lịch sử, khoa học, bất kỳ chủ đề nào cần xác minh).
- {"type":"pause"} {"type":"resume"} {"type":"next"} {"type":"previous"} điều khiển phát nhạc.
- {"type":"sleep","minutes":30} (0 là hủy hẹn giờ).
- {"type":"set","name":"automix|pc_automix|motion|aurora","on":true} bật/tắt tính năng app.
- {"type":"albums","query":"tên album hoặc chủ đề"} hiện danh sách album gợi ý.
- {"type":"open_album","query":"tên album ca sĩ"} mở luôn một album.
Không tự bịa action khác; nếu việc nào không làm được thì nói thẳng."""

private fun ask(url: String, key: String, savedModel: String, history: List<Line>, playing: String): JSONObject {
    val system = "$RULES\nĐang phát: ${playing.ifBlank { "không có" }}"
    val text = if (url.isBlank()) askGemini(key, savedModel, system, history) else askOpenAi(url, key, savedModel, system, history)
    val clean = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    return runCatching { JSONObject(clean) }.getOrElse { JSONObject().put("reply", clean) }
}

private const val FALLBACK = "gemini-flash-lite-latest"

private fun askGemini(key: String, savedModel: String, system: String, history: List<Line>): String {
    val model = savedModel.removePrefix("models/").lowercase().replace(' ', '-').ifEmpty { "gemini-flash-latest" }
    val contents = JSONArray()
    history.forEach {
        contents.put(
            JSONObject().put("role", if (it.mine) "user" else "model")
                .put("parts", JSONArray().put(JSONObject().put("text", it.text))),
        )
    }
    val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
    val body = JSONObject()
        .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
        .put("contents", contents)
        .put("generationConfig", JSONObject().put("responseMimeType", "application/json"))
    val raw = try {
        send(endpoint, "x-goog-api-key", key, key, model, body)
    } catch (e: Exception) {
        val busyModel = e is SocketTimeoutException || e.message?.contains("quá tải") == true
        if (!busyModel || model == FALLBACK) throw e
        send(endpoint.replace("/$model:", "/$FALLBACK:"), "x-goog-api-key", key, key, FALLBACK, body)
    }
    val parts = JSONObject(raw).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
    return (0 until parts.length()).map { parts.getJSONObject(it) }
        .filterNot { it.optBoolean("thought") }.joinToString("") { it.optString("text") }
}

private fun askOpenAi(url: String, key: String, model: String, system: String, history: List<Line>): String {
    require(url.startsWith("https://")) { "địa chỉ API phải bắt đầu bằng https://" }
    require(model.isNotEmpty()) { "cần nhập mã model" }
    val base = url.trimEnd('/')
    val endpoint = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
    val messages = JSONArray().put(JSONObject().put("role", "system").put("content", system))
    history.forEach {
        messages.put(JSONObject().put("role", if (it.mine) "user" else "assistant").put("content", it.text))
    }
    val raw = send(endpoint, "Authorization", "Bearer $key", key, model, JSONObject().put("model", model).put("messages", messages))
    return JSONObject(raw).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
}

private fun send(endpoint: String, header: String, value: String, key: String, model: String, body: JSONObject): String {
    var result = post(endpoint, header, value, body)
    for (wait in longArrayOf(2_000, 5_000)) {
        if (result.first != 503) break
        Thread.sleep(wait)
        result = post(endpoint, header, value, body)
    }
    val (code, raw) = result
    if (code in 200..299) return raw
    val detail = runCatching { JSONObject(raw).getJSONObject("error").getString("message") }.getOrDefault("")
    error(
        when (code) {
            429 -> "hết lượt, thử lại sau"
            503 -> "model $model đang quá tải, thử lại sau hoặc đổi model"
            else -> "lỗi HTTP $code (model $model) ${detail.replace(key, "***").take(200)}"
        },
    )
}

private fun post(endpoint: String, header: String, value: String, body: JSONObject): Pair<Int, String> {
    val connection = URL(endpoint).openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "POST"
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty(header, value)
        connection.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        return code to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
    } finally {
        connection.disconnect()
    }
}

private fun httpGet(endpoint: String): String {
    val connection = URL(endpoint).openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "GET"
        connection.connectTimeout = 8_000
        connection.readTimeout = 10_000
        connection.setRequestProperty("User-Agent", "BitChord/1.0 (Android)")
        val code = connection.responseCode
        if (code !in 200..299) return ""
        return connection.inputStream.bufferedReader().use { it.readText() }
    } finally {
        connection.disconnect()
    }
}

private data class PerformResult(val text: String)

private fun perform(actions: JSONArray?, controller: MediaController?): PerformResult {
    if (actions == null) return PerformResult("")
    val done = mutableListOf<String>()
    var queued = 0
    for (i in 0 until minOf(actions.length(), 21)) {
        val action = actions.optJSONObject(i) ?: continue
        val type = action.optString("type")
        val query = action.optString("query").trim()
        if (type == "set") {
            val on = action.optBoolean("on")
            when (action.optString("name")) {
                "automix" -> { AppSettings.setPcAutomix(false); AppSettings.setSmartFadeEnabled(on) }
                "pc_automix" -> { AppSettings.setPcAutomix(on); AppSettings.setSmartFadeEnabled(on) }
                "motion" -> AppSettings.setMotionEnabled(on)
                "aurora" -> AppSettings.setMotionAurora(on)
                else -> continue
            }
            done += "✓ ${action.optString("name")}: ${if (on) "bật" else "tắt"}"
            continue
        }
        if (type == "sleep") {
            val minutes = action.optInt("minutes")
            if (minutes > 0) SleepTimer.start(minutes) else SleepTimer.cancel()
            done += if (minutes > 0) "✓ Hẹn giờ tắt $minutes phút" else "✓ Hủy hẹn giờ"
            continue
        }
        if (type == "albums" || type == "open_album" || type == "create_playlist" || type == "web_search") continue
        val player = controller ?: return PerformResult((done + "Chưa nối được trình phát, thử lại.").joinToString("\n"))
        val item = MediaItem.Builder()
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery(query).build())
            .build()
        when (type) {
            "play" -> if (query.isNotEmpty()) { player.setMediaItem(item); player.prepare(); player.play(); done += "▶ $query" }
            "queue" -> if (query.isNotEmpty()) { player.addMediaItem(item); queued++ }
            "pause" -> player.pause()
            "resume" -> player.play()
            "next" -> player.seekToNext()
            "previous" -> player.seekToPrevious()
        }
    }
    if (queued > 0) done += "＋ $queued bài vào hàng chờ"
    return PerformResult(done.joinToString("\n"))
}
