package com.alam.hermeshybrid

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alam.hermeshybrid.engine.DownloadState
import com.alam.hermeshybrid.engine.HybridAgentRouter
import com.alam.hermeshybrid.engine.LocalLlmEngine
import com.alam.hermeshybrid.engine.ModelDownloader
import com.alam.hermeshybrid.engine.NetworkMonitor
import com.alam.hermeshybrid.engine.RoutingMode
import com.alam.hermeshybrid.memory.MemoryEntity
import com.alam.hermeshybrid.memory.MemoryManager
import com.alam.hermeshybrid.plugins.LocalNotesPlugin
import com.alam.hermeshybrid.plugins.PluginRegistry
import com.alam.hermeshybrid.plugins.WebSearchPlugin
import com.alam.hermeshybrid.skills.Skill
import com.alam.hermeshybrid.skills.SkillManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// Hermes Dark Palette
private val BgDark = Color(0xFF0B0E14)
private val SurfaceDark = Color(0xFF151922)
private val CardDark = Color(0xFF1C2230)
private val BorderDark = Color(0xFF2A3244)
private val AccentViolet = Color(0xFF8B5CF6)
private val AccentCyan = Color(0xFF38BDF8)
private val OnlineGreen = Color(0xFF10B981)
private val OfflineAmber = Color(0xFFF59E0B)
private val ErrorRed = Color(0xFFEF4444)
private val TextPrimary = Color(0xFFF3F4F6)
private val TextSecondary = Color(0xFF9CA3AF)

private val HermesDarkColors = darkColorScheme(
    primary = AccentViolet,
    secondary = AccentCyan,
    background = BgDark,
    surface = SurfaceDark,
    onPrimary = Color.White,
    onBackground = TextPrimary,
    onSurface = TextPrimary
)

data class ChatMessage(
    val sender: String,
    val text: String,
    val badge: String? = null
)

enum class AppTab(val label: String) {
    CHAT("Chat"),
    MEMORY("Memory"),
    SKILLS("Skills"),
    SETUP("Setup")
}

class MainActivity : ComponentActivity() {
    private lateinit var localLlm: LocalLlmEngine
    private lateinit var modelDownloader: ModelDownloader
    private lateinit var router: HybridAgentRouter
    private lateinit var memoryManager: MemoryManager
    private lateinit var skillManager: SkillManager
    private lateinit var networkMonitor: NetworkMonitor
    private lateinit var registry: PluginRegistry

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        memoryManager = MemoryManager(this)
        skillManager = SkillManager(this)
        networkMonitor = NetworkMonitor(this)
        localLlm = LocalLlmEngine(this)
        modelDownloader = ModelDownloader()

        registry = PluginRegistry().apply {
            register(WebSearchPlugin())
            register(LocalNotesPlugin(memoryManager))
        }

        router = HybridAgentRouter(
            networkMonitor = networkMonitor,
            localLlm = localLlm,
            memoryManager = memoryManager,
            skillManager = skillManager,
            plugins = registry
        )

