package com.alam.hermeshybrid

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alam.hermeshybrid.engine.HybridAgentRouter
import com.alam.hermeshybrid.engine.LocalLlmEngine
import com.alam.hermeshybrid.engine.NetworkMonitor
import com.alam.hermeshybrid.engine.RoutingMode
import com.alam.hermeshybrid.memory.MemoryManager
import com.alam.hermeshybrid.plugins.LocalNotesPlugin
import com.alam.hermeshybrid.plugins.PluginRegistry
import com.alam.hermeshybrid.plugins.WebSearchPlugin
import com.alam.hermeshybrid.skills.SkillManager
import kotlinx.coroutines.launch

data class ChatMessage(
    val sender: String,
    val text: String,
    val badge: String? = null
)

class MainActivity : ComponentActivity() {
    private lateinit var localLlm: LocalLlmEngine
    private lateinit var router: HybridAgentRouter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val memoryManager = MemoryManager(this)
        val skillManager = SkillManager(this)
        val networkMonitor = NetworkMonitor(this)
        localLlm = LocalLlmEngine(this)

        val registry = PluginRegistry().apply {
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
            MaterialTheme {
                HermesHybridScreen(localLlm = localLlm, router = router)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        localLlm.close()
    }
}

@Composable
fun HermesHybridScreen(localLlm: LocalLlmEngine, router: HybridAgentRouter) {
    val scope = rememberCoroutineScope()
    var inputText by remember { mutableStateOf("") }
    var routingMode by remember { mutableStateOf(RoutingMode.AUTO) }
    var isThinking by remember { mutableStateOf(false) }
    var modelStatus by remember { mutableStateOf("Checking model...") }
    val messages = remember {
        mutableStateListOf(
            ChatMessage(
                sender = "Hermes",
                text = "Namaste Alam! Main Hybrid mode mein hoon — internet on hone par online search, aur band hone par offline Gemma 4 E4B use karunga. `/remember <baat>` se memory save kar sakte hain.",
                badge = "Ready"
            )
        )
    }

    LaunchedEffect(Unit) {
        val modelFile = localLlm.findAvailableModel()
        if (modelFile != null) {
            modelStatus = "Loading ${modelFile.name}..."
            val result = localLlm.loadModel(modelFile.absolutePath)
            modelStatus = if (result.isSuccess) "Model: ${modelFile.name}" else "Load failed: ${result.exceptionOrNull()?.message}"
        } else {
            modelStatus = "No model in ${localLlm.defaultModelDir().absolutePath}"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp)
    ) {
        Text("Hermes Hybrid AI", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(modelStatus, fontSize = 12.sp, color = Color.Gray)

        Spacer(modifier = Modifier.height(8.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RoutingMode.entries.forEach { mode ->
                FilterChip(
                    selected = routingMode == mode,
                    onClick = { routingMode = mode },
                    label = {
                        Text(
                            when (mode) {
                                RoutingMode.AUTO -> "Auto"
                                RoutingMode.FORCE_ONLINE -> "Online"
                                RoutingMode.FORCE_OFFLINE -> "Offline"
                            }
                        )
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(messages) { msg ->
                val isUser = msg.sender == "Alam"
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
                ) {
                    Box(
                        modifier = Modifier
                            .background(
                                color = if (isUser) Color(0xFFD0E8FF) else Color(0xFFF0F0F0),
                                shape = RoundedCornerShape(12.dp)
                            )
                            .padding(10.dp)
                    ) {
                        Column {
                            if (msg.badge != null) {
                                Text(msg.badge, fontSize = 10.sp, color = Color(0xFF2E7D32), fontWeight = FontWeight.SemiBold)
                            }
                            Text(msg.text, fontSize = 14.sp)
                        }
                    }
                }
            }
        }

        if (isThinking) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Poocho ya /remember likho...") },
                singleLine = true
            )
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                enabled = !isThinking && inputText.isNotBlank(),
                onClick = {
                    val query = inputText.trim()
                    inputText = ""
                    messages.add(ChatMessage("Alam", query))
                    isThinking = true
                    scope.launch {
                        val response = router.handleMessage(query, routingMode)
                        messages.add(ChatMessage("Hermes", response.text, response.modeLabel))
                        isThinking = false
                    }
                }
            ) {
                Text("Send")
            }
        }
    }
}
