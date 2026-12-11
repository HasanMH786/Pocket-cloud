package com.example.ui.logs

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.cloud.HubPost
import com.example.data.local.ServerLogEntity
import com.example.server.ServerRuntimeState
import com.example.server.formatByteSize
import com.example.ui.AiDiagnosticState
import com.example.ui.CloudUiState
import com.example.ui.components.PocketCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.LocalPocketCloudExtras
import com.example.ui.theme.StatusOnlineGreen

@Composable
fun ActivityAndFeedScreen(
    serverState: ServerRuntimeState,
    localLogs: List<ServerLogEntity>,
    hubPostsState: CloudUiState<List<HubPost>>,
    aiState: AiDiagnosticState,
    initialTab: Int = 0,
    onPostToFeed: (message: String, attachCode: Boolean, attachedFile: String?) -> Unit,
    onAskAiArchitect: (String) -> Unit
) {
    val extras = LocalPocketCloudExtras.current
    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab) } // 0=Logs, 1=Social Feed, 2=AI Architect
    var postMessage by remember { mutableStateOf("") }
    var attachCode by remember { mutableStateOf(true) }
    var aiQuestion by remember { mutableStateOf("Analyze my node bandwidth, battery thermals, and guest security setup.") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Activity & Hub",
                subtitle = "Server logs, friends feed & deep AI diagnostics"
            )
        }

        // Live Bandwidth & Connection Summary
        item {
            PocketCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            "${serverState.bandwidthKbps} KB/s live • ${formatByteSize(serverState.totalBytesServed)} served",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            "${serverState.activeWsClients} active WebSocket peers • ${serverState.freeStorageLabel} free",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusPill(
                        label = if (serverState.running) "Streaming" else "Idle",
                        dotColor = if (serverState.running) StatusOnlineGreen else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    leadingIcon = { Icon(Icons.Filled.History, null, Modifier.size(16.dp)) },
                    label = { Text("Server Logs") },
                    modifier = Modifier.testTag("tab_server_logs")
                )
                FilterChip(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    leadingIcon = { Icon(Icons.Filled.Forum, null, Modifier.size(16.dp)) },
                    label = { Text("Hub Feed") },
                    modifier = Modifier.testTag("tab_hub_feed")
                )
                FilterChip(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    leadingIcon = { Icon(Icons.Filled.AutoAwesome, null, Modifier.size(16.dp)) },
                    label = { Text("AI Architect") },
                    modifier = Modifier.testTag("tab_ai_architect")
                )
            }
        }

        when (selectedTab) {
            0 -> {
                if (localLogs.isEmpty()) {
                    item {
                        PocketCard {
                            Text("No server activity yet", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Start hosting or link a peer to view real-time HTTP 206 streaming, auth, and transfer logs.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    items(localLogs, key = { it.id }) { log ->
                        PocketCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StatusPill(label = log.eventType, dotColor = MaterialTheme.colorScheme.primary)
                                Text(
                                    DateFormat.format("MMM dd • HH:mm:ss", log.timestampMs).toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(log.detail, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Actor: ${log.actor}" +
                                    if (log.bytesTransferred > 0L) " • ${formatByteSize(log.bytesTransferred)}" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            1 -> {
                item {
                    PocketCard {
                        Text("Share Update with Hub", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = postMessage,
                            onValueChange = { postMessage = it },
                            label = { Text("Share movie night code, file update, or status...") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("hub_feed_composer_input")
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = attachCode, onCheckedChange = { attachCode = it })
                                Text("Attach ${serverState.serverCode}", style = MaterialTheme.typography.bodySmall)
                            }
                            Button(
                                onClick = {
                                    if (postMessage.isNotBlank()) {
                                        onPostToFeed(postMessage, attachCode, null)
                                        postMessage = ""
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.testTag("hub_feed_post_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Post")
                            }
                        }
                    }
                }

                when (hubPostsState) {
                    is CloudUiState.Loading -> {
                        item {
                            PocketCard { Text("Loading Hub feed...", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                    is CloudUiState.Error -> {
                        item {
                            PocketCard { Text(hubPostsState.message, color = MaterialTheme.colorScheme.error) }
                        }
                    }
                    is CloudUiState.Success -> {
                        val posts = hubPostsState.data
                        if (posts.isEmpty()) {
                            item {
                                PocketCard {
                                    Text("No updates shared yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        } else {
                            items(posts, key = { it.id }) { post ->
                                PocketCard {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(post.authorName, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                                        post.attachedServerCode?.let { code ->
                                            StatusPill(label = code, dotColor = StatusOnlineGreen)
                                        }
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Text(post.message, style = MaterialTheme.typography.bodyMedium)
                                    post.attachedFileName?.let { f ->
                                        Spacer(Modifier.height(6.dp))
                                        Text("Attachment: $f", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            else -> {
                item {
                    PocketCard {
                        Text("AI Server & Network Architect", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Deep reasoning diagnostics over your live Ktor server, HTTP 206 bandwidth, thermal headroom, and folder lock posture.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = aiQuestion,
                            onValueChange = { aiQuestion = it },
                            label = { Text("Ask PocketCloud Architect") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ai_architect_input")
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = { onAskAiArchitect(aiQuestion) },
                            enabled = aiState !is AiDiagnosticState.Thinking && aiState !is AiDiagnosticState.Streaming,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ai_architect_analyze_button")
                        ) {
                            Icon(Icons.Filled.AutoAwesome, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Run Deep Analysis")
                        }
                    }
                }

                item {
                    when (aiState) {
                        AiDiagnosticState.Idle -> Unit
                        AiDiagnosticState.Thinking -> {
                            PocketCard {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                    Text("Reasoning over telemetry & network topology...", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                        is AiDiagnosticState.Streaming -> {
                            PocketCard {
                                Text("Streaming Insights", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.height(6.dp))
                                Text(aiState.text, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        is AiDiagnosticState.Complete -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(extras.elevatedSurface)
                                    .border(1.dp, extras.hairlineBorder, RoundedCornerShape(18.dp))
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text("Architecture Recommendations", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                                Text(aiState.text, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        is AiDiagnosticState.Error -> {
                            PocketCard {
                                Text(aiState.message, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }
}
