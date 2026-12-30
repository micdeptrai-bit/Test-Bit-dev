package com.music.bitchord.agent

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.Dp
import com.music.bitchord.ui.icons.SfIcons
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.SleepTimer
import com.music.bitchord.playback.rememberMediaController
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

private data class Line(val mine: Boolean, val text: String, val error: Boolean = false)

/** Giữ hội thoại khi đóng màn hình, mất khi tắt app. */
private val chat = mutableStateListOf<Line>()

/** Sống cùng app: đóng màn trợ lý giữa chừng thì yêu cầu vẫn chạy tiếp. */
private val agentScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
private var agentBusy by mutableStateOf(false)
private var latestController: MediaController? = null

/** Nút AI cạnh logo ở trang chủ, bấm vào mở màn hội thoại riêng. */
@Composable
fun AgentButton(height: Dp) {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = Modifier.size(height.coerceAtLeast(40.dp))) {
        Icon(SfIcons.AutoAwesome, contentDescription = "Trợ lý AI", tint = MaterialTheme.colorScheme.onBackground)
    }
    if (open) AgentDialog(onDismiss = { open = false })
}

/** Trợ lý AI: trò chuyện và điều khiển nhạc, có API key riêng. */
@Composable
fun AgentDialog(onDismiss: () -> Unit) {
    val controller = rememberMediaController()
    val lines = chat
    SideEffect { latestController = controller }
    DisposableEffect(Unit) { onDispose { latestController = null } }
    // Cấu hình riêng của trợ lý, không dùng chung với dịch lời.
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("agent_ai", Context.MODE_PRIVATE) }
    var urlInput by remember { mutableStateOf(prefs.getString("url", "").orEmpty()) }
    var keyInput by remember { mutableStateOf(prefs.getString("key", "").orEmpty()) }
    var modelInput by remember { mutableStateOf(prefs.getString("model", "").orEmpty()) }
    var setup by remember { mutableStateOf(keyInput.isBlank()) }
    var input by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) list.animateScrollToItem(lines.lastIndex) }

    fun send() {
        val text = input.trim()
        if (text.isEmpty() || agentBusy) return
        val url = prefs.getString("url", "").orEmpty()
        val key = prefs.getString("key", "").orEmpty()
        val model = prefs.getString("model", "").orEmpty()
        lines += Line(true, text)
        input = ""
        if (key.isEmpty()) {
            lines += Line(false, "Chưa có API key cho trợ lý. Bấm “API key” ở trên để nhập.", error = true)
            return
        }
        agentBusy = true
        val playing = controller?.currentMediaItem?.mediaMetadata?.let { "${it.title ?: ""} - ${it.artist ?: ""}" }.orEmpty()
        // Bỏ dòng báo lỗi, và hội thoại gửi đi phải mở đầu bằng người dùng.
        val history = lines.filterNot { it.error }.takeLast(10).dropWhile { !it.mine }
        agentScope.launch {
            val answer = runCatching { withContext(Dispatchers.IO) { ask(url, key, model, history, playing) } }
            agentBusy = false
            answer.onSuccess { json ->
                val done = perform(json.optJSONArray("actions"), latestController)
                lines += Line(false, listOf(json.optString("reply"), done).filter { it.isNotBlank() }.joinToString("\n"))
            }.onFailure {
                lines += Line(false, "Không gọi được AI: ${it.message}", error = true)
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Trợ lý AI", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                    TextButton(onClick = { setup = !setup }) { Text("API key") }
                    TextButton(onClick = onDismiss) { Text("Đóng") }
                }
                if (setup) {
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Địa chỉ API (để trống = Gemini)") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = { keyInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("API key của trợ lý") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = modelInput,
                        onValueChange = { modelInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Mã model (Gemini có thể để trống)") },
                        singleLine = true,
                    )
                    TextButton(
                        onClick = {
                            prefs.edit().putString("url", urlInput.trim()).putString("key", keyInput.trim())
                                .putString("model", modelInput.trim()).apply()
                            setup = false
                        },
                        enabled = keyInput.isNotBlank(),
                    ) { Text("Lưu") }
                }
                LazyColumn(
                    state = list,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (lines.isEmpty()) item {
                        Text("Thử: “phát nhạc chill”, “bật Automix kiểu PC”, “hẹn giờ tắt 30 phút”.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(lines) { line ->
                        Box(Modifier.fillMaxWidth(), contentAlignment = if (line.mine) Alignment.CenterEnd else Alignment.CenterStart) {
                            Text(
                                line.text,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.clip(RoundedCornerShape(18.dp))
                                    .background(if (line.mine) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                                    .padding(horizontal = 14.dp, vertical = 9.dp),
                            )
                        }
                    }
                    if (agentBusy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Nhắn trợ lý…") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send() }),
                        maxLines = 3,
                    )
                    TextButton(onClick = { send() }, enabled = !agentBusy) { Text("Gửi") }
                }
            }
        }
    }
}

private const val RULES = """Bạn là trợ lý trong app nghe nhạc BitChord. Trả lời ngắn gọn bằng ngôn ngữ của người dùng.
Chỉ trả về JSON: {"reply": "...", "actions": [...]}. Các action hợp lệ:
{"type":"play","query":"tên bài ca sĩ"} phát ngay; {"type":"queue","query":"..."} thêm vào hàng chờ (tối đa 20);
{"type":"pause"} {"type":"resume"} {"type":"next"} {"type":"previous"};
{"type":"sleep","minutes":30} (0 là hủy);
{"type":"set","name":"automix|pc_automix|motion|aurora","on":true}.
Muốn làm playlist thì dùng một play rồi nhiều queue. Không tự bịa action khác; việc không làm được thì nói thẳng."""

private fun ask(url: String, key: String, savedModel: String, history: List<Line>, playing: String): JSONObject {
    val system = "$RULES\nĐang phát: $playing"
    val text = if (url.isBlank()) askGemini(key, savedModel, system, history) else askOpenAi(url, key, savedModel, system, history)
    val clean = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    return runCatching { JSONObject(clean) }.getOrElse { JSONObject().put("reply", clean) }
}

private const val FALLBACK = "gemini-flash-lite-latest"

private fun askGemini(key: String, savedModel: String, system: String, history: List<Line>): String {
    // Người dùng hay gõ tên hiển thị ("Gemini 3.5 Flash"): đổi sang dạng mã model.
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
    // Model chính chậm hoặc quá tải thì chuyển sang bản nhẹ.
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

/** API kiểu OpenAI (/chat/completions): OpenAI, OpenRouter, Groq, ... */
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

/** Gửi yêu cầu; máy chủ quá tải (503) thì tự thử lại hai lần. */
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

/** Chạy các việc Gemini yêu cầu; trả về dòng ghi lại việc đã làm. */
private fun perform(actions: JSONArray?, controller: MediaController?): String {
    if (actions == null) return ""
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
        val player = controller ?: return "Chưa nối được trình phát, thử lại."
        // Service tự tìm bài theo searchQuery, giống lệnh giọng nói trên Android Auto.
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
    return done.joinToString("\n")
}
