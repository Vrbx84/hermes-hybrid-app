package com.alam.hermeshybrid

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alam.hermeshybrid.engine.AppUpdateState
import com.alam.hermeshybrid.engine.AppUpdater
import com.alam.hermeshybrid.engine.DownloadState
import com.alam.hermeshybrid.engine.HybridAgentRouter
import com.alam.hermeshybrid.engine.LocalLlmEngine
import com.alam.hermeshybrid.engine.ModelDownloader
import com.alam.hermeshybrid.engine.NetworkMonitor
import com.alam.hermeshybrid.engine.RoutingMode
import com.alam.hermeshybrid.memory.ChatHistoryManager
import com.alam.hermeshybrid.memory.ChatSession
import com.alam.hermeshybrid.memory.MemoryEntity
import com.alam.hermeshybrid.memory.MemoryManager
import com.alam.hermeshybrid.memory.StoredChatMessage
import com.alam.hermeshybrid.plugins.LocalNotesPlugin
import com.alam.hermeshybrid.plugins.PluginRegistry
import com.alam.hermeshybrid.plugins.SourceLink
import com.alam.hermeshybrid.plugins.WebSearchPlugin
import com.alam.hermeshybrid.skills.Skill
import com.alam.hermeshybrid.skills.SkillManager
import com.alam.hermeshybrid.wiki.WikiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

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
    val badge: String? = null,
    val sources: List<SourceLink> = emptyList()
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
    private lateinit var appUpdater: AppUpdater
    private lateinit var router: HybridAgentRouter
    private lateinit var memoryManager: MemoryManager
    private lateinit var chatHistory: ChatHistoryManager
    private lateinit var skillManager: SkillManager
    private lateinit var wikiManager: WikiManager
    private lateinit var networkMonitor: NetworkMonitor
    private lateinit var registry: PluginRegistry

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        memoryManager = MemoryManager(this)
        chatHistory = ChatHistoryManager(this)
        skillManager = SkillManager(this)
        wikiManager = WikiManager(this)
        networkMonitor = NetworkMonitor(this)
        localLlm = LocalLlmEngine(this)
        modelDownloader = ModelDownloader()
        appUpdater = AppUpdater(this)

        registry = PluginRegistry().apply {
            register(WebSearchPlugin())
            register(LocalNotesPlugin(memoryManager))
        }

        router = HybridAgentRouter(
            networkMonitor = networkMonitor,
            localLlm = localLlm,
            memoryManager = memoryManager,
            skillManager = skillManager,
            wikiManager = wikiManager,
            plugins = registry
        )

        setContent {
            MaterialTheme(colorScheme = HermesDarkColors) {
                HermesAppRoot(
                    localLlm = localLlm,
                    modelDownloader = modelDownloader,
                    appUpdater = appUpdater,
                    router = router,
                    memoryManager = memoryManager,
                    chatHistory = chatHistory,
                    skillManager = skillManager,
                    wikiManager = wikiManager,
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
    appUpdater: AppUpdater,
    router: HybridAgentRouter,
    memoryManager: MemoryManager,
    chatHistory: ChatHistoryManager,
    skillManager: SkillManager,
    wikiManager: WikiManager,
    networkMonitor: NetworkMonitor,
    registry: PluginRegistry
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val isKeyboardOpen = WindowInsets.ime.getBottom(density) > 0

    var currentTab by remember { mutableStateOf(AppTab.CHAT) }
    var routingMode by remember { mutableStateOf(RoutingMode.AUTO) }
    var isOnline by remember { mutableStateOf(networkMonitor.isOnline()) }
    var lastReplyWasOnline by remember { mutableStateOf<Boolean?>(null) }
    var shortModelStatus by remember { mutableStateOf("Checking model...") }
    var detailedModelError by remember { mutableStateOf<String?>(null) }
    var isModelLoaded by remember { mutableStateOf(false) }
    var useGpu by remember { mutableStateOf(false) }
    var downloadedModels by remember { mutableStateOf(localLlm.listDownloadedModels()) }
    var wikiStatus by remember { mutableStateOf("${wikiManager.cachedFileCount()} wiki notes cached (${wikiManager.getLocalFolderName()})") }
    var isSyncingWiki by remember { mutableStateOf(false) }
    val downloadState by modelDownloader.state.collectAsState()
    val updateState by appUpdater.state.collectAsState()

    val initialSessions = remember { chatHistory.listSessions() }
    val latestSession = remember { initialSessions.firstOrNull() }
    var savedSessions by remember { mutableStateOf(initialSessions) }
    var activeSessionId by remember { mutableStateOf(latestSession?.id ?: UUID.randomUUID().toString()) }
    var showHistoryDialog by remember { mutableStateOf(false) }

    val userPrefs = remember { context.getSharedPreferences("hermes_user_prefs", Context.MODE_PRIVATE) }
    var userName by remember { mutableStateOf(userPrefs.getString("user_name", "") ?: "") }
    var preferredLanguage by remember { mutableStateOf(userPrefs.getString("reply_lang", "Auto") ?: "Auto") }
    LaunchedEffect(userName, preferredLanguage) {
        localLlm.userName = userName
        localLlm.preferredLanguage = preferredLanguage
    }

    val welcomeText = remember(userName) {
        val greet = if (userName.isNotBlank()) "Hi ${userName.trim()}!" else "Hi!"
        "$greet I'm Hermes Hybrid AI.\n• Online: Live Web Search + Local AI\n• Offline: Private on-device Gemma 4 E4B\n• Go to Setup to download or load a model."
    }

    val messages = remember {
        mutableStateListOf<ChatMessage>().apply {
            if (latestSession != null && latestSession.messages.isNotEmpty()) {
                addAll(latestSession.messages.map { ChatMessage(it.sender, it.text, it.badge, it.sources) })
            } else {
                add(
                    ChatMessage(
                        sender = "Hermes",
                        text = welcomeText,
                        badge = "System Ready"
                    )
                )
            }
        }
    }

    fun buildTurnsFromMessages(msgs: List<ChatMessage>): List<Pair<String, String>> {
        val pairs = mutableListOf<Pair<String, String>>()
        var pendingUser: String? = null
        for (m in msgs) {
            if (m.sender == "You" || m.sender == "Alam") {
                pendingUser = m.text
            } else if (m.sender == "Hermes" && pendingUser != null && m.text.isNotBlank() && m.text != "...") {
                pairs.add(pendingUser to m.text)
                pendingUser = null
            }
        }
        return pairs
    }

    fun persistCurrentChat() {
        val hasUserMsg = messages.any { (it.sender == "You" || it.sender == "Alam") && it.text.isNotBlank() }
        if (!hasUserMsg) return
        val stored = messages
            .filter { it.text.isNotBlank() && it.text != "..." }
            .map { StoredChatMessage(it.sender, it.text, it.badge, it.sources) }
        if (stored.isEmpty()) return
        val session = ChatSession(
            id = activeSessionId,
            title = chatHistory.makeTitle(stored),
            updatedAt = System.currentTimeMillis(),
            messages = stored
        )
        chatHistory.saveSession(session)
        savedSessions = chatHistory.listSessions()
    }

    fun refreshAndLoad(targetFile: File?) {
        downloadedModels = localLlm.listDownloadedModels()
        if (targetFile == null) {
            isModelLoaded = false
            shortModelStatus = "No model (Download in Setup)"
            detailedModelError = null
            return
        }
        scope.launch {
            shortModelStatus = "Loading ${targetFile.name}..."
            detailedModelError = null
            val res = localLlm.loadModel(targetFile.absolutePath, useGpu = useGpu)
            isModelLoaded = res.isSuccess
            if (res.isSuccess) {
                shortModelStatus = "Ready (${localLlm.activeBackendName}): ${targetFile.name}"
                detailedModelError = null
            } else {
                shortModelStatus = "Load failed (check Setup)"
                detailedModelError = res.exceptionOrNull()?.message ?: "Unknown engine error"
            }
        }
    }

    val wikiFolderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            wikiManager.saveLocalFolderUri(treeUri)
            scope.launch {
                isSyncingWiki = true
                wikiStatus = "Syncing local wiki folder..."
                val res = wikiManager.syncFromLocalFolder(treeUri)
                wikiStatus = res.fold(
                    onSuccess = { count -> "Synced $count wiki notes (${wikiManager.getLocalFolderName()})" },
                    onFailure = { err -> "Folder sync error: ${err.message}" }
                )
                isSyncingWiki = false
            }
        }
    }

    val modelPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                shortModelStatus = "Importing model..."
                val imported = withContext(Dispatchers.IO) {
                    copyUriToModelsDir(context, uri, localLlm.defaultModelDir())
                }
                if (imported != null) {
                    refreshAndLoad(imported)
                } else {
                    shortModelStatus = "Import failed"
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        router.restoreHistory(buildTurnsFromMessages(messages))
        isOnline = networkMonitor.isOnline()
        refreshAndLoad(localLlm.findAvailableModel())
        if (isOnline) {
            appUpdater.checkForUpdate()
        }
    }

    Scaffold(
        containerColor = BgDark,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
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
                                shortModelStatus,
                                color = if (isModelLoaded) OnlineGreen else OfflineAmber,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    val willReplyOnline = isOnline && routingMode != RoutingMode.FORCE_OFFLINE
                    val cornerIsOnline = lastReplyWasOnline ?: willReplyOnline
                    val cornerText = when {
                        lastReplyWasOnline == true -> "🌐 Online Reply"
                        lastReplyWasOnline == false -> "📴 Offline Reply"
                        willReplyOnline -> "● Online Mode"
                        else -> "● Offline Mode"
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(CardDark)
                                .border(1.dp, BorderDark, RoundedCornerShape(50))
                                .clickable {
                                    savedSessions = chatHistory.listSessions()
                                    showHistoryDialog = true
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text("🕒 ${savedSessions.size}", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }

                        IconButton(
                            onClick = {
                                persistCurrentChat()
                                activeSessionId = UUID.randomUUID().toString()
                                router.clearHistory()
                                messages.clear()
                                messages.add(
                                    ChatMessage(
                                        sender = "Hermes",
                                        text = "Started a new chat! How can I help you today?",
                                        badge = "New Chat"
                                    )
                                )
                                lastReplyWasOnline = null
                                currentTab = AppTab.CHAT
                            },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "New Chat", tint = AccentCyan, modifier = Modifier.size(18.dp))
                        }

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (cornerIsOnline) OnlineGreen.copy(alpha = 0.15f) else OfflineAmber.copy(alpha = 0.15f))
                                .border(1.dp, if (cornerIsOnline) OnlineGreen else OfflineAmber, RoundedCornerShape(50))
                                .clickable { isOnline = networkMonitor.isOnline() }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                cornerText,
                                color = if (cornerIsOnline) OnlineGreen else OfflineAmber,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                // In-app Update Notification Banner
                val avail = updateState.availableUpdate
                if (avail != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(AccentViolet.copy(alpha = 0.22f))
                            .border(1.dp, AccentViolet, RoundedCornerShape(10.dp))
                            .clickable(enabled = !updateState.downloading) {
                                scope.launch { appUpdater.downloadAndInstall(avail) }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (updateState.downloading) {
                                updateState.statusText
                            } else {
                                "🚀 Naya Update v${avail.latestVersion} available hai — Tap to Update"
                            },
                            color = AccentCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        },
        bottomBar = {
            if (!isKeyboardOpen) {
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
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
                .clipToBounds()
        ) {
            when (currentTab) {
                AppTab.CHAT -> ChatTab(
                    messages = messages,
                    routingMode = routingMode,
                    onRoutingChange = { mode ->
                        routingMode = mode
                        lastReplyWasOnline = null
                    },
                    onStopGeneration = { localLlm.stopGeneration() },
                    onPersistChat = { persistCurrentChat() },
                    onSend = { query, onStatus, onPartial ->
                        isOnline = networkMonitor.isOnline()
                        val resp = router.handleMessage(
                            userMessage = query,
                            routingMode = routingMode,
                            onStatusUpdate = onStatus,
                            onPartialText = onPartial
                        )
                        lastReplyWasOnline = resp.usedOnlineSearch
                        resp
                    }
                )
                AppTab.MEMORY -> MemoryTab(memoryManager = memoryManager)
                AppTab.SKILLS -> SkillsTab(skillManager = skillManager)
                AppTab.SETUP -> SetupTab(
                    shortModelStatus = shortModelStatus,
                    detailedModelError = detailedModelError,
                    isOnline = isOnline,
                    useGpu = useGpu,
                    onToggleGpu = { gpu ->
                        useGpu = gpu
                        refreshAndLoad(localLlm.findAvailableModel())
                    },
                    downloadedModels = downloadedModels,
                    activeModelPath = localLlm.loadedModelPath,
                    onLoadModelFile = { file -> refreshAndLoad(file) },
                    onDeleteModelFile = { file ->
                        if (localLlm.loadedModelPath == file.absolutePath) {
                            localLlm.close()
                        }
                        file.delete()
                        refreshAndLoad(localLlm.findAvailableModel())
                    },
                    downloadState = downloadState,
                    wikiStatus = wikiStatus,
                    isSyncingWiki = isSyncingWiki,
                    initialGhRepo = wikiManager.getGitHubRepo(),
                    initialGhToken = wikiManager.getGitHubToken(),
                    userName = userName,
                    preferredLanguage = preferredLanguage,
                    onSavePreferences = { name, lang ->
                        userName = name.trim()
                        preferredLanguage = lang
                        userPrefs.edit()
                            .putString("user_name", userName)
                            .putString("reply_lang", preferredLanguage)
                            .apply()
                    },
                    onPickWikiFolder = { wikiFolderPicker.launch(null) },
                    onSyncGitHubWiki = { repo, token ->
                        wikiManager.saveGitHubConfig(repo, token)
                        scope.launch {
                            isSyncingWiki = true
                            wikiStatus = "Syncing $repo..."
                            val res = wikiManager.syncFromGitHub(repo, token)
                            wikiStatus = res.fold(
                                onSuccess = { count -> "Synced $count notes from $repo" },
                                onFailure = { err -> "GitHub sync error: ${err.message}" }
                            )
                            isSyncingWiki = false
                        }
                    },
                    currentVersion = appUpdater.currentVersionName(),
                    updateState = updateState,
                    onCheckUpdate = { scope.launch { appUpdater.checkForUpdate() } },
                    onInstallUpdate = { info -> scope.launch { appUpdater.downloadAndInstall(info) } },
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
                                refreshAndLoad(downloadedFile)
                            }
                        }
                    },
                    onCancelDownload = { modelDownloader.cancel() },
                    onImportModel = { modelPicker.launch(arrayOf("*/*")) }
                )
            }
        }
    }

    if (showHistoryDialog) {
        val fmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }
        AlertDialog(
            onDismissRequest = { showHistoryDialog = false },
            containerColor = SurfaceDark,
            titleContentColor = TextPrimary,
            textContentColor = TextPrimary,
            title = { Text("Chat History (${savedSessions.size})", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
            text = {
                if (savedSessions.isEmpty()) {
                    Text("Abhi koi purani chat save nahi hai.", color = TextSecondary, fontSize = 13.sp)
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(savedSessions, key = { it.id }) { session ->
                            val isCurrent = session.id == activeSessionId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isCurrent) AccentViolet.copy(alpha = 0.22f) else CardDark)
                                    .border(1.dp, if (isCurrent) AccentViolet else BorderDark, RoundedCornerShape(10.dp))
                                    .clickable {
                                        persistCurrentChat()
                                        activeSessionId = session.id
                                        messages.clear()
                                        messages.addAll(
                                            session.messages.map { ChatMessage(it.sender, it.text, it.badge, it.sources) }
                                        )
                                        router.restoreHistory(buildTurnsFromMessages(messages))
                                        lastReplyWasOnline = null
                                        currentTab = AppTab.CHAT
                                        showHistoryDialog = false
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        session.title,
                                        color = if (isCurrent) AccentCyan else TextPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "${fmt.format(Date(session.updatedAt))} • ${session.messages.size} msgs",
                                        color = TextSecondary,
                                        fontSize = 11.sp
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        chatHistory.deleteSession(session.id)
                                        savedSessions = chatHistory.listSessions()
                                        if (session.id == activeSessionId) {
                                            activeSessionId = UUID.randomUUID().toString()
                                            router.clearHistory()
                                            messages.clear()
                                            messages.add(
                                                ChatMessage(
                                                    sender = "Hermes",
                                                    text = "Started a new chat! How can I help you today?",
                                                    badge = "New Chat"
                                                )
                                            )
                                        }
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete chat", tint = TextSecondary, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showHistoryDialog = false }) {
                    Text("Close", color = AccentCyan)
                }
            }
        )
    }
}

