package com.example.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.ConversationEntity
import com.example.data.local.MessageEntity
import com.example.ui.components.ArfinAnimatedOrb
import com.example.ui.components.NeumorphicCircleButton
import com.example.ui.components.NeumorphicSurface
import com.example.ui.components.VoiceWaveformBars
import com.example.ui.theme.ArfinAmber
import com.example.ui.theme.ArfinEmerald
import com.example.ui.theme.MayaBannerBg
import com.example.ui.theme.MayaIceBottom
import com.example.ui.theme.MayaIceMid
import com.example.ui.theme.MayaIceTop
import com.example.ui.theme.MayaOrbRose
import com.example.ui.theme.MayaPinkDot
import com.example.ui.theme.MayaRecessedBg
import com.example.ui.theme.MayaShadowDark
import com.example.ui.theme.MayaSkyBlue
import com.example.viewmodel.ArfinMainViewModel
import com.example.viewmodel.ChatUiState
import com.example.voice.VoiceState
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class QuickModuleShortcut(
    val route: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector
)

val arfinModules = listOf(
    QuickModuleShortcut("voice", "Voice Live", "Two-way speech", Icons.Default.GraphicEq),
    QuickModuleShortcut("voice_clone", "Voice Clone", "ভয়েস ক্লোন স্টুডিও", Icons.Default.RecordVoiceOver),
    QuickModuleShortcut("chat", "AI Chat", "Multilingual brain", Icons.AutoMirrored.Filled.Chat),
    QuickModuleShortcut("vision", "AI Vision", "Camera & Screen", Icons.Default.Visibility),
    QuickModuleShortcut("research", "Research", "Web & citations", Icons.Default.Public),
    QuickModuleShortcut("image_gen", "Image Studio", "Nano Banana AI", Icons.Default.AutoAwesome),
    QuickModuleShortcut("coding", "Code Studio", "Web, GitHub, Vercel", Icons.Default.Code),
    QuickModuleShortcut("agent", "Agent Mode", "Multi-step tasks", Icons.Default.SmartToy),
    QuickModuleShortcut("macros", "Macros", "Voice routines", Icons.Default.Bolt),
    QuickModuleShortcut("study", "Study Board", "Tutor & Canvas", Icons.Default.School),
    QuickModuleShortcut("files", "Documents", "PDF, DOCX, XLSX", Icons.Default.Description),
    QuickModuleShortcut("memory", "Memory Vault", "Long-term facts", Icons.Default.Psychology),
    QuickModuleShortcut("phone_control", "Phone Hub", "Apps, Calls, WA", Icons.Default.PhoneAndroid),
    QuickModuleShortcut("devices", "PC & Home", "Link & Smart IoT", Icons.Default.DevicesOther),
    QuickModuleShortcut("productivity", "Planner", "Alarms & Tasks", Icons.Default.EventNote),
    QuickModuleShortcut("security", "Security HUD", "Guardian & SOS", Icons.Default.Shield),
    QuickModuleShortcut("settings", "Settings", "All 15 modules", Icons.Default.Settings)
)

private fun readBatteryPercent(context: Context): Int {
    val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return 100
    return bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 } ?: 100
}

private fun isDeviceOnline(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    val net = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(net) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}

private fun dynamicGreeting(): String {
    return when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
        in 5..11 -> "Good morning,"
        in 12..16 -> "Good afternoon,"
        in 17..21 -> "Good evening,"
        else -> "Good night,"
    }
}

