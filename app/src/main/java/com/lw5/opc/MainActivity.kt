package com.lw5.opc

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.lw5.opc.ui.theme.OpcTheme
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { OpcTheme { Surface(Modifier.fillMaxSize()) { Home(this) } } }
    }
}

@Composable
private fun Home(activity: MainActivity) {
    val store = remember { ConfigStore(activity) }
    var config by remember { mutableStateOf<RouterConfig?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(false) }
    val snapshot by Router.state.collectAsState()
    val busy by Router.busy.collectAsState()
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        config = withContext(Dispatchers.IO) { store.read() }
        edit = config == null
        loaded = true
    }
    LaunchedEffect(loaded, edit, config) {
        if (loaded && !edit && config != null) activity.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                Router.refresh(activity)
                delay(20000)
            }
        }
    }
    BackHandler(edit && config != null) { edit = false }
    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Text(activity.getString(R.string.launcher_name), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                if (config != null) TextButton(onClick = { edit = !edit }, enabled = !busy && !refreshing) {
                    Text(if (edit) "返回" else "配置路由器")
                }
            }
            val router = config
            when {
                !loaded -> CircularProgressIndicator()
                edit || router == null -> Editor(router, store) { config = it; edit = false }
                else -> {
                    Text(router.toString(), style = MaterialTheme.typography.titleMedium)
                    val status = snapshot.status
                    Card(colors = CardDefaults.cardColors(containerColor =
                        if (status == Status.RUNNING) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerHigh)) {
                        Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("OpenClash", style = MaterialTheme.typography.titleMedium)
                            Text(status.label, style = MaterialTheme.typography.displaySmall)
                            if (snapshot.message.isNotEmpty()) Text(snapshot.message)
                            if (busy || refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (opposite(status) != null) Button(
                                    onClick = { Router.toggle(activity, status) }, enabled = !busy && !refreshing
                                ) { Text(if (status == Status.RUNNING) "关闭服务" else "开启服务") }
                                OutlinedButton(onClick = {
                                    refreshing = true
                                    scope.launch {
                                        try { Router.refresh(activity, true) } finally { refreshing = false }
                                    }
                                }, enabled = !busy && !refreshing) { Text("刷新状态") }
                            }
                        }
                    }
                    SpeedCard(router)
                    Text("下拉控制中心不会连接路由器。点击磁贴后，应用会先确认当前状态再切换。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun Editor(config: RouterConfig?, store: ConfigStore, saved: (RouterConfig) -> Unit) {
    var host by remember { mutableStateOf(config?.host ?: "") }
    var user by remember { mutableStateOf(config?.username ?: "root") }
    var password by remember { mutableStateOf(config?.password ?: "") }
    var port by remember { mutableStateOf((config?.port ?: 22).toString()) }
    var message by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val imported = withContext(Dispatchers.IO) { runCatching { store.import(uri) }.getOrNull() }
            if (imported == null) message = "无法读取配置，请检查 JSON 或直接填写。"
            else {
                host = imported.host
                user = imported.username
                password = imported.password
                port = imported.port.toString()
                message = "已读取配置，确认后保存即可。"
            }
        }
    }
    Text("路由器连接", style = MaterialTheme.typography.titleLarge)
    Text("只在可信网络使用。密码以明文 JSON 保存在应用内部，SSH 不校验主机指纹。")
    OutlinedTextField(host, { host = it }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text("路由器地址") }, placeholder = { Text("192.168.1.1") })
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(user, { user = it }, Modifier.weight(2f), singleLine = true, label = { Text("用户名") })
        OutlinedTextField(port, { port = it }, Modifier.weight(1f), singleLine = true,
            label = { Text("端口") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text("SSH 密码") }, visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
    if (message.isNotEmpty()) Text(message)
    Button(onClick = {
        val value = RouterConfig(host.trim(), user.trim(), password, port.toIntOrNull() ?: 0)
        if (!value.valid()) message = "请填写地址、用户名、密码和有效端口（1–65535）。"
        else {
            saving = true
            scope.launch {
                try {
                    Router.save(context, value)
                    saved(value)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { message = "无法保存配置，请检查设备存储空间。" }
                finally { saving = false }
            }
        }
    }, modifier = Modifier.fillMaxWidth(), enabled = !saving) { Text(if (saving) "正在保存并连接…" else "保存并连接") }
    TextButton({ picker.launch(arrayOf("*/*")) }, enabled = !saving) { Text("从 JSON 文件导入") }
}

@Composable
private fun SpeedCard(router: RouterConfig) {
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var info by remember { mutableStateOf("") }
    val results = remember(router) { mutableStateMapOf<Mode, Measurement>() }
    OutlinedCard {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("局域网测速", style = MaterialTheme.typography.titleLarge)
            Text("本机与路由器之间，每次 5 秒。UDP 以 10 Mbps 发送。", style = MaterialTheme.typography.bodyMedium)
            for (mode in Mode.entries) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    val reading = results[mode]
                    Column(Modifier.weight(1f)) {
                        Text(mode.title)
                        if (reading != null) {
                            Text("%.1f Mbps".format(reading.mbps), fontWeight = FontWeight.Bold)
                            if (mode == Mode.UDP) Text("丢包 %.2f%% · 抖动 %.2f ms".format(reading.loss, reading.jitterMs))
                        }
                    }
                    OutlinedButton(onClick = {
                        info = "正在测试 ${mode.title}…"
                        results.remove(mode)
                        job = scope.launch {
                            try {
                                results[mode] = measure(router, mode)
                                info = ""
                            } catch (e: CancellationException) {
                                info = "已取消"
                                throw e
                            } catch (_: Exception) {
                                info = "测速失败，请检查 SSH、路由器 iperf3 和局域网端口访问。"
                            } finally { job = null }
                        }
                    }, enabled = job == null) { Text("测速") }
                }
            }
            if (info.isNotEmpty()) Text(info)
            if (job != null) TextButton({ job?.cancel() }) { Text("取消测速") }
        }
    }
}
