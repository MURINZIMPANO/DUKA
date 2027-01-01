package com.duka.phase3.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.duka.app.data.local.entity.ClientChatMessage
import com.duka.app.data.repository.EmployeeRepository
import com.duka.app.data.session.SessionManager
import com.duka.app.ui.theme.Canvas
import com.duka.app.ui.theme.Clay
import com.duka.app.ui.theme.Forest
import com.duka.app.ui.theme.Ink
import com.duka.app.ui.theme.Mist
import com.duka.app.ui.theme.OnSurfaceVariant
import com.duka.app.ui.theme.White
import com.duka.phase3.chat.ClientChatService
import com.duka.phase3.data.Phase3Repository
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OwnerClientChatListScreen(
    repository: Phase3Repository,
    service: ClientChatService,
    onBack: () -> Unit,
    onOpenConversation: (shopRemoteId: String, shopName: String, clientUserId: Long) -> Unit,
    sessionManager: SessionManager? = null,
    employeeRepository: EmployeeRepository? = null
) {
    val scope = rememberCoroutineScope()
    var shopUuid by remember { mutableStateOf<String?>(null) }
    var shopLoading by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        shopLoading = true
        shopUuid = service.ensureStaffShopSynced()
        shopLoading = false
    }

    val shopMessages by remember(shopUuid) {
        val id = shopUuid
        if (id.isNullOrBlank()) kotlinx.coroutines.flow.flowOf(emptyList())
        else service.observeShopMessages(id)
    }.collectAsState(initial = emptyList())

    LaunchedEffect(shopUuid) {
        val id = shopUuid ?: return@LaunchedEffect
        val job = service.startShopInboxPolling(this, id)
        try {
            job.join()
        } finally {
            job.cancel()
        }
    }

    val shopBusinessId = sessionManager?.currentBusinessId?.collectAsState(initial = 0L)?.value ?: 0L
    var employeeNames by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
    LaunchedEffect(shopBusinessId, employeeRepository) {
        if (employeeRepository != null && shopBusinessId > 0L) {
            employeeNames = runCatching {
                employeeRepository.getEmployeesByBusinessOnce(shopBusinessId).associate { it.id to it.name }
            }.getOrDefault(emptyMap())
        }
    }

    val shops by repository.observeAllShops().collectAsState(initial = emptyList())
    val shopNames = remember(shops) { shops.associate { it.remoteId to it.name } }

    data class ConversationSummary(
        val latest: ClientChatMessage,
        val clientName: String,
        val unreadCount: Int,
        val productName: String,
        val assignedEmployeeId: Long,
        val isResolved: Boolean
    )

    val conversations = remember(shopMessages) {
        shopMessages
            .groupBy { it.conversationId }
            .map { (_, msgs) ->
                val sorted = msgs.sortedBy { it.timestamp }
                val latest = sorted.last()
                val clientMsg = sorted.lastOrNull { it.senderRole == "client" }
                val clientName = clientMsg?.senderLabel?.takeIf { it.isNotBlank() }
                    ?: "Client #${latest.clientUserId}"
                val unread = sorted.count { it.senderRole == "client" && it.readAt == 0L }
                val product = sorted.lastOrNull { it.productName.isNotBlank() }?.productName ?: ""
                val assigned = sorted.lastOrNull { it.assignedEmployeeId > 0L }?.assignedEmployeeId ?: 0L
                val resolvedAt = sorted.maxOfOrNull { it.resolvedAt } ?: 0L
                ConversationSummary(
                    latest = latest,
                    clientName = clientName,
                    unreadCount = unread,
                    productName = product,
                    assignedEmployeeId = assigned,
                    isResolved = resolvedAt > 0L
                )
            }
            .sortedByDescending { it.latest.timestamp }
    }

    var filter by remember { mutableStateOf("all") }
    var searchQuery by remember { mutableStateOf("") }
    val visible = remember(conversations, filter, searchQuery) {
        val q = searchQuery.trim()
        conversations.filter { c ->
            val matchesFilter = when (filter) {
                "unread" -> c.unreadCount > 0
                "open" -> !c.isResolved
                "resolved" -> c.isResolved
                else -> true
            }
            val matchesSearch = q.isBlank() ||
                c.clientName.contains(q, ignoreCase = true) ||
                c.productName.contains(q, ignoreCase = true) ||
                c.latest.text.contains(q, ignoreCase = true)
            matchesFilter && matchesSearch
        }
    }

    Scaffold(
        containerColor = Canvas,
        topBar = {
            TopAppBar(
                title = { Text("Client chats", color = White) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = White)
                    }
                },
                actions = {
                    IconButton(onClick = {
                        val id = shopUuid
                        scope.launch {
                            if (id != null) service.pullShopInbox(id)
                            service.retryPending()
                        }
                    }) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh", tint = White)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Forest)
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("all" to "All", "unread" to "Unread", "open" to "Open", "resolved" to "Resolved").forEach { (key, label) ->
                    val selected = filter == key
                    Surface(
                        modifier = Modifier.clickable { filter = key },
                        shape = RoundedCornerShape(16.dp),
                        color = if (selected) Forest else White,
                        border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) Forest else Mist)
                    ) {
                        Text(
                            label,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            color = if (selected) White else Ink,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // Search conversations by client name, product or text.
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                placeholder = { Text("Search conversations…", fontSize = 13.sp, color = OnSurfaceVariant) },
                leadingIcon = {
                    Icon(Icons.Outlined.Search, contentDescription = null, tint = OnSurfaceVariant, modifier = Modifier.size(18.dp))
                },
                trailingIcon = {
                    if (searchQuery.isNotBlank()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Outlined.Close, contentDescription = "Clear search", tint = OnSurfaceVariant, modifier = Modifier.size(18.dp))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(20.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Forest,
                    unfocusedBorderColor = Mist,
                    focusedContainerColor = White,
                    unfocusedContainerColor = White
                )
            )

            if (shopLoading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Loading shop conversations…", color = OnSurfaceVariant, fontSize = 13.sp)
                }
            } else if (shopUuid.isNullOrBlank()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "No shop is linked to this session.\nSign in as the shop owner or an employee.",
                        color = OnSurfaceVariant, fontSize = 13.sp
                    )
                }
            } else if (visible.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                        Icon(
                            Icons.Outlined.ChatBubbleOutline, contentDescription = null,
                            tint = OnSurfaceVariant, modifier = Modifier.size(44.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (conversations.isEmpty()) "No client messages yet.\nWhen a client messages your shop, it appears here."
                            else "No conversations match this filter.",
                            color = OnSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(visible, key = { it.latest.conversationId }) { conv ->
                        val latest = conv.latest
                        val shopLabel = shopNames[shopUuid] ?: shopNameFor(latest)
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onOpenConversation(latest.shopId, shopLabel, latest.clientUserId)
                                },
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier.size(40.dp).background(Forest.copy(alpha = 0.12f), RoundedCornerShape(20.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        conv.clientName.take(1).uppercase(),
                                        color = Forest, fontWeight = FontWeight.Bold
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        conv.clientName,
                                        fontWeight = FontWeight.Bold, fontSize = 14.sp,
                                        color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        latest.text.ifBlank { latest.attachmentName.ifBlank { "Sent a message" } },
                                        fontSize = 12.sp, color = OnSurfaceVariant,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (conv.isResolved) Forest.copy(alpha = 0.12f) else Mist
                                        ) {
                                            Text(
                                                if (conv.isResolved) "Resolved" else "Open",
                                                fontSize = 10.sp,
                                                color = if (conv.isResolved) Forest else OnSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        val assignedLabel = if (conv.assignedEmployeeId > 0L) {
                                            "Assigned: ${employeeNames[conv.assignedEmployeeId] ?: "#${conv.assignedEmployeeId}"}"
                                        } else "Unassigned"
                                        Text(assignedLabel, fontSize = 10.sp, color = OnSurfaceVariant)
                                    }
                                    if (conv.productName.isNotBlank()) {
                                        Text(
                                            "About: ${conv.productName}",
                                            fontSize = 10.sp, color = Forest, maxLines = 1, overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(formatTime(latest.timestamp), fontSize = 11.sp, color = OnSurfaceVariant)
                                    if (conv.unreadCount > 0) {
                                        Spacer(Modifier.height(4.dp))
                                        Box(
                                            modifier = Modifier.size(20.dp).background(Clay, CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                conv.unreadCount.coerceAtMost(99).toString(),
                                                color = White, fontSize = 10.sp, fontWeight = FontWeight.Bold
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
}

internal fun shopNameFor(msg: ClientChatMessage): String = msg.senderLabel.ifBlank { "Client" }

internal fun formatTime(epochMillis: Long): String {
    if (epochMillis <= 0) return ""
    val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
    return fmt.format(java.util.Date(epochMillis))
}
