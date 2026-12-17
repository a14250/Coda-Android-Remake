package dev.coda.android.ui.components

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import dev.coda.android.data.AccountCenter
import dev.coda.android.ui.theme.CodaStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 登录面板：扫码 + 手机号两条路，都走插件 `auth@1`。
 *
 * 扫码用的是平台官方扫码页（插件给 `url`），宿主只负责显示与轮询。
 * 关键点：页面里的 `kugou://…` 这类 App 深链必须拦掉，否则 WebView 会用
 * 「ERR_UNKNOWN_URL_SCHEME」错误页盖住整个二维码。
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginSheet(
    account: AccountCenter,
    pluginId: String,
    pluginName: String,
    onDismiss: () -> Unit,
) {
    val palette = CodaStyle.palette
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var tab by remember { mutableStateOf(0) }
    var options by remember { mutableStateOf(AccountCenter.LoginOptions(qr = true, sms = false, web = false)) }
    val tabs = remember(options) {
        buildList {
            if (options.qr) add("扫码登录")
            if (options.sms) add("手机号")
            if (options.web || options.webPage != null) add("网页登录")
        }
    }
    var ticket by remember { mutableStateOf<AccountCenter.QrTicket?>(null) }
    var status by remember { mutableStateOf("正在向平台要二维码…") }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmed by remember { mutableStateOf(false) }

    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var countdown by remember { mutableStateOf(0) }
    var smsBusy by remember { mutableStateOf(false) }
    var importOpen by remember { mutableStateOf(false) }

    fun startQr() {
        error = null
        ticket = null
        status = "正在向平台要二维码…"
        scope.launch {
            account.createQr(pluginId)
                .onSuccess {
                    ticket = it
                    status = it.prompt ?: "用手机 App 扫码登录"
                }
                .onFailure {
                    error = "这个音源不支持扫码登录：" + (it.message ?: it::class.java.simpleName)
                    status = ""
                }
        }
    }

    LaunchedEffect(pluginId) {
        options = account.loginOptions(pluginId)
        tab = 0
        if (!options.qr && options.sms) tab = 1
        if (options.qr) startQr() else status = ""
    }

    // 面板关掉或换方式：让插件清掉中间态，别把半截会话留在内存里
    DisposableEffect(pluginId) {
        onDispose {
            ticket?.key?.let { k -> scope.launch { account.cancelQr(pluginId, k) } }
            scope.launch { account.cancelLogin(pluginId) }
        }
    }

    LaunchedEffect(ticket?.key) {
        val key = ticket?.key ?: return@LaunchedEffect
        var tries = 0
        var failures = 0
        while (tries < 200 && !confirmed) {
            delay(3000)
            tries++
            val r = account.checkQr(pluginId, key)
            when (r.status) {
                "waiting" -> status = "等待扫码…"
                "scanned" -> status = "已扫码，请在手机上点确认"
                "confirmed" -> {
                    confirmed = true
                    status = "登录成功" + (r.nickname?.let { "：$it" } ?: "")
                }
                "expired" -> {
                    status = "二维码已过期，点「重新生成」"
                    return@LaunchedEffect
                }
                "error" -> {
                    failures += 1
                    if (failures >= 15) {
                        error = cleanPluginError(r.message)
                        return@LaunchedEffect
                    }
                }
            }
        }
    }

    LaunchedEffect(confirmed) {
        if (confirmed) {
            delay(800)
            onDismiss()
        }
    }

    LaunchedEffect(countdown) {
        if (countdown > 0) {
            delay(1000)
            countdown -= 1
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 26.dp)) {
            Text("登录 $pluginName", style = MaterialTheme.typography.titleLarge, color = palette.text)
            Spacer(Modifier.height(4.dp))
            Text(
                "登录后能取到会员状态和自己的歌单；凭据只存本机，按插件隔离。",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
            )
            Spacer(Modifier.height(12.dp))

            Row(Modifier.background(palette.elevated, RoundedCornerShape(12.dp)).padding(3.dp)) {
                tabs.forEachIndexed { i, label ->
                    Text(
                        label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (tab == i) palette.text else palette.textSecondary,
                        modifier = Modifier
                            .background(
                                if (tab == i) palette.card else Color.Transparent,
                                RoundedCornerShape(10.dp),
                            )
                            .tapNoRipple {
                                tab = i
                                if (label != "扫码登录") {
                                    ticket?.key?.let { k -> scope.launch { account.cancelQr(pluginId, k) } }
                                } else if (ticket == null) {
                                    startQr()
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 7.dp),
                    )
                }
            }
            Spacer(Modifier.height(14.dp))

            if (tabs.isEmpty()) {
                Text(
                    options.note ?: "这个音源没有向 Coda 提供任何登录方式，可以直接用（免登录）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
            } else if (tabs.getOrNull(tab) == "扫码登录") {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 300.dp, max = 430.dp)
                        .height(400.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(palette.elevated, RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    val t = ticket
                    when {
                        // 插件直接给二维码图片的，原样显示
                        t?.imageBase64 != null -> {
                            val bitmap = remember(t.imageBase64) {
                                runCatching {
                                    val clean = t.imageBase64.substringAfter("base64,", t.imageBase64)
                                    val bytes = Base64.decode(clean, Base64.DEFAULT)
                                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                }.getOrNull()
                            }
                            if (bitmap != null) {
                                Image(
                                    bitmap = bitmap.asImageBitmap(),
                                    contentDescription = "登录二维码",
                                    modifier = Modifier.size(250.dp),
                                )
                            } else {
                                Text("二维码解码失败", color = palette.textSecondary)
                            }
                        }

                        // 插件给的是"扫码后要打开的链接"，桌面版 Coda 也是自己编码成二维码。
                        // 这里不再依赖 WebView 的可见渲染：页面把 canvas 转成 PNG 回传，
                        // 由 Compose 直接画，WebView 缩到 1px 只当生成器用（否则容易被尺寸/白屏坑到）。
                        t?.url != null -> {
                            var qrBitmap by remember(t.url) { mutableStateOf<Bitmap?>(null) }
                            var qrError by remember(t.url) { mutableStateOf<String?>(null) }
                            val js = remember {
                                "(function(){try{" +
                                    "if(typeof codaDraw==='function'){codaDraw();}" +
                                    "var c=document.querySelector('#q canvas');" +
                                    "if(c&&c.width>0){return c.toDataURL('image/png');}" +
                                    "var i=document.querySelector('#q img');" +
                                    "if(i&&i.src&&i.src.indexOf('data:image')===0){return i.src;}" +
                                    "var t=document.getElementById('tip');" +
                                    "return 'ERR:'+(t&&t.textContent?t.textContent:'页面里没有生成出二维码');" +
                                    "}catch(e){return 'ERR:'+(e&&e.message?e.message:String(e));}})()"
                            }
                            // 不依赖 WebView 自己渲染：直接问页面要 canvas 的 PNG，
                            // 拿回来用 Compose 画，尺寸/白屏问题一次绕开
                            fun pull(view: WebView, attempt: Int) {
                                view.evaluateJavascript(js) { raw ->
                                    val text = runCatching {
                                        org.json.JSONTokener(raw).nextValue() as String
                                    }.getOrNull().orEmpty()
                                    if (text.startsWith("data:image")) {
                                        val clean = text.substringAfter("base64,", text)
                                        val bytes = runCatching { Base64.decode(clean, Base64.DEFAULT) }.getOrNull()
                                        val bmp = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                                        if (bmp != null) qrBitmap = bmp else qrError = "二维码图片解码失败"
                                    } else if (text.startsWith("ERR:")) {
                                        if (attempt < 3) view.postDelayed({ pull(view, attempt + 1) }, 420)
                                        else qrError = text.removePrefix("ERR:")
                                    } else if (attempt < 3) {
                                        view.postDelayed({ pull(view, attempt + 1) }, 420)
                                    } else {
                                        qrError = "页面没有返回二维码"
                                    }
                                }
                            }
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                AndroidView(
                                    factory = { ctx ->
                                        WebView(ctx).apply {
                                            setBackgroundColor(android.graphics.Color.WHITE)
                                            settings.javaScriptEnabled = true
                                            settings.domStorageEnabled = true
                                            webViewClient = object : WebViewClient() {
                                                override fun onPageFinished(view: WebView, p: String?) {
                                                    super.onPageFinished(view, p)
                                                    view.postDelayed({ pull(view, 0) }, 320)
                                                }
                                            }
                                            loadUrl(
                                                "file:///android_asset/qr.html#" +
                                                    android.net.Uri.encode(t.url)
                                            )
                                        }
                                    },
                                    modifier = Modifier.size(2.dp),
                                )
                                val bmp = qrBitmap
                                when {
                                    bmp != null -> Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "登录二维码",
                                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                                        modifier = Modifier.fillMaxWidth(0.84f).fillMaxHeight(0.94f),
                                    )

                                    qrError != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            "二维码生成失败：" + qrError,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.danger,
                                        )
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            "点下面「重新生成」，或用上面的网页登录",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.textSecondary,
                                        )
                                    }

                                    else -> CircularProgressIndicator(
                                        Modifier.size(24.dp), strokeWidth = 2.dp, color = palette.accent
                                    )
                                }
                            }
                        }
                        error == null -> CircularProgressIndicator(
                            Modifier.size(24.dp), strokeWidth = 2.dp, color = palette.accent
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text(status, style = MaterialTheme.typography.bodyMedium, color = palette.text)
                error?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = palette.danger)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "重新生成",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.accent,
                    modifier = Modifier.tapNoRipple { startQr() }.padding(vertical = 6.dp),
                )
            } else if (tabs.getOrNull(tab) == "手机号") {
                TextField(
                    value = phone,
                    onValueChange = { phone = it.filter { c -> c.isDigit() }.take(11) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("手机号", color = palette.textTertiary) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedContainerColor = palette.card,
                        unfocusedContainerColor = palette.card,
                        focusedTextColor = palette.text,
                        unfocusedTextColor = palette.text,
                    ),
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextField(
                        value = code,
                        onValueChange = { code = it.filter { c -> c.isDigit() }.take(6) },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("验证码", color = palette.textTertiary) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = TextFieldDefaults.colors(
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            focusedContainerColor = palette.card,
                            unfocusedContainerColor = palette.card,
                            focusedTextColor = palette.text,
                            unfocusedTextColor = palette.text,
                        ),
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        if (countdown > 0) "${countdown}s" else "发送验证码",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (countdown > 0 || phone.length < 11) palette.textTertiary else palette.accent,
                        modifier = Modifier
                            .tapNoRipple {
                                if (countdown == 0 && phone.length >= 11) {
                                    scope.launch {
                                        account.sendSms(pluginId, phone)
                                            .onSuccess { countdown = it.coerceAtLeast(30) }
                                            .onFailure { error = "发送失败：" + (it.message ?: "未知错误") }
                                    }
                                }
                            }
                            .padding(8.dp),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        if (smsBusy) "登录中…" else "登录",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.accent,
                        modifier = Modifier
                            .tapNoRipple {
                                if (!smsBusy && phone.length >= 11 && code.length >= 4) {
                                    smsBusy = true
                                    error = null
                                    scope.launch {
                                        account.loginSms(pluginId, phone, code)
                                            .onSuccess {
                                                smsBusy = false
                                                confirmed = true
                                                status = "登录成功：$it"
                                            }
                                            .onFailure {
                                                smsBusy = false
                                                error = "登录失败：" + cleanPluginError(it.message)
                                            }
                                    }
                                }
                            }
                            .padding(8.dp),
                    )
                }
                error?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = palette.danger)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "部分平台手机号登录要求账号先绑定过手机；不行就走扫码。",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textTertiary,
                )
            } else {
                Text(
                    if (options.web) "在平台自己的网页里登录，登录完成后自动把登录态带回来。"
                    else "打开平台网页版，登录成功后自动抓取全部 cookie 作为凭据（含 HttpOnly）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
                Spacer(Modifier.height(14.dp))
                dev.coda.android.ui.components.PillButton(
                    text = if (smsBusy) "等待网页登录…" else "打开平台登录页",
                    accent = true,
                    onClick = {
                        if (!smsBusy) {
                            smsBusy = true
                            error = null
                            status = "请在打开的网页里完成登录，登录完点右上角「完成」"
                            if (options.web) {
                                scope.launch {
                                    account.webLogin(pluginId)
                                        .onSuccess {
                                            smsBusy = false
                                            confirmed = true
                                            status = "登录成功：$it"
                                        }
                                        .onFailure {
                                            smsBusy = false
                                            error = "网页登录失败：" + cleanPluginError(it.message)
                                        }
                                }
                            } else {
                                // 插件没实现 webLogin：宿主自己开登录页，完成后把 cookie 全量抓回来
                                val page = options.webPage
                                if (page == null) {
                                    smsBusy = false
                                    error = "这个音源没有配置网页登录地址"
                                } else {
                                    val callId = "weblogin-" + pluginId + "-" + System.currentTimeMillis()
                                    dev.coda.android.plugin.WebSession.start(
                                        context = ctx,
                                        callId = callId,
                                        url = page,
                                        title = "登录 " + pluginName,
                                        userAgent = dev.coda.android.plugin.WebUa.DESKTOP,
                                        button = "完成登录",
                                        cookieNames = emptyList(),
                                    ) { payload ->
                                        val fail = payload.optString("error")
                                        if (fail.isNotEmpty()) {
                                            smsBusy = false
                                            error = fail
                                            return@start
                                        }
                                        val arr = payload.optJSONArray("cookies") ?: org.json.JSONArray()
                                        val jar = linkedMapOf<String, String>()
                                        for (i in 0 until arr.length()) {
                                            val o = arr.optJSONObject(i) ?: continue
                                            val n = o.optString("name")
                                            if (n.isNotEmpty()) jar[n] = o.optString("value")
                                        }
                                        scope.launch {
                                            account.applyWebCookies(pluginId, jar)
                                                .onSuccess {
                                                    smsBusy = false
                                                    confirmed = true
                                                    status = "登录成功：$it"
                                                }
                                                .onFailure {
                                                    smsBusy = false
                                                    error = "网页登录失败：" + cleanPluginError(it.message)
                                                }
                                        }
                                    }
                                }
                            }
                        }
                    },
                )
                error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = palette.danger)
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                "电脑上登录过？粘贴 Cookie 或导入凭据 →",
                style = MaterialTheme.typography.bodySmall,
                color = palette.accent,
                modifier = Modifier.tapNoRipple { importOpen = true }.padding(vertical = 6.dp),
            )
        }
    }

    if (importOpen) {
        ImportCredentialDialog(
            pluginName = pluginName,
            onDismiss = { importOpen = false },
            onImport = { text ->
                importOpen = false
                scope.launch {
                    account.importCredentials(pluginId, text)
                        .onSuccess {
                            confirmed = true
                            status = "登录成功：$it"
                            error = null
                        }
                        .onFailure { error = "导入失败：" + (it.message ?: "未知错误") }
                }
            },
        )
    }
}