        setContent {
            MaterialTheme(colorScheme = HermesDarkColors) {
                HermesAppRoot(
                    localLlm = localLlm,
                    modelDownloader = modelDownloader,
                    router = router,
                    memoryManager = memoryManager,
                    skillManager = skillManager,
                    networkMonitor = networkMonitor,
                    registry = registry
                )
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        modelDownloader.cancel()
        localLlm.close()
    }
}

@Composable
fun HermesAppRoot(
    localLlm: LocalLlmEngine,
    modelDownloader: ModelDownloader,
    router: HybridAgentRouter,
    memoryManager: MemoryManager,
    skillManager: SkillManager,
    networkMonitor: NetworkMonitor,
    registry: PluginRegistry
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var currentTab by remember { mutableStateOf(AppTab.CHAT) }
    var routingMode by remember { mutableStateOf(RoutingMode.AUTO) }
    var isOnline by remember { mutableStateOf(networkMonitor.isOnline()) }
    var modelStatus by remember { mutableStateOf("Checking model...") }
    var isModelLoaded by remember { mutableStateOf(false) }
    val downloadState by modelDownloader.state.collectAsState()

    val messages = remember {
        mutableStateListOf(
            ChatMessage(
                sender = "Hermes",
                text = "Namaste Alam! Main Hermes Hybrid hoon.\n• Internet ON: Live Web Search + Local AI\n• Internet OFF: Pure Offline Gemma 4 E4B\n• Setup tab se aap Gemma 4 E4B model seedhe app ke andar download kar sakte hain.",
                badge = "System Ready"
            )
        )
    }

    val modelPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                modelStatus = "Importing model..."
                val imported = withContext(Dispatchers.IO) {
                    copyUriToModelsDir(context, uri, localLlm.defaultModelDir())
                }
                if (imported != null) {
                    modelStatus = "Loading ${imported.name}..."
                    val res = localLlm.loadModel(imported.absolutePath)
                    isModelLoaded = res.isSuccess
                    modelStatus = if (res.isSuccess) {
                        "Ready: ${imported.name}"
                    } else {
                        "Load error: ${res.exceptionOrNull()?.message}"
                    }
                } else {
                    modelStatus = "Import failed"
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        isOnline = networkMonitor.isOnline()
        val modelFile = localLlm.findAvailableModel()
        if (modelFile != null) {
            modelStatus = "Loading ${modelFile.name}..."
            val res = localLlm.loadModel(modelFile.absolutePath)
            isModelLoaded = res.isSuccess
            modelStatus = if (res.isSuccess) "Ready: ${modelFile.name}" else "Load failed"
        } else {
            isModelLoaded = false
            modelStatus = "No model (Download in Setup)"
        }
    }

    Scaffold(
        containerColor = BgDark,
        modifier = Modifier.fillMaxSize(),
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SurfaceDark)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(BgDark)
                                .border(1.dp, AccentViolet, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_launcher_foreground),
                                contentDescription = "Hermes Logo",
                                modifier = Modifier.size(34.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text("Hermes Hybrid", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                            Text(
                                modelStatus,
                                color = if (isModelLoaded) OnlineGreen else OfflineAmber,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (isOnline) OnlineGreen.copy(alpha = 0.15f) else OfflineAmber.copy(alpha = 0.15f))
                            .border(1.dp, if (isOnline) OnlineGreen else OfflineAmber, RoundedCornerShape(50))
                            .clickable { isOnline = networkMonitor.isOnline() }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            if (isOnline) "● Online" else "● Offline",
                            color = if (isOnline) OnlineGreen else OfflineAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        },
        bottomBar = {
            NavigationBar(
                containerColor = SurfaceDark,
                tonalElevation = 0.dp,
                modifier = Modifier.navigationBarsPadding()
            ) {
                AppTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { currentTab = tab },
                        icon = {
                            val labelChar = when (tab) {
                                AppTab.CHAT -> "💬"
                                AppTab.MEMORY -> "🧠"
                                AppTab.SKILLS -> "⚡"
                                AppTab.SETUP -> "⚙️"
                            }
                            Text(labelChar, fontSize = 16.sp)
                        },
                        label = { Text(tab.label, fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AccentCyan,
                            selectedTextColor = AccentCyan,
                            indicatorColor = AccentViolet.copy(alpha = 0.25f),
                            unselectedTextColor = TextSecondary
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (currentTab) {
                AppTab.CHAT -> ChatTab(
                    messages = messages,
                    routingMode = routingMode,
                    onRoutingChange = { routingMode = it },
                    onSend = { query ->
                        isOnline = networkMonitor.isOnline()
                        router.handleMessage(query, routingMode)
                    }
                )
                AppTab.MEMORY -> MemoryTab(memoryManager = memoryManager)
                AppTab.SKILLS -> SkillsTab(skillManager = skillManager)
                AppTab.SETUP -> SetupTab(
                    modelStatus = modelStatus,
                    isOnline = isOnline,
                    downloadState = downloadState,
                    plugins = registry.listAvailable(isOnline = true),
                    onDownloadModel = { url, fileName, token ->
                        scope.launch {
                            val res = modelDownloader.downloadModel(
                                url = url,
                                destDir = localLlm.defaultModelDir(),
                                fileName = fileName,
                                bearerToken = token
                            )
                            res.onSuccess { downloadedFile ->
                                modelStatus = "Loading ${downloadedFile.name}..."
                                val loadRes = localLlm.loadModel(downloadedFile.absolutePath)
                                isModelLoaded = loadRes.isSuccess
                                modelStatus = if (loadRes.isSuccess) {
                                    "Ready: ${downloadedFile.name}"
                                } else {
                                    "Load error: ${loadRes.exceptionOrNull()?.message}"
                                }
                            }
                        }
                    },
                    onCancelDownload = { modelDownloader.cancel() },
                    onImportModel = { modelPicker.launch(arrayOf("*/*")) }
                )
            }
        }
    }
}

@Composable
private fun ChatTab(
    messages: MutableList<ChatMessage>,
    routingMode: RoutingMode,
    onRoutingChange: (RoutingMode) -> Unit,
    onSend: suspend (String) -> com.alam.hermeshybrid.engine.AgentResponse
) {
    val scope = rememberCoroutineScope()
    var inputText by remember { mutableStateOf("") }
    var isThinking by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .padding(horizontal = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            RoutingMode.entries.forEach { mode ->
                val selected = routingMode == mode
                FilterChip(
                    selected = selected,
                    onClick = { onRoutingChange(mode) },
                    label = {
                        Text(
                            when (mode) {
                                RoutingMode.AUTO -> "⚡ Auto"
                                RoutingMode.FORCE_ONLINE -> "🌐 Online"
                                RoutingMode.FORCE_OFFLINE -> "📴 Offline"
                            },
                            fontSize = 12.sp
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = AccentViolet.copy(alpha = 0.25f),
                        selectedLabelColor = AccentCyan,
                        labelColor = TextSecondary
                    )
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 6.dp)
        ) {
            items(messages) { msg ->
                val isUser = msg.sender == "Alam"
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
                ) {
                    Box(
                        modifier = Modifier
                            .widthIn(max = 310.dp)
                            .clip(
                                RoundedCornerShape(
                                    topStart = 16.dp,
                                    topEnd = 16.dp,
                                    bottomStart = if (isUser) 16.dp else 4.dp,
                                    bottomEnd = if (isUser) 4.dp else 16.dp
                                )
                            )
                            .background(if (isUser) AccentViolet.copy(alpha = 0.28f) else CardDark)
                            .border(
                                1.dp,
                                if (isUser) AccentViolet.copy(alpha = 0.6f) else BorderDark,
                                RoundedCornerShape(
                                    topStart = 16.dp,
                                    topEnd = 16.dp,
                                    bottomStart = if (isUser) 16.dp else 4.dp,
                                    bottomEnd = if (isUser) 4.dp else 16.dp
                                )
                            )
                            .padding(12.dp)
                    ) {
                        Column {
                            if (msg.badge != null) {
                                Text(
                                    msg.badge,
                                    fontSize = 10.sp,
                                    color = AccentCyan,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(bottom = 4.dp)
                                )
                            }
                            Text(msg.text, color = TextPrimary, fontSize = 14.sp, lineHeight = 20.sp)
                        }
                    }
                }
            }
        }

        if (isThinking) {
            LinearProgressIndicator(
                color = AccentCyan,
                trackColor = CardDark,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            )
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(vertical = 4.dp)
        ) {
            val quickChips = listOf("Latest AI news", "/remember ", "Mera memory dikhao")
            items(quickChips) { chip ->
                AssistChip(
                    onClick = { inputText = chip },
                    label = { Text(chip, fontSize = 11.sp, color = TextSecondary) },
                    colors = AssistChipDefaults.assistChipColors(containerColor = SurfaceDark)
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Poocho ya /remember likho...", color = TextSecondary, fontSize = 13.sp) },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentCyan,
                    unfocusedBorderColor = BorderDark,
                    focusedContainerColor = SurfaceDark,
                    unfocusedContainerColor = SurfaceDark,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                )
            )
            Spacer(modifier = Modifier.width(8.dp))
            FilledIconButton(
                enabled = !isThinking && inputText.isNotBlank(),
                onClick = {
                    val query = inputText.trim()
                    inputText = ""
                    messages.add(ChatMessage("Alam", query))
                    isThinking = true
                    scope.launch {
                        val response = onSend(query)
                        messages.add(ChatMessage("Hermes", response.text, response.modeLabel))
                        isThinking = false
                    }
                },
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = AccentViolet)
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send", tint = Color.White)
            }
        }
    }
}

@Composable
private fun MemoryTab(memoryManager: MemoryManager) {
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<MemoryEntity>>(emptyList()) }
    var newKey by remember { mutableStateOf("") }
    var newContent by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        items = memoryManager.getAllRecent()
    }

    Column(modifier = Modifier.fillMaxSize().padding(14.dp)) {
        Text("Local Memory (SQLite + Markdown)", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = TextPrimary)
        Spacer(modifier = Modifier.height(8.dp))

        Card(colors = CardDefaults.cardColors(containerColor = CardDark), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = newKey,
                    onValueChange = { newKey = it },
                    label = { Text("Topic / Key") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = newContent,
                    onValueChange = { newContent = it },
                    label = { Text("Fact ya Note") },
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        if (newKey.isNotBlank() && newContent.isNotBlank()) {
                            scope.launch {
                                memoryManager.saveFact(newKey.trim(), newContent.trim())
                                newKey = ""
                                newContent = ""
                                items = memoryManager.getAllRecent()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentViolet)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Save Memory")
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { it.id }) { mem ->
                Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(mem.key, color = AccentCyan, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(mem.content, color = TextPrimary, fontSize = 13.sp)
                        }
                        IconButton(onClick = {
                            scope.launch {
                                memoryManager.deleteMemory(mem.id)
                                items = memoryManager.getAllRecent()
                            }
                        }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = TextSecondary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SkillsTab(skillManager: SkillManager) {
    var skills by remember { mutableStateOf(skillManager.listSkills()) }
    var skillName by remember { mutableStateOf("") }
    var skillBody by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize().padding(14.dp)) {
        Text("Agent Skills (.md)", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = TextPrimary)
        Spacer(modifier = Modifier.height(8.dp))

        Card(colors = CardDefaults.cardColors(containerColor = CardDark), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = skillName,
                    onValueChange = { skillName = it },
                    label = { Text("Skill Name (e.g. coding_rules)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = skillBody,
                    onValueChange = { skillBody = it },
                    label = { Text("Markdown Instructions") },
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        if (skillName.isNotBlank() && skillBody.isNotBlank()) {
                            skillManager.saveSkill(skillName.trim(), skillBody.trim())
                            skillName = ""
                            skillBody = ""
                            skills = skillManager.listSkills()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentViolet)
                ) {
                    Text("Save Skill")
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(skills) { skill: Skill ->
                Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("${skill.name}.md", color = AccentCyan, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(skill.instructions, color = TextSecondary, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupTab(
    modelStatus: String,
    isOnline: Boolean,
    downloadState: DownloadState,
    plugins: List<com.alam.hermeshybrid.plugins.Plugin>,
    onDownloadModel: (url: String, fileName: String, token: String) -> Unit,
    onCancelDownload: () -> Unit,
    onImportModel: () -> Unit
) {
    val defaultTaskUrl = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it-web.task"
    val defaultLitertUrl = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm"

    var modelUrl by remember { mutableStateOf(defaultTaskUrl) }
    var hfToken by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Model Download & Plugins", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = TextPrimary)

        Card(colors = CardDefaults.cardColors(containerColor = CardDark), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Settings, contentDescription = null, tint = AccentCyan)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Offline Model (Gemma 4 E4B)", fontWeight = FontWeight.SemiBold, color = TextPrimary)
                }
                Text("Status: $modelStatus", color = TextSecondary, fontSize = 12.sp)

                // Preset Chips
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = modelUrl == defaultTaskUrl,
                        onClick = { modelUrl = defaultTaskUrl },
                        label = { Text("Gemma 4 E4B (.task ~2.8GB)", fontSize = 11.sp) }
                    )
                    FilterChip(
                        selected = modelUrl == defaultLitertUrl,
                        onClick = { modelUrl = defaultLitertUrl },
                        label = { Text("LiteRT (.litertlm ~3.3GB)", fontSize = 11.sp) }
                    )
                }

                OutlinedTextField(
                    value = modelUrl,
                    onValueChange = { modelUrl = it },
                    label = { Text("Model Download URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = hfToken,
                    onValueChange = { hfToken = it },
                    label = { Text("HF Token (Optional, gated models ke liye)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (downloadState.isDownloading) {
                    LinearProgressIndicator(
                        progress = { downloadState.progressPercent / 100f },
                        color = AccentCyan,
                        trackColor = SurfaceDark,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(downloadState.statusText, color = AccentCyan, fontSize = 12.sp)
                    OutlinedButton(
                        onClick = onCancelDownload,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Cancel Download", color = ErrorRed)
                    }
                } else {
                    Button(
                        enabled = isOnline && modelUrl.isNotBlank(),
                        onClick = {
                            val fileName = modelUrl.substringAfterLast('/').substringBefore('?')
                                .ifBlank { "gemma-4-e4b.task" }
                            onDownloadModel(modelUrl, fileName, hfToken)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentViolet),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (isOnline) "Download Model in App" else "Internet ON karein download ke liye")
                    }
                }

                if (downloadState.error != null) {
                    Text(downloadState.error, color = ErrorRed, fontSize = 12.sp)
                } else if (!downloadState.isDownloading && downloadState.statusText.isNotBlank()) {
                    Text(downloadState.statusText, color = OnlineGreen, fontSize = 12.sp)
                }

                HorizontalDivider(color = BorderDark, modifier = Modifier.padding(vertical = 4.dp))

                OutlinedButton(
                    onClick = onImportModel,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Ya Phone Storage se Import karein (.task / .litertlm)", color = AccentCyan, fontSize = 12.sp)
                }
            }
        }

        Text("Active Plugins", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = TextPrimary)
        plugins.forEach { plugin ->
            val enabled = !plugin.requiresNetwork || isOnline
            Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(12.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Build, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(plugin.name, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(plugin.description, color = TextSecondary, fontSize = 11.sp)
                        }
                    }
                    Text(
                        if (enabled) "Active" else "Offline",
                        color = if (enabled) OnlineGreen else OfflineAmber,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

private fun copyUriToModelsDir(context: android.content.Context, uri: Uri, modelsDir: File): File? {
    return runCatching {
        var fileName = "gemma_model.task"
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (cursor.moveToFirst() && nameIdx >= 0) {
                fileName = cursor.getString(nameIdx)
            }
        }
        val destFile = File(modelsDir, fileName)
        context.contentResolver.openInputStream(uri)?.use { input ->
            destFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        destFile
    }.getOrNull()
}
