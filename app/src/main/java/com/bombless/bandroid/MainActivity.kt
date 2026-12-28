package com.bombless.bandroid

import android.app.Application
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import kotlin.math.min
import androidx.lifecycle.ViewModel
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { BBrowserTheme { BrowserScreen() } }
    }
}

class BrowserViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = application.getSharedPreferences("b-browser", Context.MODE_PRIVATE)
    var server by mutableStateOf(preferences.getString("server", "http://127.0.0.1:8787") ?: "http://127.0.0.1:8787")
    var token by mutableStateOf(preferences.getString("token", "") ?: "")
    var profile by mutableStateOf(preferences.getString("profile", "default") ?: "default")
    var status by mutableStateOf("未连接")
    var address by mutableStateOf("")
    var title by mutableStateOf("")
    var frame by mutableStateOf<RemoteFrame?>(null)
    var useHtml by mutableStateOf(preferences.getBoolean("html", false))
    var connected by mutableStateOf(false)
    private val client = OkHttpClient()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var socket: WebSocket? = null

    fun connect(scope: kotlinx.coroutines.CoroutineScope) {
        val htmlRequested = useHtml
        scope.launch(Dispatchers.IO) {
            try {
                val endpoint = server.trim().trimEnd('/')
                val selectedProfile = profile.trim()
                if (endpoint.isEmpty()) error("服务端地址不能为空")
                if (selectedProfile.isEmpty()) error("Profile 不能为空")
                preferences.edit().putString("server", endpoint).putString("token", token).putString("profile", selectedProfile).putBoolean("html", htmlRequested).apply()
                withContext(Dispatchers.Main) { status = "正在连接…" }
                val body = JSONObject().put("userId", selectedProfile).put("sessionId", "${selectedProfile}-main".replace(Regex("[^a-zA-Z0-9_-]"), "-")).toString()
                val response = URL("$endpoint/v1/sessions").openConnection() as HttpURLConnection
                response.requestMethod = "POST"; response.doOutput = true; response.setRequestProperty("Authorization", "Bearer $token"); response.setRequestProperty("Content-Type", "application/json")
                response.outputStream.use { it.write(body.toByteArray()) }
                if (response.responseCode !in 200..299) error("连接失败（${response.responseCode}）")
                val session = response.inputStream.use { JSONObject(it.bufferedReader().readText()) }
                response.disconnect()
                val id = session.getString("id")
                withContext(Dispatchers.Main) { address = session.optString("url"); status = "正在打开 WebSocket…" }
                socket?.close(1000, "reconnect")
                val wsUrl = "${endpoint.replaceFirst(Regex("^http"), "ws")}/ws?sessionId=${java.net.URLEncoder.encode(id, "UTF-8")}&token=${java.net.URLEncoder.encode(token, "UTF-8")}"
                val request = Request.Builder().url(wsUrl + if (htmlRequested) "&render=html" else "&render=jpeg").build()
                socket = client.newWebSocket(request, object : WebSocketListener() {
                    private fun post(webSocket: WebSocket, action: () -> Unit) {
                        mainHandler.post { if (socket === webSocket) action() }
                    }
                    override fun onOpen(webSocket: WebSocket, response: Response) = post(webSocket) {
                        frame = null
                        connected = true
                        status = "已连接"
                    }
                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = post(webSocket) { connected = false; status = "连接已断开" }
                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = post(webSocket) { connected = false; status = t.message ?: "连接失败" }
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val event = JSONObject(text)
                        val next = when (event.optString("type")) {
                            "html" -> if (htmlRequested) RemoteFrame.Html(event.getInt("width"), event.getInt("height"), event.getString("css"), event.getString("html")) else null
                            "frame" -> {
                                val bytes = Base64.decode(event.getString("data"), Base64.DEFAULT)
                                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { RemoteFrame.Jpeg(it) }
                            }
                            else -> null
                        }
                        post(webSocket) {
                            if (next != null) {
                                frame = next
                                status = when {
                                    next is RemoteFrame.Html -> "已连接 · HTML + CSS"
                                    htmlRequested -> "已连接 · JPEG（回退）"
                                    else -> "已连接 · JPEG"
                                }
                            } else handleMessage(event)
                        }
                    }
                })
            } catch (error: Throwable) { withContext(Dispatchers.Main) { connected = false; status = error.message ?: "连接失败" } }
        }
    }

    private fun handleMessage(event: JSONObject) {
        when (event.optString("type")) {
            "page" -> { address = event.optString("url", address); title = event.optString("title", "") }
            "error" -> status = event.optString("message", "远程浏览器错误")
        }
    }

    fun navigate(url: String) { send(JSONObject().put("type", "navigate").put("url", url)) }
    fun control(type: String) { send(JSONObject().put("type", type)) }
    fun sendInput(input: JSONObject) { send(JSONObject().put("type", "input").put("input", input)) }
    private fun send(message: JSONObject) { socket?.send(message.toString()) }
    override fun onCleared() { socket?.close(1000, "closed"); client.dispatcher.executorService.shutdown() }
}