/**
 * 手动导入登录凭据。
 *
 * 有些平台的登录页在安卓 WebView 里根本走不通（风控、深链、后台网页），
 * 最稳的路子是：电脑浏览器登录 → 导出 cookie JSON → 粘进来 / 选文件 / 给网址。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ImportCredentialDialog(
    pluginName: String,
    onDismiss: () -> Unit,
    onImport: (String) -> Unit,
) {
    val palette = CodaStyle.palette
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use {
                    it.readBytes().toString(Charsets.UTF_8)
                }
            }.getOrNull()?.let { text = it.trim() }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(palette.elevated, RoundedCornerShape(22.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("导入 $pluginName 登录凭据", style = MaterialTheme.typography.titleMedium, color = palette.text)
            Text(
                "粘贴 JSON，或填一个返回 JSON 的网址，也可以选本地文件。\n" +
                    "例：{\"MUSIC_U\":\"…\",\"userid\":\"123\"}；QQ 是 {\"uin\":\"…\",\"qqmusic_key\":\"…\"}",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
            )
            TextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth().height(150.dp),
                placeholder = { Text("{\"userid\":\"…\",\"cookie\":\"…\"}", color = palette.textTertiary) },
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = palette.card,
                    unfocusedContainerColor = palette.card,
                    focusedTextColor = palette.text,
                    unfocusedTextColor = palette.text,
                ),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    "选择文件",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.accent,
                    modifier = Modifier
                        .tapNoRipple { runCatching { picker.launch(arrayOf("application/json", "text/plain", "*/*")) } }
                        .padding(vertical = 6.dp),
                )
                Text(
                    "取消",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary,
                    modifier = Modifier.tapNoRipple { onDismiss() }.padding(vertical = 6.dp),
                )
                Box(Modifier.weight(1f))
                Text(
                    "导入",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (text.isBlank()) palette.textTertiary else palette.accent,
                    modifier = Modifier
                        .tapNoRipple { if (text.isNotBlank()) onImport(text) }
                        .padding(vertical = 6.dp),
                )
            }
        }
    }
}

/** 把运行时包装出来的前缀剥掉，用户看到的只应该是插件自己给的那句话。 */
private fun cleanPluginError(raw: String?): String {
    var msg = raw ?: "未知错误"
    listOf(
        "plugin call failed: ", "plugin call failed:", "rejected: ", "auth-required: ",
        "server: ", "network: ", "invalid-argument: ",
    ).forEach { msg = msg.replace(it, "") }
    return msg.trim().ifEmpty { "未知错误" }
}
