package com.fish.shot

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import rikka.shizuku.Shizuku
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.FloatingNavigationBar
import top.yukonga.miuix.kmp.basic.FloatingNavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.icon.symbol.HomeFill
import top.yukonga.miuix.kmp.icon.symbol.SettingsFill
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

private enum class Page { Tools, Shot, Record, Settings, About, License }

class MainActivity : ComponentActivity() {
    private var status by mutableStateOf("")
    private var overlayOn by mutableStateOf(false)

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { _, result ->
        status = if (result == PackageManager.PERMISSION_GRANTED) {
            "Shizuku 已授权"
        } else {
            "Shizuku 没授权，截不了。点开关重新授权。"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Shizuku.addRequestPermissionResultListener(permissionListener)
        Shizuku.addBinderReceivedListener { runOnUiThread { refresh() } }
        refresh()
        setContent {
            MiuixTheme(controller = ThemeController(ColorSchemeMode.System)) {
                App()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        super.onDestroy()
    }

    @Composable
    private fun App() {
        var tab by remember { mutableIntStateOf(0) }
        var page by remember { mutableStateOf(Page.Tools) }
        val stack = remember { mutableStateListOf<Page>() }
        val dark = isSystemInDarkTheme()

        fun open(next: Page) {
            stack.add(page)
            page = next
        }
        fun back() {
            page = if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) else Page.Tools
        }

        BackHandler(enabled = page != Page.Tools && page != Page.Settings) {
            back()
        }

        val title = when (page) {
            Page.Tools -> "FishBox"
            Page.Shot -> "截屏"
            Page.Record -> "录屏"
            Page.Settings -> "设置"
            Page.About -> "关于"
            Page.License -> "开源协议"
        }

        val gradient = if (page == Page.About || page == Page.License) {
            if (dark) {
                Brush.verticalGradient(
                    listOf(Color(0xFF2A2438), Color(0xFF1E1B2E), Color(0xFF16141F)),
                )
            } else {
                Brush.verticalGradient(
                    listOf(Color(0xFFF6D9E8), Color(0xFFE4DFF7), Color(0xFFD9E8F7)),
                )
            }
        } else {
            Brush.verticalGradient(
                listOf(MiuixTheme.colorScheme.background, MiuixTheme.colorScheme.background),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(gradient),
        ) {
            Scaffold(
                containerColor = Color.Transparent,
                topBar = {
                    TopAppBar(
                        title = title,
                        color = Color.Transparent,
                        navigationIcon = {
                            if (page == Page.Shot || page == Page.Record || page == Page.About || page == Page.License) {
                                IconButton(onClick = { back() }) {
                                    Icon(
                                        imageVector = MiuixIcons.Symbol.Back.toImageVector(),
                                        contentDescription = "返回",
                                    )
                                }
                            }
                        },
                    )
                },
                bottomBar = {
                    if (page == Page.Tools || page == Page.Settings) {
                        FloatingNavigationBar {
                            FloatingNavigationBarItem(
                                selected = tab == 0,
                                onClick = { tab = 0; stack.clear(); page = Page.Tools },
                                icon = MiuixIcons.Symbol.HomeFill.toImageVector(),
                                label = "工具",
                            )
                            FloatingNavigationBarItem(
                                selected = tab == 1,
                                onClick = { tab = 1; stack.clear(); page = Page.Settings },
                                icon = MiuixIcons.Symbol.SettingsFill.toImageVector(),
                                label = "设置",
                            )
                        }
                    }
                },
            ) { padding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(horizontal = 16.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    when (page) {
                        Page.Tools -> ToolsPage { open(it) }
                        Page.Shot -> ShotPage()
                        Page.Record -> RecordPage()
                        Page.Settings -> SettingsPage { open(Page.About) }
                        Page.About -> AboutPage { open(Page.License) }
                        Page.License -> LicensePage()
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }
    }

    @Composable
    private fun ToolsPage(open: (Page) -> Unit) {
        SmallTitle(text = "工具")
        Card(modifier = Modifier.fillMaxWidth()) {
            ArrowPreference(
                title = "截屏",
                summary = "受保护页面也能截，悬浮窗点相机",
                onClick = { open(Page.Shot) },
            )
            ArrowPreference(
                title = "录屏",
                summary = "下拉快捷栏瓷砖开始和停止",
                onClick = { open(Page.Record) },
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Button(
            onClick = { if (overlayOn) stopOverlay() else start() },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(text = if (overlayOn) "关掉悬浮窗" else "开始（悬浮窗）")
        }
    }

    @Composable
    private fun ShotPage() {
        SmallTitle(text = "怎么用")
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(text = "点开始后桌面上会出现悬浮窗，切到要截的页面，点相机图标截图。禁截屏的页面也能截。", fontSize = 14.sp, color = Color(0xFF8A8A96), lineHeight = 24.sp)
                Spacer(modifier = Modifier.height(8.dp))
                Text(text = "图片存相册 Pictures/FishBox", fontSize = 14.sp, color = Color(0xFF8A8A96), lineHeight = 24.sp)
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        Button(
            onClick = { if (overlayOn) stopOverlay() else start() },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(text = if (overlayOn) "关掉悬浮窗" else "开始（悬浮窗）")
        }
    }

    @Composable
    private fun RecordPage() {
        SmallTitle(text = "两种开录方式")
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(text = "悬浮窗录屏", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "点开始打开悬浮窗，点下面的录屏图标开录，再点停止。录的时候悬浮窗自动藏起来，不进画面；录完不自己回来，想再用回 App 点开始。",
                    fontSize = 14.sp,
                    color = Color(0xFF8A8A96),
                    lineHeight = 24.sp,
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(text = "快捷栏录屏", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "下拉快捷栏，点编辑，把「录屏」瓷砖拖上去。点瓷砖开始录，再点停止，瓷砖亮起表示正在录。不用开悬浮窗，桌面上什么都不留。点瓷砖那一下，下拉栏可能被录进开头一两帧，收起后就干净了。",
                    fontSize = 14.sp,
                    color = Color(0xFF8A8A96),
                    lineHeight = 24.sp,
                )
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        SmallTitle(text = "区别")
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "两种录法本身一样：一帧帧截受保护画面拼成视频，无声音，禁录屏的页面也能录。区别只在怎么开、怎么停——悬浮窗顺手，还能顺带截图；快捷栏桌面干净，不用先开悬浮窗。录像都存相册 Movies/FishBox。",
                    fontSize = 14.sp,
                    color = Color(0xFF8A8A96),
                    lineHeight = 24.sp,
                )
            }
        }
    
        Spacer(modifier = Modifier.height(16.dp))
        SmallTitle(text = "录屏帧率")
        Card(modifier = Modifier.fillMaxWidth()) {
            var fps by remember {
                mutableIntStateOf(
                    getSharedPreferences("fishbox", MODE_PRIVATE).getInt("record_fps", 15),
                )
            }
            listOf(10, 15, 20, 24, 30).forEach { value ->
                ArrowPreference(
                    title = "$value 帧",
                    summary = when {
                        value == fps -> "当前使用"
                        value <= 15 -> "省电，文件小"
                        value >= 30 -> "最流畅，截不过来时实际帧率会低一些"
                        else -> "更流畅，文件更大"
                    },
                    onClick = {
                        fps = value
                        getSharedPreferences("fishbox", MODE_PRIVATE)
                            .edit().putInt("record_fps", value).apply()
                    },
                )
            }
        }
    }

    @Composable
    private fun SettingsPage(openAbout: () -> Unit) {
        var followSystem by remember { mutableStateOf(true) }
        val shizukuOn = Shizuku.pingBinder() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        SmallTitle(text = "连接")
        Card(modifier = Modifier.fillMaxWidth()) {
            SwitchPreference(
                checked = shizukuOn,
                onCheckedChange = { on -> if (on) connectShizuku() },
                title = "连接 Shizuku",
                summary = status,
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        SmallTitle(text = "外观")
        Card(modifier = Modifier.fillMaxWidth()) {
            SwitchPreference(
                checked = followSystem,
                onCheckedChange = { followSystem = it },
                title = "跟随系统深色模式",
                summary = "界面颜色跟系统走",
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        SmallTitle(text = "其他")
        Card(modifier = Modifier.fillMaxWidth()) {
            ArrowPreference(
                title = "关于",
                summary = "版本和说明",
                onClick = openAbout,
            )
        }
    }

    @Composable
    private fun AboutPage(openLicense: () -> Unit) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(modifier = Modifier.height(24.dp))
            AppIcon()
            Spacer(modifier = Modifier.height(20.dp))
            Text(
                text = "FishBox",
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF4A3FA3),
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "v3.0",
                fontSize = 15.sp,
                color = Color(0xFF6B6B7B),
                textAlign = TextAlign.Center,
            )
        }
        Spacer(modifier = Modifier.height(28.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            ArrowPreference(
                title = "开源协议",
                summary = "AGPL-3.0",
                onClick = openLicense,
            )
            ArrowPreference(
                title = "项目仓库",
                summary = "github.com/mist-rill/FishBox",
                onClick = {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/mist-rill/FishBox")))
                },
            )
            ArrowPreference(
                title = "界面框架",
                summary = "Miuix",
                onClick = {},
            )
            ArrowPreference(
                title = "截图位置",
                summary = "Pictures/FishBox",
                onClick = {},
            )
            ArrowPreference(
                title = "录像位置",
                summary = "Movies/FishBox",
                onClick = {},
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(text = "多功能小工具合集，截屏和录屏走 Shizuku，受保护页面也能截。", fontSize = 14.sp, color = Color(0xFF8A8A96), lineHeight = 24.sp)
            }
        }
    }


    @Composable
    private fun LicensePage() {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "FishBox 开源协议",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "GNU Affero General Public License v3.0 (AGPL-3.0)\n本项目源代码完全公开，欢迎阅读、学习与二次开发。",
                fontSize = 14.sp,
                color = Color(0xFF8A8A96),
                lineHeight = 22.sp,
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(text = "一、开源协议摘要", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "本应用采用 GNU Affero General Public License v3.0 (AGPL-3.0) 开源。你可以自由使用、学习、修改，甚至用于商业目的；但如果你把本应用或其修改版通过网络提供给他人使用，就必须同时向这些用户提供完整的对应源代码。",
                    fontSize = 14.sp,
                    color = Color(0xFF8A8A96),
                    lineHeight = 24.sp,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFFEAF0FB))
                        .padding(14.dp),
                ) {
                    Text(
                        text = "这是 AGPL 与 MIT 最主要的区别：MIT 只要求「分发二进制时附带许可证」。AGPL 多了一条——只要通过网络向用户提供服务，就必须开放源码。如果你只是个人下载安装自用，AGPL 不会向你提出任何要求。",
                        fontSize = 14.sp,
                        color = Color(0xFF8A8A96),
                        lineHeight = 24.sp,
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                Text(text = "你可以做什么", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "•  自由使用：个人学习、备份、多设备安装、非商业目的的使用，无需申请。\n•  研究源码：本应用全部代码开源，可自由查看、理解其实现方式。\n•  二次分发：可以重新发布原版或修改版，但必须保留本协议声明与版权信息。\n•  商用：允许收费销售软件、基于它提供收费服务，AGPL 并不禁止商业使用。",
                    fontSize = 14.sp,
                    color = Color(0xFF8A8A96),
                    lineHeight = 26.sp,
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(text = "项目仓库", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "github.com/mist-rill/FishBox",
                    fontSize = 14.sp,
                    color = Color(0xFF4A6FE3),
                    lineHeight = 24.sp,
                )
            }
        }
    }

    @Composable
    private fun AppIcon() {
        Box(
            modifier = Modifier
                .size(104.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFFF2B879), Color(0xFFE87FA3), Color(0xFF7B8FE0)),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(64.dp)) {
                val w = size.width
                val h = size.height
                // fish body outline
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(w * 0.08f, h * 0.28f),
                    size = Size(w * 0.62f, h * 0.44f),
                    cornerRadius = CornerRadius(w * 0.22f, h * 0.22f),
                    style = Stroke(width = w * 0.07f),
                )
                // tail
                drawLine(
                    color = Color.White,
                    start = Offset(w * 0.68f, h * 0.50f),
                    end = Offset(w * 0.92f, h * 0.30f),
                    strokeWidth = w * 0.07f,
                )
                drawLine(
                    color = Color.White,
                    start = Offset(w * 0.68f, h * 0.50f),
                    end = Offset(w * 0.92f, h * 0.70f),
                    strokeWidth = w * 0.07f,
                )
                drawLine(
                    color = Color.White,
                    start = Offset(w * 0.92f, h * 0.30f),
                    end = Offset(w * 0.92f, h * 0.70f),
                    strokeWidth = w * 0.07f,
                )
                // eye
                drawCircle(
                    color = Color.White,
                    radius = w * 0.055f,
                    center = Offset(w * 0.28f, h * 0.46f),
                )
            }
        }
    }

    private fun connectShizuku() {
        if (!Shizuku.pingBinder()) {
            Toast.makeText(this, "Shizuku 没运行，先去启动它", Toast.LENGTH_LONG).show()
            refresh()
            return
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(1)
        } else {
            refresh()
        }
    }

    private fun refresh() {
        status = when {
            !Shizuku.pingBinder() ->
                "Shizuku 没在运行。先打开 Shizuku，用无线调试启动它，再回来打开开关。"
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED ->
                "Shizuku 已授权"
            else ->
                "Shizuku 在运行，还没授权。打开开关授权。"
        }
    }

    private fun start() {
        if (!Shizuku.pingBinder()) {
            Toast.makeText(this, "Shizuku 没运行，先去启动它", Toast.LENGTH_LONG).show()
            refresh()
            return
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(1)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            status = "还差悬浮窗权限，在打开的页面里把开关打开，再回来点开始。"
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName"),
                ),
            )
            return
        }
        startForegroundService(Intent(this, ShotService::class.java))
        overlayOn = true
        Toast.makeText(this, "悬浮窗已开", Toast.LENGTH_SHORT).show()
    }

    private fun stopOverlay() {
        stopService(Intent(this, ShotService::class.java))
        overlayOn = false
    }
}