@Composable
fun ArfinHomeScreen(
    viewModel: ArfinMainViewModel,
    onNavigate: (String) -> Unit,
    onOpenDrawer: () -> Unit = {}
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val voiceState by viewModel.voiceState.collectAsStateWithLifecycle()
    val rmsLevel by viewModel.voiceRmsLevel.collectAsStateWithLifecycle()
    val conversations by viewModel.conversations.collectAsStateWithLifecycle()
    val voiceBanner by viewModel.voiceBannerMessage.collectAsStateWithLifecycle()
    val isBgServiceRunning by viewModel.isVoiceServiceRunning.collectAsStateWithLifecycle()
    val activeClonedVoice by viewModel.activeClonedVoice.collectAsStateWithLifecycle()
    val activeSpeechLabel by viewModel.activeSpeechEngineLabel.collectAsStateWithLifecycle()
    val weather by viewModel.weatherSnapshot.collectAsStateWithLifecycle()

    var quickPrompt by remember { mutableStateOf("") }
    var micRationale by remember { mutableStateOf<String?>(null) }
    var touchGuardUnlockedOnce by remember { mutableStateOf(false) }
    var showAlertsDialog by remember { mutableStateOf(false) }

    val batteryPct = remember { readBatteryPercent(context) }
    val onlineNow = remember { isDeviceOnline(context) }
    val isLightMode = settings.themeMode != "Dark"
    val todayDay = remember { SimpleDateFormat("d", Locale.getDefault()).format(Date()) }
    val todayLabel = remember { SimpleDateFormat("EEE, MMM", Locale.getDefault()).format(Date()) }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            micRationale = null
            viewModel.startVoiceInteraction()
        } else {
            micRationale = "Microphone permission is needed for live voice interaction."
        }
    }

    val triggerMic = {
        if (voiceState == VoiceState.LISTENING || voiceState == VoiceState.SPEAKING) {
            viewModel.stopVoiceInteraction()
        } else {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (granted) viewModel.startVoiceInteraction()
            else micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                if (isLightMode) {
                    Brush.verticalGradient(listOf(MayaIceTop, MayaIceMid, MayaIceBottom))
                } else {
                    Brush.verticalGradient(listOf(MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.surface))
                }
            )
    ) {
        // Subtle HUD wireframe geometry backdrop behind Orb (Screenshot 1 signature)
        val lineTint = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawCircle(
                color = lineTint,
                radius = w * 0.62f,
                center = Offset(w * 0.52f, h * 0.44f),
                style = Stroke(width = 2f)
            )
            val pulsePath = Path().apply {
                moveTo(0f, h * 0.48f)
                lineTo(w * 0.22f, h * 0.44f)
                lineTo(w * 0.36f, h * 0.50f)
                lineTo(w * 0.72f, h * 0.42f)
                lineTo(w * 0.86f, h * 0.35f)
                lineTo(w, h * 0.41f)
            }
            drawPath(pulsePath, color = lineTint, style = Stroke(width = 2.2f))
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(top = 10.dp, bottom = 104.dp)
        ) {
            // 1. Top Bar: Neumorphic Menu + Brand + Bell with Pink Dot
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        NeumorphicCircleButton(
                            onClick = onOpenDrawer,
                            modifier = Modifier.testTag("home_drawer_button")
                        ) {
                            Icon(Icons.Default.Menu, contentDescription = "Open Menu", tint = MaterialTheme.colorScheme.onBackground)
                        }
                        Text(
                            text = settings.assistantName,
                            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold),
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }

                    Box {
                        NeumorphicCircleButton(
                            onClick = { showAlertsDialog = true },
                            modifier = Modifier.testTag("home_settings_button")
                        ) {
                            Icon(
                                Icons.Default.NotificationsNone,
                                contentDescription = "System Status & Alerts",
                                tint = MaterialTheme.colorScheme.onBackground
                            )
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = (-2).dp, y = 2.dp)
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(MayaPinkDot)
                        )
                    }
                }
            }

            // 2. Soft Blue Status Banner (Voice Clone & All Tools Ready — No Paywall)
            item {
                Surface(
                    onClick = { onNavigate("voice_clone") },
                    shape = RoundedCornerShape(20.dp),
                    color = if (isLightMode) MayaBannerBg.copy(alpha = 0.85f) else MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth().testTag("home_voice_clone_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            if (settings.clonedVoiceEnabled) Icons.Default.RecordVoiceOver else Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = MayaSkyBlue,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (settings.clonedVoiceEnabled && activeClonedVoice != null) {
                                    "Voice Clone • ${activeClonedVoice?.name}"
                                } else {
                                    "ARFIN Pro • ${settings.geminiVoiceName} Neural"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = activeSpeechLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "Voice Clone",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MayaSkyBlue
                        )
                    }
                }
            }

            // 3. Greeting + Raised Power/Energy Pill
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = dynamicGreeting(),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (settings.appLanguage == "Bengali") "বন্ধু" else "Friend",
                            style = MaterialTheme.typography.displaySmall.copy(fontSize = 32.sp, fontWeight = FontWeight.ExtraBold),
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }

                    NeumorphicSurface(
                        shape = RoundedCornerShape(18.dp),
                        onClick = { onNavigate("settings") },
                        modifier = Modifier.testTag("home_energy_pill")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Bolt, contentDescription = null, tint = ArfinAmber, modifier = Modifier.size(18.dp))
                            Column {
                                Text("$batteryPct%", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text("Power", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            // 4. Centerpiece Golden Neural Constellation Orb
            item {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    ArfinAnimatedOrb(
                        voiceState = voiceState,
                        rmsLevel = rmsLevel,
                        avatarStyle = settings.avatarStyle,
                        animationsEnabled = settings.orbAnimationsEnabled,
                        size = 228.dp,
                        onClick = {
                            if (settings.touchGuardEnabled && !touchGuardUnlockedOnce) {
                                touchGuardUnlockedOnce = true
                            } else {
                                triggerMic()
                            }
                        }
                    )

                    if (voiceState != VoiceState.IDLE || voiceBanner != null || micRationale != null || (settings.touchGuardEnabled && !touchGuardUnlockedOnce)) {
                        Spacer(modifier = Modifier.height(6.dp))
                        if (voiceState == VoiceState.LISTENING || voiceState == VoiceState.SPEAKING) {
                            VoiceWaveformBars(voiceState = voiceState, rmsLevel = rmsLevel)
                        }
                        val statusText = when {
                            settings.touchGuardEnabled && !touchGuardUnlockedOnce -> "Touch Guard Active • Tap Orb once to arm mic"
                            voiceState == VoiceState.LISTENING -> "Listening... Speak in বাংলা, English, or हिन्दी"
                            voiceState == VoiceState.PROCESSING -> "${settings.assistantName} is thinking..."
                            voiceState == VoiceState.SPEAKING -> "Speaking • Tap Orb to interrupt"
                            voiceState == VoiceState.SLEEPING -> "Sleeping • Say \"${settings.wakeWord}\""
                            micRationale != null -> micRationale!!
                            else -> voiceBanner.orEmpty()
                        }
                        if (statusText.isNotBlank()) {
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (micRationale != null) MaterialTheme.colorScheme.error else MayaSkyBlue
                            )
                        }
                    }
                }
            }

            // 5. Three Raised White Action Pills (Voice, Study, Journal)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HomeActionPill(
                        label = "Voice",
                        icon = Icons.Default.MusicNote,
                        onClick = { onNavigate("voice") },
                        modifier = Modifier.weight(1f).testTag("home_pill_voice")
                    )
                    HomeActionPill(
                        label = "Study",
                        icon = Icons.Default.MenuBook,
                        onClick = { onNavigate("study") },
                        modifier = Modifier.weight(1f).testTag("home_pill_study")
                    )
                    HomeActionPill(
                        label = "Journal",
                        icon = Icons.Default.Edit,
                        onClick = { onNavigate("memory") },
                        modifier = Modifier.weight(1f).testTag("home_pill_journal")
                    )
                }
            }

            // 6. Three Square Soft Neumorphic Info Cards (Weather, Today, Mood)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Weather Card (Live Open-Meteo)
                    NeumorphicSurface(
                        shape = RoundedCornerShape(22.dp),
                        onClick = {
                            viewModel.refreshLiveWeather()
                            onNavigate("research")
                        },
                        modifier = Modifier.weight(1f).height(126.dp).testTag("home_card_weather")
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(12.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Default.WbSunny, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("Weather", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Column {
                                Text(
                                    text = weather?.let { "${it.temperatureC}°" } ?: if (onlineNow) "..." else "--°",
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = weather?.condition ?: if (onlineNow) "Syncing" else "Offline",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                Icon(Icons.Default.WaterDrop, contentDescription = null, modifier = Modifier.size(12.dp), tint = MayaSkyBlue)
                                Text(
                                    text = weather?.let { "${it.humidityPercent}%" } ?: "Live",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    // Today Calendar Card
                    NeumorphicSurface(
                        shape = RoundedCornerShape(22.dp),
                        onClick = { onNavigate("productivity") },
                        modifier = Modifier.weight(1f).height(126.dp).testTag("home_card_today")
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(12.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Default.CalendarToday, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("Today", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Column {
                                Text(
                                    text = todayDay,
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = todayLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = "Planner",
                                style = MaterialTheme.typography.labelSmall,
                                color = MayaSkyBlue
                            )
                        }
                    }

                    // Mood / Personality Card
                    NeumorphicSurface(
                        shape = RoundedCornerShape(22.dp),
                        onClick = { viewModel.cyclePersonalityMode() },
                        modifier = Modifier.weight(1f).height(126.dp).testTag("home_card_mood")
                    ) {
                        Box(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                            Icon(
                                Icons.Default.Favorite,
                                contentDescription = null,
                                tint = MayaOrbRose.copy(alpha = 0.25f),
                                modifier = Modifier.size(54.dp).align(Alignment.Center)
                            )
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Icon(Icons.Default.Favorite, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("Mood", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Column {
                                    Text(
                                        text = settings.personalityMode,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "All ready",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = "Tap to switch",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MayaSkyBlue
                                )
                            }
                        }
                    }
                }
            }

            // 7. Recessed Pill Ask Bar (Exact Screenshot 1 Composer)
            item {
                Surface(
                    shape = RoundedCornerShape(30.dp),
                    color = if (isLightMode) MayaRecessedBg else MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MayaShadowDark.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth().testTag("home_quick_prompt_bar")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { onNavigate("files") },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Default.AttachFile, contentDescription = "Documents & Attach", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }

                        Box(
                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (quickPrompt.isEmpty()) {
                                Text(
                                    text = "Ask ${settings.assistantName} anything...",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            BasicTextField(
                                value = quickPrompt,
                                onValueChange = { quickPrompt = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                                cursorBrush = SolidColor(MayaSkyBlue),
                                modifier = Modifier.fillMaxWidth().testTag("home_quick_prompt_input")
                            )
                        }

                        NeumorphicCircleButton(
                            onClick = {
                                if (quickPrompt.isNotBlank()) {
                                    val text = quickPrompt
                                    quickPrompt = ""
                                    viewModel.startNewConversation()
                                    viewModel.sendChatMessage(text)
                                    onNavigate("chat")
                                } else {
                                    onNavigate("chat")
                                }
                            },
                            size = 44.dp,
                            modifier = Modifier.testTag("home_quick_send_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send to AI Chat", tint = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }

            // Scroll below the fold: All Modules & Recent Conversations
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "All ARFIN Tools",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = onOpenDrawer) {
                        Text("Side Menu >", color = MayaSkyBlue)
                    }
                }
            }

            items(arfinModules.chunked(3)) { rowModules ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowModules.forEach { module ->
                        NeumorphicSurface(
                            shape = RoundedCornerShape(18.dp),
                            onClick = { onNavigate(module.route) },
                            modifier = Modifier
                                .weight(1f)
                                .height(88.dp)
                                .testTag("module_card_${module.route}")
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(10.dp),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Icon(
                                    imageVector = module.icon,
                                    contentDescription = module.title,
                                    tint = MayaSkyBlue,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column {
                                    Text(
                                        text = module.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = module.subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    repeat(3 - rowModules.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Recent Conversations", style = MaterialTheme.typography.titleLarge)
                    TextButton(
                        onClick = {
                            viewModel.startNewConversation()
                            onNavigate("chat")
                        },
                        modifier = Modifier.testTag("home_new_chat_button")
                    ) {
                        Text("+ New Chat", color = MayaSkyBlue)
                    }
                }
            }

            if (conversations.isEmpty()) {
                item {
                    NeumorphicSurface(
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No conversations saved yet. Tap the Orb or ask a question above to start immediately—no login required.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(conversations.take(5), key = { it.id }) { conv ->
                    ConversationSummaryCard(
                        conversation = conv,
                        onOpen = {
                            viewModel.selectConversation(conv.id)
                            onNavigate("chat")
                        },
                        onDelete = { viewModel.deleteConversation(conv.id) }
                    )
                }
            }
        }
    }

    if (showAlertsDialog) {
        AlertDialog(
            onDismissRequest = { showAlertsDialog = false },
            title = { Text("${settings.assistantName} HUD Status") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("AI Model: ${settings.selectedModel}")
                    Text("Voice Engine: $activeSpeechLabel")
                    Text("Wake Standby: ${if (isBgServiceRunning) "Active (\"${settings.wakeWord}\")" else "Off"}")
                    Text("Network: ${if (onlineNow) "Connected" else "Offline"} • Battery: $batteryPct%")
                }
            },
            confirmButton = {
                Button(onClick = {
                    showAlertsDialog = false
                    onNavigate("settings")
                }) { Text("Open Settings") }
            },
            dismissButton = {
                TextButton(onClick = { showAlertsDialog = false }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun HomeActionPill(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    NeumorphicSurface(
        shape = RoundedCornerShape(22.dp),
        onClick = onClick,
        modifier = modifier.height(48.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(icon, contentDescription = label, tint = MayaSkyBlue, modifier = Modifier.size(17.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun ConversationSummaryCard(
    conversation: ConversationEntity,
    onOpen: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        onClick = onOpen,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth().testTag("conversation_card_${conversation.id}")
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(conversation.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${conversation.modelUsed} • ${conversation.personalityMode}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.DeleteOutline, contentDescription = "Delete conversation")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArfinChatScreen(
    viewModel: ArfinMainViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val messages by viewModel.activeMessages.collectAsStateWithLifecycle()
    val conversations by viewModel.conversations.collectAsStateWithLifecycle()
    val chatState by viewModel.chatUiState.collectAsStateWithLifecycle()
    val voiceState by viewModel.voiceState.collectAsStateWithLifecycle()

    var input by remember { mutableStateOf("") }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showModelMenu by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.startVoiceInteraction()
    }

    LaunchedEffect(messages.size, chatState) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Column {
                    Text("${settings.assistantName} AI Chat", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "${settings.selectedModel} • ${settings.personalityMode}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            },
            navigationIcon = {
                IconButton(onClick = onBack, modifier = Modifier.testTag("chat_back_button")) {
                    Icon(Icons.Default.ArrowBackIosNew, contentDescription = "Back")
                }
            },
            actions = {
                Box {
                    IconButton(onClick = { showModelMenu = true }, modifier = Modifier.testTag("chat_model_switch_button")) {
                        Icon(Icons.Default.Memory, contentDescription = "Switch Model")
                    }
                    DropdownMenu(expanded = showModelMenu, onDismissRequest = { showModelMenu = false }) {
                        listOf("gemini-4-hydrogen", "gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-4-argon").forEach { m ->
                            DropdownMenuItem(
                                text = { Text(if (m == settings.selectedModel) "✓ $m" else m) },
                                onClick = {
                                    showModelMenu = false
                                    viewModel.updateSelectedModel(m)
                                }
                            )
                        }
                    }
                }
                IconButton(onClick = { showHistorySheet = true }, modifier = Modifier.testTag("chat_history_button")) {
                    Icon(Icons.Default.History, contentDescription = "Conversation History")
                }
                IconButton(onClick = { viewModel.startNewConversation() }, modifier = Modifier.testTag("chat_new_button")) {
                    Icon(Icons.Default.AddComment, contentDescription = "New Chat")
                }
            }
        )

        // Language quick pills
        LazyRow(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(listOf("Auto-Detect", "English", "Bengali", "Hindi")) { lang ->
                FilterChip(
                    selected = settings.defaultResponseLanguage == lang,
                    onClick = { viewModel.updateResponseLanguage(lang) },
                    label = { Text(lang) }
                )
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 12.dp)
        ) {
            if (messages.isEmpty() && chatState is ChatUiState.Idle) {
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth().padding(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Hello, I'm ${settings.assistantName}.", style = MaterialTheme.typography.titleLarge)
                            Text(
                                "Ask anything in English, বাংলা (Bengali), or हिन्दी (Hindi): coding, translations, math reasoning, live research, summaries, or device tasks.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AssistChip(onClick = { viewModel.sendChatMessage("Introduce yourself as ARFIN and list your core abilities.") }, label = { Text("Who are you?") })
                                AssistChip(onClick = { viewModel.sendChatMessage("বাংলায় একটি সুন্দর অনুপ্রেরণামূলক কবিতা লেখো।") }, label = { Text("বাংলায় বলো") })
                            }
                        }
                    }
                }
            }

            items(messages, key = { it.id }) { msg ->
                ChatMessageBubble(
                    message = msg,
                    onSpeak = { viewModel.speakText(msg.content) }
                )
            }

            when (val st = chatState) {
                is ChatUiState.Loading -> item {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("${settings.assistantName} is thinking...", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                is ChatUiState.Streaming -> item {
                    ChatMessageBubble(
                        message = MessageEntity(
                            conversationId = 0,
                            role = "assistant",
                            content = st.text,
                            modelName = settings.selectedModel
                        ),
                        onSpeak = {}
                    )
                }
                is ChatUiState.Error -> item {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Error: ${st.message}",
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
                ChatUiState.Idle -> {}
            }
        }

        // Composer
        Surface(tonalElevation = 6.dp, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = {
                        if (voiceState == VoiceState.LISTENING) viewModel.stopVoiceInteraction()
                        else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                            viewModel.startVoiceInteraction()
                        } else {
                            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .testTag("chat_mic_button")
                ) {
                    Icon(
                        if (voiceState == VoiceState.LISTENING) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = "Voice Input",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }

                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("Message ${settings.assistantName}...") },
                    maxLines = 4,
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.weight(1f).testTag("chat_input_field")
                )

                IconButton(
                    onClick = {
                        if (input.isNotBlank()) {
                            val prompt = input
                            input = ""
                            viewModel.sendChatMessage(prompt)
                        }
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .testTag("chat_send_button")
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send",
                        tint = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
        }
    }

    if (showHistorySheet) {
        ModalBottomSheet(onDismissRequest = { showHistorySheet = false }) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Conversation History", style = MaterialTheme.typography.titleLarge)
                if (conversations.isEmpty()) {
                    Text("No saved conversations yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    conversations.forEach { conv ->
                        ConversationSummaryCard(
                            conversation = conv,
                            onOpen = {
                                viewModel.selectConversation(conv.id)
                                showHistorySheet = false
                            },
                            onDelete = { viewModel.deleteConversation(conv.id) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun ChatMessageBubble(
    message: MessageEntity,
    onSpeak: () -> Unit
) {
    val isUser = message.role == "user"
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isUser) 18.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 18.dp
            ),
            color = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
            modifier = Modifier.widthIn(max = 330.dp)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyLarge
                )
                if (message.citations.isNotBlank()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                    Text(
                        text = "Sources:\n${message.citations}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (!isUser) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = message.modelName.ifBlank { "ARFIN" },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        IconButton(onClick = onSpeak, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.VolumeUp, contentDescription = "Read aloud", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArfinVoiceScreen(
    viewModel: ArfinMainViewModel,
    onNavigate: (String) -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val voiceState by viewModel.voiceState.collectAsStateWithLifecycle()
    val rmsLevel by viewModel.voiceRmsLevel.collectAsStateWithLifecycle()
    val partial by viewModel.partialTranscript.collectAsStateWithLifecycle()
    val voiceBanner by viewModel.voiceBannerMessage.collectAsStateWithLifecycle()
    val messages by viewModel.activeMessages.collectAsStateWithLifecycle()
    val isServiceRunning by viewModel.isVoiceServiceRunning.collectAsStateWithLifecycle()
    val activeClonedVoice by viewModel.activeClonedVoice.collectAsStateWithLifecycle()
    val activeSpeechLabel by viewModel.activeSpeechEngineLabel.collectAsStateWithLifecycle()

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.startVoiceInteraction()
    }

    val startOrToggle = {
        if (voiceState == VoiceState.LISTENING || voiceState == VoiceState.SPEAKING) {
            viewModel.stopVoiceInteraction()
        } else {
            val ok = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (ok) viewModel.startVoiceInteraction()
            else micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TopAppBar(
            title = {
                Column {
                    Text("${settings.assistantName} Live Voice", style = MaterialTheme.typography.titleLarge)
                    Text(
                        activeSpeechLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            },
            navigationIcon = {
                IconButton(onClick = onBack, modifier = Modifier.testTag("voice_back_button")) {
                    Icon(Icons.Default.ArrowBackIosNew, contentDescription = "Back")
                }
            },
            actions = {
                IconButton(
                    onClick = { onNavigate("voice_clone") },
                    modifier = Modifier.testTag("voice_open_clone_button")
                ) {
                    Icon(Icons.Default.Tune, contentDescription = "Voice Clone Settings")
                }
                IconButton(
                    onClick = { viewModel.previewVoice() },
                    modifier = Modifier.testTag("voice_preview_button")
                ) {
                    Icon(Icons.Default.RecordVoiceOver, contentDescription = "Voice Preview")
                }
            }
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Language & Active Voice Clone Bar
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("en-US" to "English", "bn-BD" to "বাংলা", "hi-IN" to "हिन्दी").forEach { (tag, label) ->
                        FilterChip(
                            selected = settings.voiceLanguage == tag,
                            onClick = { viewModel.updateVoiceLanguage(tag) },
                            label = { Text(label) }
                        )
                    }
                }
                AssistChip(
                    onClick = { onNavigate("voice_clone") },
                    label = {
                        Text(
                            if (settings.clonedVoiceEnabled && activeClonedVoice != null) {
                                "Cloned Voice: ${activeClonedVoice?.name} (${activeClonedVoice?.engineType})"
                            } else {
                                "Neural Voice: ${settings.geminiVoiceName} • Tap to Clone Voice"
                            }
                        )
                    },
                    leadingIcon = { Icon(Icons.Default.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("voice_live_clone_chip")
                )
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                ArfinAnimatedOrb(
                    voiceState = voiceState,
                    rmsLevel = rmsLevel,
                    avatarStyle = settings.avatarStyle,
                    animationsEnabled = settings.orbAnimationsEnabled,
                    size = 224.dp,
                    onClick = startOrToggle
                )
                Spacer(modifier = Modifier.height(14.dp))
                VoiceWaveformBars(voiceState = voiceState, rmsLevel = rmsLevel)
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = when {
                        partial.isNotBlank() -> "\"$partial\""
                        voiceState == VoiceState.LISTENING -> "Listening... (Say \"${settings.sleepCommand}\" to sleep)"
                        voiceState == VoiceState.PROCESSING -> "Thinking & synthesizing neural speech..."
                        voiceState == VoiceState.SPEAKING -> "Speaking... Tap Orb to interrupt"
                        voiceState == VoiceState.SLEEPING -> "Sleeping • Tap Orb or say \"${settings.wakeWord}\""
                        else -> voiceBanner ?: "Ready for Maya-style real-time two-way voice"
                    },
                    style = MaterialTheme.typography.titleMedium
                )
            }

            // Last assistant reply snippet
            messages.lastOrNull { it.role == "assistant" }?.let { last ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = last.content,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            // Bottom Voice Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = startOrToggle,
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp).testTag("voice_main_mic_button")
                ) {
                    Icon(
                        if (voiceState == VoiceState.LISTENING) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = null
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        when (voiceState) {
                            VoiceState.LISTENING -> "Stop"
                            VoiceState.SPEAKING -> "Interrupt"
                            else -> "Talk"
                        }
                    )
                }
                OutlinedButton(
                    onClick = {
                        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        if (!isServiceRunning && !hasMic) {
                            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        } else {
                            viewModel.toggleBackgroundVoiceService(!isServiceRunning)
                        }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp).testTag("voice_standby_toggle_button")
                ) {
                    Icon(Icons.Default.Hearing, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isServiceRunning) "Standby ON" else "Standby OFF")
                }
            }
        }
    }
}