@Composable
private fun ChatTab(
    messages: MutableList<ChatMessage>,
    routingMode: RoutingMode,
    onRoutingChange: (RoutingMode) -> Unit,
    onStopGeneration: () -> Unit,
    onPersistChat: () -> Unit,
    onSend: suspend (
        String,
        onStatus: (String) -> Unit,
        onPartial: (String) -> Unit
    ) -> com.alam.hermeshybrid.engine.AgentResponse
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val uriHandler = LocalUriHandler.current
    var inputText by remember { mutableStateOf("") }
    var isThinking by remember { mutableStateOf(false) }
    var liveStatusText by remember { mutableStateOf("") }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var speakingIndex by remember { mutableStateOf<Int?>(null) }

    val tts = remember {
        var instance: TextToSpeech? = null
        instance = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                instance?.language = Locale.getDefault()
            }
        }
        instance
    }
    DisposableEffect(Unit) {
        onDispose {
            tts.stop()
            tts.shutdown()
        }
    }

    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                inputText = if (inputText.isBlank()) spoken else "$inputText $spoken"
            }
        }
    }

    val lastMsgLength = messages.lastOrNull()?.text?.length ?: 0
    LaunchedEffect(messages.size, lastMsgLength) {
        if (messages.isNotEmpty()) {
            listState.scrollToItem(messages.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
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
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 6.dp)
        ) {
            items(messages.size) { index ->
                val msg = messages[index]
                val isUser = msg.sender == "You" || msg.sender == "Alam"
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
                ) {
                    Box(
                        modifier = Modifier
                            .then(
                                if (isUser) Modifier.widthIn(max = 300.dp)
                                else Modifier.fillMaxWidth()
                            )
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
                            if (msg.badge != null || !isUser) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        msg.badge ?: "",
                                        fontSize = 10.sp,
                                        color = AccentCyan,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    if (!isUser && msg.text.isNotBlank() && msg.text != "...") {
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Text(
                                                text = if (speakingIndex == index) "Stop" else "Listen",
                                                fontSize = 10.sp,
                                                color = if (speakingIndex == index) OfflineAmber else TextSecondary,
                                                modifier = Modifier.clickable {
                                                    if (speakingIndex == index) {
                                                        tts.stop()
                                                        speakingIndex = null
                                                    } else {
                                                        tts.stop()
                                                        val cleanText = msg.text
                                                            .replace("**", "")
                                                            .replace("`", "")
                                                            .replace("#", "")
                                                        tts.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, "msg_$index")
                                                        speakingIndex = index
                                                    }
                                                }
                                            )
                                            Text(
                                                text = "Copy",
                                                fontSize = 10.sp,
                                                color = TextSecondary,
                                                modifier = Modifier.clickable {
                                                    clipboard.setText(AnnotatedString(msg.text))
                                                    Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                            SelectionContainer {
                                Text(
                                    text = if (isUser) AnnotatedString(msg.text) else renderSimpleMarkdown(msg.text),
                                    color = TextPrimary,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp
                                )
                            }
                            if (msg.sources.isNotEmpty()) {
                                var sourcesExpanded by remember { mutableStateOf(false) }
                                Spacer(modifier = Modifier.height(8.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(SurfaceDark)
                                        .border(1.dp, AccentCyan.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                        .clickable { sourcesExpanded = !sourcesExpanded }
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = if (sourcesExpanded) {
                                            "📚 ${msg.sources.size} Sources ▴"
                                        } else {
                                            "📚 ${msg.sources.size} Sources ▾"
                                        },
                                        color = AccentCyan,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                AnimatedVisibility(visible = sourcesExpanded) {
                                    Column(
                                        modifier = Modifier.padding(top = 6.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        msg.sources.forEachIndexed { idx, source ->
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(BgDark.copy(alpha = 0.7f))
                                                    .border(1.dp, BorderDark, RoundedCornerShape(8.dp))
                                                    .clickable { runCatching { uriHandler.openUri(source.url) } }
                                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                                            ) {
                                                Text(
                                                    "${idx + 1}. 🔗 ${source.title}",
                                                    color = AccentCyan,
                                                    fontSize = 11.sp,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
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
        }

        if (isThinking) {
            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                if (liveStatusText.isNotBlank()) {
                    Text(liveStatusText, color = AccentCyan, fontSize = 11.sp, modifier = Modifier.padding(bottom = 2.dp))
                }
                LinearProgressIndicator(
                    color = AccentCyan,
                    trackColor = CardDark,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(vertical = 4.dp)
        ) {
            val quickChips = listOf("Latest AI news", "/remember ", "Show my memory", "Summarize my notes")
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
                placeholder = { Text("Ask anything or /remember...", color = TextSecondary, fontSize = 13.sp) },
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
            Spacer(modifier = Modifier.width(6.dp))
            IconButton(
                enabled = !isThinking,
                onClick = {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak your message...")
                    }
                    runCatching { speechLauncher.launch(intent) }.onFailure {
                        Toast.makeText(context, "Voice input not available on this device", Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(SurfaceDark)
                    .border(1.dp, BorderDark, CircleShape)
            ) {
                Text("🎙", fontSize = 16.sp)
            }
            Spacer(modifier = Modifier.width(6.dp))
            if (isThinking) {
                FilledIconButton(
                    onClick = {
                        onStopGeneration()
                        activeJob?.cancel()
                        isThinking = false
                        liveStatusText = ""
                    },
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = ErrorRed)
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Stop", tint = Color.White)
                }
            } else {
                FilledIconButton(
                    enabled = inputText.isNotBlank(),
                    onClick = {
                        val query = inputText.trim()
                        inputText = ""
                        messages.add(ChatMessage("You", query))
                        val botIndex = messages.size
                        messages.add(ChatMessage("Hermes", "...", "Thinking"))
                        isThinking = true
                        liveStatusText = "Starting..."
                        activeJob = scope.launch {
                            try {
                                val response = onSend(
                                    query,
                                    { status ->
                                        scope.launch(Dispatchers.Main) { liveStatusText = status }
                                    },
                                    { partial ->
                                        scope.launch(Dispatchers.Main) {
                                            if (botIndex < messages.size) {
                                                messages[botIndex] = messages[botIndex].copy(text = partial)
                                            }
                                        }
                                    }
                                )
                                if (botIndex < messages.size) {
                                    messages[botIndex] = ChatMessage("Hermes", response.text, response.modeLabel, response.sources)
                                }
                            } catch (_: kotlinx.coroutines.CancellationException) {
                                if (botIndex < messages.size && messages[botIndex].text == "...") {
                                    messages[botIndex] = ChatMessage("Hermes", "*(Stopped)*", "Stopped")
                                }
                            } catch (err: Throwable) {
                                if (botIndex < messages.size) {
                                    messages[botIndex] = ChatMessage("Hermes", "Error: ${err.message ?: "Unknown"}", "Error")
                                }
                            } finally {
                                isThinking = false
                                liveStatusText = ""
                                activeJob = null
                                onPersistChat()
                            }
                        }
                    },
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = AccentViolet)
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send", tint = Color.White)
                }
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
    shortModelStatus: String,
    detailedModelError: String?,
    isOnline: Boolean,
    useGpu: Boolean,
    onToggleGpu: (Boolean) -> Unit,
    downloadedModels: List<File>,
    activeModelPath: String?,
    onLoadModelFile: (File) -> Unit,
    onDeleteModelFile: (File) -> Unit,
    downloadState: DownloadState,
    wikiStatus: String,
    isSyncingWiki: Boolean,
    initialGhRepo: String,
    initialGhToken: String,
    userName: String,
    preferredLanguage: String,
    onSavePreferences: (name: String, language: String) -> Unit,
    onPickWikiFolder: () -> Unit,
    onSyncGitHubWiki: (repo: String, token: String) -> Unit,
    currentVersion: String,
    updateState: AppUpdateState,
    onCheckUpdate: () -> Unit,
    onInstallUpdate: (com.alam.hermeshybrid.engine.AppUpdateInfo) -> Unit,
    plugins: List<com.alam.hermeshybrid.plugins.Plugin>,
    onDownloadModel: (url: String, fileName: String, token: String) -> Unit,
    onCancelDownload: () -> Unit,
    onImportModel: () -> Unit
) {
    val defaultLitertUrl = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm"
    val gpuLitertUrl = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it-gpu.litertlm"
    val dolphinGgufUrl = "https://huggingface.co/bartowski/Dolphin3.0-Llama3.2-3B-GGUF/resolve/main/Dolphin3.0-Llama3.2-3B-Q4_K_M.gguf"

    var modelUrl by remember { mutableStateOf(defaultLitertUrl) }
    var hfToken by remember { mutableStateOf("") }
    var ghRepo by remember { mutableStateOf(initialGhRepo) }
    var ghToken by remember { mutableStateOf(initialGhToken) }
    var nameInput by remember(userName) { mutableStateOf(userName) }
    var langInput by remember(preferredLanguage) { mutableStateOf(preferredLanguage) }
    val uriHandler = LocalUriHandler.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Model Download & Plugins", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = TextPrimary)

        // In-App Update Card
        Card(colors = CardDefaults.cardColors(containerColor = CardDark), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("App Update (v$currentVersion)", fontWeight = FontWeight.SemiBold, color = TextPrimary)
                if (updateState.statusText.isNotBlank()) {
                    Text(updateState.statusText, color = AccentCyan, fontSize = 12.sp)
                }
                if (updateState.error != null) {
                    Text(updateState.error, color = ErrorRed, fontSize = 12.sp)
                }
                if (updateState.downloading) {
                    LinearProgressIndicator(
                        progress = { updateState.progressPercent / 100f },
                        color = AccentCyan,
                        trackColor = SurfaceDark,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    val avail = updateState.availableUpdate
                    if (avail != null) {
                        Button(
                            onClick = { onInstallUpdate(avail) },
                            colors = ButtonDefaults.buttonColors(containerColor = OnlineGreen),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("⬇️ Download & Install v${avail.latestVersion}")
                        }
                    } else {
                        OutlinedButton(
                            enabled = isOnline && !updateState.checking,
                            onClick = onCheckUpdate,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (updateState.checking) "Checking..." else "Check for App Update", color = AccentCyan)
                        }
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = CardDark), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Settings, contentDescription = null, tint = AccentCyan)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Offline Model (Gemma 4 E4B LiteRT-LM)", fontWeight = FontWeight.SemiBold, color = TextPrimary)
                }
                Text("Status: $shortModelStatus", color = TextSecondary, fontSize = 12.sp)

                if (detailedModelError != null) {
                    Text(
                        detailedModelError,
                        color = ErrorRed,
                        fontSize = 11.sp,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // CPU / GPU Backend selector
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !useGpu,
                        onClick = { onToggleGpu(false) },
                        label = { Text("CPU (Stable)", fontSize = 11.sp) }
                    )
                    FilterChip(
                        selected = useGpu,
                        onClick = { onToggleGpu(true) },
                        label = { Text("GPU (Fast)", fontSize = 11.sp) }
                    )
                }

                // Preset Chips
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = modelUrl == defaultLitertUrl,
                        onClick = { modelUrl = defaultLitertUrl },
                        label = { Text("Gemma 4 E4B (.litertlm ~3.3GB)", fontSize = 11.sp) }
                    )
                    FilterChip(
                        selected = modelUrl == gpuLitertUrl,
                        onClick = { modelUrl = gpuLitertUrl },
                        label = { Text("Gemma 4 E4B GPU", fontSize = 11.sp) }
                    )
                }
                FilterChip(
                    selected = modelUrl == dolphinGgufUrl,
                    onClick = { modelUrl = dolphinGgufUrl },
                    label = { Text("Dolphin 3B Uncensored (GGUF ~2.0GB)", fontSize = 11.sp) }
                )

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
                    label = { Text("HF Token (Optional)") },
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
                                .ifBlank { "gemma-4-E4B-it.litertlm" }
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
                    Text("Ya Phone Storage se Import karein (.litertlm)", color = AccentCyan, fontSize = 12.sp)
                }
            }
        }

        // Wiki Folder & GitHub Private Repo Sync Card
        Card(colors = CardDefaults.cardColors(containerColor = CardDark), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Wiki & GitHub Repo Sync", fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Text("Status: $wikiStatus", color = AccentCyan, fontSize = 12.sp)

                OutlinedButton(
                    enabled = !isSyncingWiki,
                    onClick = onPickWikiFolder,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("📁 Connect Phone Wiki Folder", color = AccentCyan, fontSize = 12.sp)
                }

                HorizontalDivider(color = BorderDark, modifier = Modifier.padding(vertical = 2.dp))

                OutlinedTextField(
                    value = ghRepo,
                    onValueChange = { ghRepo = it },
                    label = { Text("GitHub Repo (e.g. owner/repo)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = ghToken,
                    onValueChange = { ghToken = it },
                    label = { Text("GitHub Token (Private repo ke liye)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    enabled = isOnline && !isSyncingWiki && ghRepo.isNotBlank(),
                    onClick = { onSyncGitHubWiki(ghRepo, ghToken) },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentViolet),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isSyncingWiki) "Syncing Wiki..." else "🔄 Sync Wiki from GitHub")
                }
                Text(
                    "Sync hone ke baad aapka Wiki data offline bhi AI chat mein kaam karega.",
                    color = TextSecondary,
                    fontSize = 11.sp
                )
            }
        }

        // Downloaded Models List
        Text("Downloaded Models (${downloadedModels.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = TextPrimary)
        if (downloadedModels.isEmpty()) {
            Text("Abhi koi model file nahi hai.", color = TextSecondary, fontSize = 12.sp)
        } else {
            downloadedModels.forEach { file ->
                val isLoaded = activeModelPath == file.absolutePath
                val sizeMb = file.length() / (1024L * 1024L)
                Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(12.dp).fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(file.name, color = if (isLoaded) OnlineGreen else TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text("${sizeMb} MB${if (isLoaded) " • Loaded" else ""}", color = TextSecondary, fontSize = 11.sp)
                        }
                        Row {
                            if (!isLoaded) {
                                TextButton(onClick = { onLoadModelFile(file) }) {
                                    Text("Load", color = AccentCyan)
                                }
                            }
                            IconButton(onClick = { onDeleteModelFile(file) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete Model", tint = TextSecondary)
                            }
                        }
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = CardDark), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Personalization", fontWeight = FontWeight.SemiBold, color = TextPrimary)
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    label = { Text("Your Name (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Preferred Reply Language", color = TextSecondary, fontSize = 12.sp)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val langs = listOf("Auto", "English", "Hindi", "Hinglish")
                    items(langs) { lang ->
                        FilterChip(
                            selected = langInput == lang,
                            onClick = {
                                langInput = lang
                                onSavePreferences(nameInput, lang)
                            },
                            label = { Text(lang, fontSize = 12.sp) }
                        )
                    }
                }
                Button(
                    onClick = { onSavePreferences(nameInput, langInput) },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentViolet),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Save Preferences")
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = CardDark), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("About & Privacy", fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Text("Hermes Hybrid AI v$currentVersion • MIT License", color = AccentCyan, fontSize = 12.sp)
                Text(
                    "Offline inference, chat history, and saved memory stay on your device. No ads or tracking.",
                    color = TextSecondary,
                    fontSize = 11.sp
                )
                Text(
                    "GitHub Repository: github.com/Vrbx84/hermes-hybrid-app",
                    color = AccentCyan,
                    fontSize = 11.sp,
                    modifier = Modifier.clickable {
                        runCatching { uriHandler.openUri("https://github.com/Vrbx84/hermes-hybrid-app") }
                    }
                )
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

private fun renderSimpleMarkdown(raw: String): AnnotatedString {
    return buildAnnotatedString {
        val lines = raw.split("\n")
        lines.forEachIndexed { lineIdx, originalLine ->
            val trimmed = originalLine.trimStart()
            var content = originalLine
            var isHeading = false
            when {
                trimmed.startsWith("### ") -> {
                    content = trimmed.removePrefix("### ")
                    isHeading = true
                }
                trimmed.startsWith("## ") -> {
                    content = trimmed.removePrefix("## ")
                    isHeading = true
                }
                trimmed.startsWith("# ") -> {
                    content = trimmed.removePrefix("# ")
                    isHeading = true
                }
                trimmed.startsWith("- ") -> content = "• " + trimmed.removePrefix("- ")
                trimmed.startsWith("* ") -> content = "• " + trimmed.removePrefix("* ")
            }

            if (isHeading) {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold, color = AccentCyan))
            }

            var i = 0
            while (i < content.length) {
                when {
                    content.startsWith("**", i) -> {
                        val end = content.indexOf("**", i + 2)
                        if (end != -1) {
                            pushStyle(SpanStyle(fontWeight = FontWeight.Bold, color = TextPrimary))
                            append(content.substring(i + 2, end))
                            pop()
                            i = end + 2
                        } else {
                            append("**")
                            i += 2
                        }
                    }
                    content[i] == '`' -> {
                        val end = content.indexOf('`', i + 1)
                        if (end != -1) {
                            pushStyle(
                                SpanStyle(
                                    fontFamily = FontFamily.Monospace,
                                    background = BgDark,
                                    color = AccentCyan
                                )
                            )
                            append(content.substring(i + 1, end))
                            pop()
                            i = end + 1
                        } else {
                            append('`')
                            i += 1
                        }
                    }
                    content[i] == '*' && (i + 1 < content.length && content[i + 1] != ' ') -> {
                        val end = content.indexOf('*', i + 1)
                        if (end != -1 && end > i + 1) {
                            pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                            append(content.substring(i + 1, end))
                            pop()
                            i = end + 1
                        } else {
                            append('*')
                            i += 1
                        }
                    }
                    else -> {
                        append(content[i])
                        i += 1
                    }
                }
            }

            if (isHeading) {
                pop()
            }
            if (lineIdx < lines.lastIndex) {
                append("\n")
            }
        }
    }
}

private fun copyUriToModelsDir(context: android.content.Context, uri: Uri, modelsDir: File): File? {
    return runCatching {
        var fileName = "gemma_model.litertlm"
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