@Composable
private fun BrowserScreen(vm: BrowserViewModel = viewModel()) {
    val scope = rememberCoroutineScope()
    var showSettings by remember { mutableStateOf(true) }
    val focusRequester = remember { FocusRequester() }
    var keyboardText by remember { mutableStateOf("") }
    var imageSize by remember { mutableStateOf(IntSize.Zero) }
    DisposableEffect(Unit) { onDispose { } }
    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF10141C), contentColor = Color.White) {
        Column {
            Row(modifier = Modifier.fillMaxWidth().background(Color(0xFF1A2230)).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.control("back") }) { Icon(Icons.Default.ArrowBack, "后退") }
                IconButton(onClick = { vm.control("forward") }) { Icon(Icons.Default.ArrowForward, "前进") }
                IconButton(onClick = { vm.control("reload") }) { Icon(Icons.Default.Refresh, "刷新") }
                var addressDraft by remember(vm.address) { mutableStateOf(vm.address) }
                OutlinedTextField(value = addressDraft, onValueChange = { addressDraft = it }, modifier = Modifier.weight(1f).height(54.dp), singleLine = true, placeholder = { Text("输入网址") }, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = ImeAction.Go), keyboardActions = androidx.compose.foundation.text.KeyboardActions(onGo = { vm.navigate(if (addressDraft.startsWith("http")) addressDraft else "https://$addressDraft") }))
                Spacer(Modifier.width(4.dp)); IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.Settings, "连接设置") }
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth().background(Color(0xFF090C11)), contentAlignment = Alignment.Center) {
                vm.frame?.let { frame ->
                    RemotePage(frame)
                    Box(modifier = Modifier.fillMaxSize().onSizeChanged { imageSize = it }.pointerInput(imageSize, frame.width, frame.height) {
                        detectTapGestures(onTap = { offset -> val point = remotePoint(offset, imageSize, frame); focusRequester.requestFocus(); vm.sendInput(JSONObject().put("type", "click").put("x", point.first).put("y", point.second).put("button", "left").put("clickCount", 1)) })
                    }.pointerInput(imageSize, frame.width, frame.height) {
                        var startPoint = Offset.Zero
                        var lastPoint = Offset.Zero
                        var dragMode = 0 // 1 is mouse drag, 2 is vertical scroll
                        detectDragGestures(
                            onDragStart = { offset ->
                                startPoint = offset
                                lastPoint = offset
                                dragMode = 0
                            },
                            onDrag = { change, dragAmount ->
                                lastPoint = change.position
                                val delta = change.position - startPoint
                                if (dragMode == 0 && delta.getDistance() > 8f) {
                                    dragMode = if (kotlin.math.abs(delta.y) > kotlin.math.abs(delta.x)) 2 else 1
                                    if (dragMode == 1) {
                                        val point = remotePoint(startPoint, imageSize, frame)
                                        vm.sendInput(JSONObject().put("type", "mouseDown").put("x", point.first).put("y", point.second).put("button", "left"))
                                    }
                                }
                                if (dragMode == 2) {
                                    vm.sendInput(JSONObject().put("type", "wheel").put("deltaX", 0).put("deltaY", -dragAmount.y * 2f))
                                } else if (dragMode == 1) {
                                    val point = remotePoint(change.position, imageSize, frame)
                                    vm.sendInput(JSONObject().put("type", "mouseMove").put("x", point.first).put("y", point.second))
                                }
                                change.consume()
                            },
                            onDragEnd = {
                                if (dragMode == 1) {
                                    val point = remotePoint(lastPoint, imageSize, frame)
                                    vm.sendInput(JSONObject().put("type", "mouseUp").put("x", point.first).put("y", point.second).put("button", "left"))
                                }
                            },
                            onDragCancel = {
                                if (dragMode == 1) {
                                    val point = remotePoint(lastPoint, imageSize, frame)
                                    vm.sendInput(JSONObject().put("type", "mouseUp").put("x", point.first).put("y", point.second).put("button", "left"))
                                }
                            }
                        )
                    })
                } ?: Text("连接后会显示远程浏览器页面", color = Color(0xFF8292A8))
                BasicTextField(value = keyboardText, onValueChange = { new -> if (new.length > keyboardText.length) vm.sendInput(JSONObject().put("type", "type").put("text", new.removePrefix(keyboardText))); keyboardText = "" }, modifier = Modifier.size(1.dp).focusRequester(focusRequester).onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val native = event.nativeKeyEvent
                    // Printable characters arrive through the text input
                    // callback. Control keys need an explicit Playwright key
                    // name and must not be sent as Android integer key codes.
                    if (native.unicodeChar != 0 && native.keyCode != AndroidKeyEvent.KEYCODE_ENTER) return@onPreviewKeyEvent false
                    vm.sendInput(JSONObject().put("type", "press").put("key", playwrightKeyName(native)))
                    true
                })
            }
            Row(modifier = Modifier.fillMaxWidth().background(Color(0xFF161D28)).padding(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text(vm.status, style = MaterialTheme.typography.labelSmall, color = Color(0xFF9AA9BD)); Text(vm.title, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
        }
    }
    if (showSettings) {
        AlertDialog(onDismissRequest = { if (vm.connected) showSettings = false }, title = { Text("连接设置") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("同一个 Profile 名称会映射到服务端同一个持久化浏览器状态。")
            Spacer(Modifier.height(8.dp)); OutlinedTextField(vm.server, { vm.server = it }, label = { Text("服务端地址") }, singleLine = true)
            OutlinedTextField(vm.token, { vm.token = it }, label = { Text("访问令牌") }, singleLine = true)
            OutlinedTextField(vm.profile, { vm.profile = it }, label = { Text("Profile") }, singleLine = true)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("HTML + CSS（实验）")
                Switch(checked = vm.useHtml, onCheckedChange = { vm.useHtml = it })
            }
        } }, confirmButton = { Button(onClick = { vm.connect(scope); showSettings = false }) { Text("连接") } }, dismissButton = { TextButton(onClick = { showSettings = false }) { Text("取消") } })
    }
}

