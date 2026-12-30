package com.music.bitchord.agent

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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.SleepTimer
import com.music.bitchord.playback.rememberMediaController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private data class Line(val mine: Boolean, val text: String)

/** Trợ lý Gemini: trò chuyện và điều khiển nhạc, dùng khóa Gemini đã nhập trong Cài đặt. */
@Composable
fun AgentDialog(onDismiss: () -> Unit) {
    val controller = rememberMediaController()
    val scope = rememberCoroutineScope()
    val lines = remember { mutableStateListOf<Line>() }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) list.animateScrollToItem(lines.lastIndex) }

    fun send() {
        val text = input.trim()
        if (text.isEmpty() || busy) return
        val key = AppSettings.geminiApiKey.value.trim()
        lines += Line(true, text)
        input = ""
        if (key.isEmpty()) {
            lines += Line(false, "Chưa có khóa Gemini. Nhập ở Cài đặt, mục dịch lời bằng Gemini.")
            return
        }
        busy = true
        val playing = controller?.currentMediaItem?.mediaMetadata?.let { "${it.title ?: ""} - ${it.artist ?: ""}" }.orEmpty()
        val history = lines.takeLast(10).toList()
        scope.launch {
            val answer = runCatching { withContext(Dispatchers.IO) { ask(key, history, playing) } }
            busy = false
            answer.onSuccess { json ->
                val done = perform(json.optJSONArray("actions"), controller)
                lines += Line(false, listOf(json.optString("reply"), done).filter { it.isNotBlank() }.joinToString("\n"))
            }.onFailure {
                lines += Line(false, "Không gọi được Gemini: ${it.message}")
            }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).padding(16.dp).imePadding()) {
                Text("Trợ lý AI", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                LazyColumn(
                    state = list,
                    modifier = Modifier.weight(1f, fill = false).fillMaxWidth().padding(vertical = 12.dp),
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
                    if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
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
                    TextButton(onClick = { send() }, enabled = !busy) { Text("Gửi") }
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

private fun ask(key: String, history: List<Line>, playing: String): JSONObject {
    val model = AppSettings.geminiModel.value.trim().ifEmpty { "gemini-flash-latest" }.removePrefix("models/")
    val contents = JSONArray()
    history.forEach {
        contents.put(
            JSONObject().put("role", if (it.mine) "user" else "model")
                .put("parts", JSONArray().put(JSONObject().put("text", it.text))),
        )
    }
    val body = JSONObject()
        .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "$RULES\nĐang phát: $playing"))))
        .put("contents", contents)
        .put("generationConfig", JSONObject().put("responseMimeType", "application/json"))
    val connection = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent").openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "POST"
        connection.connectTimeout = 15_000
        connection.readTimeout = 60_000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("x-goog-api-key", key)
        connection.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = connection.responseCode
        if (code !in 200..299) error(if (code == 429) "hết lượt, thử lại sau" else "lỗi HTTP $code")
        val text = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            .getJSONArray("candidates").getJSONObject(0).getJSONObject("content")
            .getJSONArray("parts").getJSONObject(0).getString("text")
        return runCatching { JSONObject(text) }.getOrElse { JSONObject().put("reply", text) }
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