private fun remotePoint(offset: Offset, size: IntSize, frame: RemoteFrame): Pair<Float, Float> {
    if (size.width <= 0 || size.height <= 0) return offset.x to offset.y
    val scale = min(size.width.toFloat() / frame.width, size.height.toFloat() / frame.height)
    val left = (size.width - frame.width * scale) / 2f
    val top = (size.height - frame.height * scale) / 2f
    return ((offset.x - left) / scale).coerceIn(0f, frame.width.toFloat()) to ((offset.y - top) / scale).coerceIn(0f, frame.height.toFloat())
}

private fun playwrightKeyName(event: AndroidKeyEvent): String = when (event.keyCode) {
    AndroidKeyEvent.KEYCODE_ENTER -> "Enter"
    AndroidKeyEvent.KEYCODE_DEL -> "Backspace"
    AndroidKeyEvent.KEYCODE_FORWARD_DEL -> "Delete"
    AndroidKeyEvent.KEYCODE_TAB -> "Tab"
    AndroidKeyEvent.KEYCODE_ESCAPE -> "Escape"
    AndroidKeyEvent.KEYCODE_DPAD_LEFT -> "ArrowLeft"
    AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> "ArrowRight"
    AndroidKeyEvent.KEYCODE_DPAD_UP -> "ArrowUp"
    AndroidKeyEvent.KEYCODE_DPAD_DOWN -> "ArrowDown"
    AndroidKeyEvent.KEYCODE_MOVE_HOME -> "Home"
    AndroidKeyEvent.KEYCODE_MOVE_END -> "End"
    AndroidKeyEvent.KEYCODE_PAGE_UP -> "PageUp"
    AndroidKeyEvent.KEYCODE_PAGE_DOWN -> "PageDown"
    AndroidKeyEvent.KEYCODE_SPACE -> " "
    else -> event.unicodeChar.takeIf { it != 0 }?.toChar()?.toString()
        ?: AndroidKeyEvent.keyCodeToString(event.keyCode).removePrefix("KEYCODE_")
}

@Composable private fun BBrowserTheme(content: @Composable () -> Unit) { MaterialTheme(content = content) }
