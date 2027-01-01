package com.duka.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SentimentSatisfiedAlt
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.duka.app.data.local.entity.ChatMessage
import com.duka.app.data.media.MediaStorage
import com.duka.app.data.repository.BusinessRepository
import com.duka.app.data.repository.ChatRepository
import com.duka.app.data.repository.EmployeeRepository
import com.duka.app.data.session.SessionManager
import com.duka.app.ui.theme.Amber
import com.duka.app.ui.theme.Canvas
import com.duka.app.ui.theme.Clay
import com.duka.app.ui.theme.Forest
import com.duka.app.ui.theme.Ink
import com.duka.app.ui.theme.Mist
import com.duka.app.ui.theme.OnSurfaceVariant
import com.duka.app.ui.theme.White
import com.duka.phase3.chat.TeamChatService
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private sealed interface TeamChatRow {
    data class Header(val label: String) : TeamChatRow
    data class Item(val message: ChatMessage) : TeamChatRow
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    businessRepository: BusinessRepository,
    chatRepository: ChatRepository,
    employeeRepository: EmployeeRepository? = null,
    sessionManager: SessionManager? = null,
    onBack: () -> Unit,
    onNavigateToSettings: () -> Unit = {},
    teamChatService: TeamChatService? = null,
    mediaStorage: MediaStorage? = null
) {
    val context = LocalContext.current
    val currentRole by sessionManager?.currentRole?.collectAsState(initial = "owner")
        ?: remember { mutableStateOf("owner") }
    val currentUserName by sessionManager?.currentUserName?.collectAsState(initial = "")
        ?: remember { mutableStateOf("") }
    val sessionBid by sessionManager?.currentBusinessId?.collectAsState(initial = 0L)
        ?: remember { mutableStateOf(0L) }
    val myUid by sessionManager?.currentUserId?.collectAsState(initial = 0L)
        ?: remember { mutableStateOf(0L) }

    val activeRole = currentRole.orEmpty().ifBlank { "owner" }.lowercase()
    val activeLabel = currentUserName.ifBlank { if (activeRole == "employee") "Employee" else "Owner" }

    val business by businessRepository.getSessionBusiness().collectAsState(initial = null)
    val businessId = if (sessionBid > 0L) sessionBid else (business?.id ?: 0L)
    val myKey = if (myUid > 0L) "u:$myUid" else "u:0"

    var members by remember { mutableStateOf<List<TeamChatService.TeamMember>>(emptyList()) }
    LaunchedEffect(businessId, teamChatService) {
        if (teamChatService != null && businessId > 0L) {
            while (true) {
                members = runCatching { teamChatService.teamMembers(businessId) }.getOrDefault(emptyList())
                kotlinx.coroutines.delay(10_000)
            }
        }
    }

    val storeEmployees by remember(businessId, employeeRepository) {
        if (businessId <= 0L || employeeRepository == null) flowOf(emptyList())
        else employeeRepository.getEmployeesByBusiness(businessId)
    }.collectAsState(initial = emptyList())

    var selectedPeer by remember { mutableStateOf<TeamChatService.TeamMember?>(null) }
    var isBroadcastMode by remember { mutableStateOf(false) }

    val threadKey = when {
        teamChatService != null && selectedPeer != null && myUid > 0L ->
            teamChatService.dmThreadKey(myUid, selectedPeer!!.userId)
        else -> "team"
    }

    val teamMessages by remember(businessId, threadKey, myKey, teamChatService) {
        if (teamChatService != null && businessId > 0L) {
            teamChatService.observeThread(businessId, threadKey, myKey)
        } else {
            flowOf(emptyList())
        }
    }.collectAsState(initial = emptyList())

    val legacyMessages by remember(businessId, chatRepository) {
        if (businessId <= 0L) flowOf(emptyList()) else chatRepository.getMessages(businessId)
    }.collectAsState(initial = emptyList())

    val allMessages = if (teamChatService != null) teamMessages else legacyMessages

    val syncState by teamChatService?.syncState?.collectAsState()
        ?: remember { mutableStateOf(null) }

    LaunchedEffect(businessId, teamChatService) {
        if (teamChatService != null && businessId > 0L) {
            val job = teamChatService.startSyncing(this, businessId)
            try {
                job.join()
            } finally {
                job.cancel()
            }
        }
    }

    var draft by remember { mutableStateOf("") }
    var typingNames by remember { mutableStateOf<List<String>>(emptyList()) }
    var showEmojiBar by remember { mutableStateOf(false) }
    var chatSearch by remember { mutableStateOf("") }

    LaunchedEffect(threadKey, businessId, teamChatService) {
        if (teamChatService != null && businessId > 0L) {
            while (true) {
                typingNames = runCatching { teamChatService.typingNames(businessId, threadKey) }.getOrDefault(emptyList())
                kotlinx.coroutines.delay(2_500)
            }
        }
    }
    LaunchedEffect(draft, threadKey, businessId, teamChatService) {
        if (draft.isNotBlank() && teamChatService != null && businessId > 0L) {
            kotlinx.coroutines.delay(500)
            teamChatService.publishTyping(businessId, threadKey)
        }
    }
    var sendError by remember { mutableStateOf<String?>(null) }

    data class AttachmentDraft(val path: String, val name: String, val type: String)
    var pendingAttachment by remember { mutableStateOf<AttachmentDraft?>(null) }
    var cameraFilePath by rememberSaveable { mutableStateOf("") }
    var galleryUriRaw by rememberSaveable { mutableStateOf("") }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null && mediaStorage != null) {
            galleryUriRaw = uri.toString()
        } else if (uri != null) {
            sendError = "Media storage unavailable"
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val path = cameraFilePath
        if (success && path.isNotBlank() && File(path).exists()) {
            pendingAttachment = AttachmentDraft(
                path = path,
                name = File(path).name,
                type = mediaStorage?.mimeForPath(path) ?: "image/jpeg"
            )
            sendError = null
        } else {
            if (path.isNotBlank()) File(path).delete()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && mediaStorage != null) {
            val outFile = mediaStorage.createCameraOutputFile("camera")
            cameraFilePath = outFile.absolutePath
            val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", outFile)
            cameraLauncher.launch(uri)
        } else if (!granted) {
            sendError = "Camera permission is required to take photos"
        }
    }

    fun launchCamera() {
        if (mediaStorage == null) {
            sendError = "Media storage not available"
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            val outFile = mediaStorage.createCameraOutputFile("camera")
            cameraFilePath = outFile.absolutePath
            val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", outFile)
            cameraLauncher.launch(uri)
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) galleryUriRaw = uri.toString()
    }

    LaunchedEffect(galleryUriRaw) {
        val raw = galleryUriRaw
        if (raw.isNotBlank() && mediaStorage != null) {
            galleryUriRaw = ""
            val stored = mediaStorage.persistFromUri(Uri.parse(raw), "uploads")
            if (stored != null) {
                pendingAttachment = AttachmentDraft(stored.localPath, stored.displayName, stored.mimeType)
                sendError = null
            } else {
                sendError = "Could not read the selected file"
            }
        }
    }

    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val dateFormat = remember { SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()) }
    val quickEmojis = listOf("👍", "🛍️", "📦", "💰", "🧾", "✅", "📍", "👏")

    val rows = remember(allMessages, dateFormat) {
        val out = mutableListOf<TeamChatRow>()
        var lastHeader: String? = null
        allMessages.sortedBy { it.timestamp }.forEach { m ->
            val h = formatDateHeader(m.timestamp, dateFormat)
            if (h != lastHeader) {
                out.add(TeamChatRow.Header(h))
                lastHeader = h
            }
            out.add(TeamChatRow.Item(m))
        }
        out
    }

    LaunchedEffect(rows.size, threadKey) {
        if (rows.isNotEmpty()) listState.animateScrollToItem(rows.size - 1)
        if (teamChatService != null && businessId > 0L) {
            teamChatService.markThreadRead(businessId, threadKey)
        }
    }

    val titleText = when {
        isBroadcastMode -> "Broadcast"
        selectedPeer != null -> selectedPeer!!.name
        else -> "Team Chat"
    }
    val subtitleText = when {
        isBroadcastMode -> "Owner announcement to all staff"
        selectedPeer != null -> "${selectedPeer!!.role.replaceFirstChar { it.uppercase() }} • Direct message"
        else -> "Shop staff room (${members.count { it.userId > 0L }.coerceAtLeast(storeEmployees.count { e -> e.isActive })})"
    }

    Scaffold(
        containerColor = Canvas,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.AccountCircle,
                            contentDescription = null,
                            modifier = Modifier.size(34.dp),
                            tint = White
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = titleText,
                                color = White,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                maxLines = 1
                            )
                            Text(
                                text = subtitleText,
                                color = White.copy(alpha = 0.8f),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                maxLines = 1
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = White)
                    }
                },
                actions = {
                    IconButton(onClick = onNavigateToSettings) {
                        Icon(Icons.Outlined.Settings, contentDescription = "Chat settings", tint = White)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Forest)
            )
        },
        bottomBar = {
            Column(modifier = Modifier.background(White).imePadding()) {
                if (typingNames.isNotEmpty()) {
                    Text(
                        "${typingNames.joinToString(", ")} typing…",
                        color = OnSurfaceVariant,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
                if (isBroadcastMode) {
                    Text(
                        "📢 Announcement mode — only shop members can read this broadcast.",
                        color = Forest,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
                AnimatedVisibility(visible = showEmojiBar, enter = fadeIn(), exit = fadeOut()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Mist.copy(alpha = 0.3f))
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        quickEmojis.forEach { emoji ->
                            Text(
                                text = emoji,
                                fontSize = 20.sp,
                                modifier = Modifier.clickable { draft += emoji }.padding(4.dp)
                            )
                        }
                    }
                }

                pendingAttachment?.let { att ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(shape = RoundedCornerShape(12.dp), color = Forest.copy(alpha = 0.1f)) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (att.type.startsWith("image/")) {
                                    AsyncImage(
                                        model = File(att.path),
                                        contentDescription = att.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.size(36.dp).clip(RoundedCornerShape(6.dp))
                                    )
                                } else {
                                    Icon(Icons.Outlined.InsertDriveFile, contentDescription = null, tint = Forest, modifier = Modifier.size(18.dp))
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(att.name, style = MaterialTheme.typography.labelSmall.copy(color = Forest), maxLines = 1)
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "Remove attachment",
                                    tint = OnSurfaceVariant,
                                    modifier = Modifier.size(16.dp).clickable { pendingAttachment = null }
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { fileLauncher.launch("*/*") },
                        enabled = businessId > 0L
                    ) {
                        Icon(
                            Icons.Outlined.AttachFile,
                            contentDescription = "Attach file",
                            tint = if (pendingAttachment != null) Forest else OnSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = {
                            galleryLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        enabled = businessId > 0L && mediaStorage != null
                    ) {
                        Icon(Icons.Outlined.Image, contentDescription = "Pick image", tint = OnSurfaceVariant)
                    }
                    IconButton(
                        onClick = { launchCamera() },
                        enabled = businessId > 0L && mediaStorage != null
                    ) {
                        Icon(Icons.Outlined.PhotoCamera, contentDescription = "Take photo", tint = OnSurfaceVariant)
                    }

                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        placeholder = { Text("Message…", color = OnSurfaceVariant) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(24.dp),
                        maxLines = 4,
                        trailingIcon = {
                            IconButton(onClick = { showEmojiBar = !showEmojiBar }) {
                                Icon(
                                    Icons.Outlined.SentimentSatisfiedAlt,
                                    contentDescription = "Emoji",
                                    tint = if (showEmojiBar) Forest else OnSurfaceVariant
                                )
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Forest,
                            unfocusedBorderColor = Mist,
                            focusedContainerColor = Canvas,
                            unfocusedContainerColor = Canvas
                        )
                    )

                    Spacer(modifier = Modifier.width(4.dp))

                    val canSend = (draft.isNotBlank() || pendingAttachment != null) && businessId > 0L
                    IconButton(
                        enabled = canSend,
                        onClick = {
                            val textToSend = draft.trim()
                            val att = pendingAttachment
                            draft = ""
                            pendingAttachment = null
                            sendError = null
                            if (teamChatService != null) {
                                scope.launch {
                                    val err = teamChatService.sendMessage(
                                        businessId = businessId,
                                        text = textToSend,
                                        threadKey = if (selectedPeer != null) threadKey else "team",
                                        recipientUserId = selectedPeer?.userId ?: 0L,
                                        recipientKey = selectedPeer?.memberKey ?: "",
                                        isBroadcast = isBroadcastMode && activeRole == "owner",
                                        attachmentLocalPath = att?.path ?: "",
                                        attachmentName = att?.name ?: "",
                                        attachmentType = att?.type ?: ""
                                    )
                                    if (err != null) sendError = err
                                }
                            } else {
                                scope.launch {
                                    chatRepository.sendMessage(
                                        ChatMessage(
                                            businessId = businessId,
                                            senderRole = activeRole,
                                            senderLabel = activeLabel,
                                            text = textToSend,
                                            threadKey = "team"
                                        )
                                    )
                                }
                            }
                        }
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (canSend) Forest else Mist,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.AutoMirrored.Filled.Send,
                                    contentDescription = "Send message",
                                    tint = White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            CommerceBackgroundCanvas(modifier = Modifier.fillMaxSize())

            Column(modifier = Modifier.fillMaxSize()) {
                val allDmTargets = if (members.isNotEmpty()) {
                    members.filter { it.userId > 0L && it.userId != myUid }
                } else {
                    storeEmployees.filter { it.isActive && it.userId > 0L && it.userId != myUid }
                        .map { TeamChatService.TeamMember(it.userId, it.id, it.name, it.role, false) }
                }
                // Chat search — find employees / conversations by name or role.
                OutlinedTextField(
                    value = chatSearch,
                    onValueChange = { chatSearch = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(White)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    placeholder = { Text("Search people or role…", fontSize = 13.sp, color = OnSurfaceVariant) },
                    leadingIcon = {
                        Icon(
                            Icons.Outlined.Search,
                            contentDescription = null,
                            tint = OnSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    trailingIcon = {
                        if (chatSearch.isNotBlank()) {
                            IconButton(onClick = { chatSearch = "" }) {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "Clear search",
                                    tint = OnSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(20.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Forest,
                        unfocusedBorderColor = Mist,
                        focusedContainerColor = Canvas,
                        unfocusedContainerColor = Canvas
                    )
                )
                if (chatSearch.isNotBlank()) {
                    val query = chatSearch.trim()
                    val matches = allDmTargets.filter {
                        it.name.contains(query, ignoreCase = true) ||
                            it.role.contains(query, ignoreCase = true)
                    }
                    Surface(
                        color = White,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                            if (matches.isEmpty()) {
                                Text(
                                    "No team members match \"$query\".",
                                    fontSize = 12.sp,
                                    color = OnSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 8.dp)
                                )
                            } else {
                                matches.forEach { m ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                selectedPeer = m
                                                isBroadcastMode = false
                                                chatSearch = ""
                                            }
                                            .padding(vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier.size(8.dp).clip(CircleShape)
                                                .background(if (m.isOwner) Amber else Color(0xFF4CAF50))
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            m.name + if (m.isOwner) " (Owner)" else "",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = Ink
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            m.role.replaceFirstChar { it.uppercase() },
                                            fontSize = 11.sp,
                                            color = OnSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                // Thread selector pills
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(White)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val isAllSelected = selectedPeer == null && !isBroadcastMode
                    Surface(
                        modifier = Modifier.clickable {
                            selectedPeer = null
                            isBroadcastMode = false
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = if (isAllSelected) Forest else Canvas,
                        border = androidx.compose.foundation.BorderStroke(1.dp, if (isAllSelected) Forest else Mist)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Outlined.Group, contentDescription = null, modifier = Modifier.size(16.dp), tint = if (isAllSelected) White else Ink)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                "Team room",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    color = if (isAllSelected) White else Ink,
                                    fontWeight = FontWeight.SemiBold
                                )
                            )
                        }
                    }

                    if (activeRole == "owner") {
                        Surface(
                            modifier = Modifier.clickable {
                                selectedPeer = null
                                isBroadcastMode = !isBroadcastMode
                            },
                            shape = RoundedCornerShape(16.dp),
                            color = if (isBroadcastMode) Amber else Canvas,
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (isBroadcastMode) Amber else Mist)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Outlined.Campaign, contentDescription = null, modifier = Modifier.size(16.dp), tint = if (isBroadcastMode) White else Ink)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    "Broadcast",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        color = if (isBroadcastMode) White else Ink,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                            }
                        }
                    }

                    val dmTargets = allDmTargets.filter { member ->
                        chatSearch.isBlank() ||
                            member.name.contains(chatSearch.trim(), ignoreCase = true) ||
                            member.role.contains(chatSearch.trim(), ignoreCase = true)
                    }
                    dmTargets.forEach { member ->
                        val selected = selectedPeer?.memberKey == member.memberKey
                        Surface(
                            modifier = Modifier.clickable {
                                selectedPeer = member
                                isBroadcastMode = false
                            },
                            shape = RoundedCornerShape(16.dp),
                            color = if (selected) Forest else Canvas,
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) Forest else Mist)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier.size(8.dp).clip(CircleShape)
                                        .background(if (member.isOwner) Amber else Color(0xFF4CAF50))
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    member.name + if (member.isOwner) " (Owner)" else "",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        color = if (selected) White else Ink,
                                        fontWeight = FontWeight.Medium
                                    )
                                )
                            }
                        }
                    }
                }

                val errorText = sendError ?: syncState?.lastError
                if (errorText != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Clay.copy(alpha = 0.12f))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            errorText,
                            color = Clay,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f)
                        )
                        if (teamChatService != null && businessId > 0L) {
                            IconButton(
                                onClick = {
                                    sendError = null
                                    scope.launch { teamChatService.syncNow(businessId) }
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Outlined.Refresh, contentDescription = "Retry sync", tint = Clay, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                if (rows.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize().weight(1f).padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Outlined.Group, contentDescription = null, modifier = Modifier.size(48.dp), tint = OnSurfaceVariant.copy(alpha = 0.5f))
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("No messages yet", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = Ink))
                            Text(
                                if (businessId <= 0L) "Sign in to your shop to start team chat."
                                else if (selectedPeer != null) "Start a private conversation with ${selectedPeer!!.name}."
                                else "Send a message to start the conversation with your team.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = OnSurfaceVariant
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().weight(1f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(
                            items = rows,
                            key = { row -> when (row) { is TeamChatRow.Header -> "h-${row.label}"; is TeamChatRow.Item -> "m-${row.message.id}-${row.message.remoteId}" } }
                        ) { row ->
                            when (row) {
                                is TeamChatRow.Header -> DateDivider(dateText = row.label)
                                is TeamChatRow.Item -> ChatBubbleWhatsAppStyle(
                                    message = row.message,
                                    timeLabel = timeFormat.format(Date(row.message.timestamp)),
                                    isOwnMessage = if (myUid > 0L && row.message.senderUserId > 0L) {
                                        row.message.senderUserId == myUid
                                    } else {
                                        row.message.senderRole.equals(activeRole, ignoreCase = true)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Subtle diagonal-grid commerce wallpaper: bag, tag, box and storefront outlines.
 */
@Composable
internal fun CommerceBackgroundCanvas(modifier: Modifier = Modifier) {
    val strokeColor = Forest.copy(alpha = 0.05f)
    Canvas(modifier = modifier) {
        val step = 96.dp.toPx()
        val iconSize = 26.dp.toPx()
        val stroke = Stroke(width = 1.6.dp.toPx())
        var rowIndex = 0
        var top = step * 0.5f
        while (top < size.height) {
            val offset = if (rowIndex % 2 == 0) 0f else step * 0.5f
            var left = step * 0.4f + offset
            var colIndex = 0
            while (left < size.width) {
                val kind = (rowIndex + colIndex) % 4
                val s = iconSize
                when (kind) {
                    0 -> { // shopping bag
                        drawRoundRect(strokeColor, Offset(left, top + s * 0.28f), Size(s * 0.85f, s * 0.72f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(5f, 5f), style = stroke)
                        drawArc(strokeColor, startAngle = 180f, sweepAngle = 180f, useCenter = false, topLeft = Offset(left + s * 0.24f, top + s * 0.04f), size = Size(s * 0.37f, s * 0.34f), style = stroke)
                    }
                    1 -> { // price tag
                        val p = androidx.compose.ui.graphics.Path().apply {
                            moveTo(left, top + s * 0.35f)
                            lineTo(left + s * 0.35f, top)
                            lineTo(left + s * 0.85f, top)
                            lineTo(left + s * 0.85f, top + s * 0.5f)
                            lineTo(left + s * 0.4f, top + s * 0.95f)
                            close()
                        }
                        drawPath(p, strokeColor, style = stroke)
                        drawCircle(strokeColor, radius = 2.2f, center = Offset(left + s * 0.64f, top + s * 0.2f))
                    }
                    2 -> { // parcel box
                        drawRect(strokeColor, Offset(left, top + s * 0.15f), Size(s * 0.8f, s * 0.75f), style = stroke)
                        drawLine(strokeColor, Offset(left, top + s * 0.42f), Offset(left + s * 0.8f, top + s * 0.42f), strokeWidth = stroke.width)
                        drawLine(strokeColor, Offset(left + s * 0.4f, top + s * 0.15f), Offset(left + s * 0.4f, top + s * 0.9f), strokeWidth = stroke.width)
                    }
                    else -> { // storefront
                        drawLine(strokeColor, Offset(left - s * 0.05f, top + s * 0.35f), Offset(left + s * 0.9f, top + s * 0.35f), strokeWidth = stroke.width)
                        drawRect(strokeColor, Offset(left + s * 0.05f, top + s * 0.35f), Size(s * 0.75f, s * 0.58f), style = stroke)
                        drawRect(strokeColor, Offset(left + s * 0.32f, top + s * 0.55f), Size(s * 0.2f, s * 0.38f), style = stroke)
                    }
                }
                left += step
                colIndex++
            }
            top += step * 0.85f
            rowIndex++
        }
    }
}

@Composable
private fun DateDivider(dateText: String) {
    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(12.dp), color = White, shadowElevation = 1.dp) {
            Text(
                text = dateText,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = OnSurfaceVariant)
            )
        }
    }
}

@Composable
private fun ChatBubbleWhatsAppStyle(
    message: ChatMessage,
    timeLabel: String,
    isOwnMessage: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = if (isOwnMessage) Arrangement.End else Arrangement.Start
    ) {
        Column(
            modifier = Modifier.widthIn(max = 290.dp).padding(horizontal = 4.dp),
            horizontalAlignment = if (isOwnMessage) Alignment.End else Alignment.Start
        ) {
            val bubbleShape = if (isOwnMessage) {
                RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 2.dp)
            } else {
                RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 2.dp, bottomEnd = 16.dp)
            }

            Card(
                shape = bubbleShape,
                colors = CardDefaults.cardColors(
                    containerColor = if (isOwnMessage) Forest else White
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    if (message.isBroadcast) {
                        Text(
                            "📢 Announcement",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, color = if (isOwnMessage) Amber else Forest, fontSize = 10.sp)
                        )
                    }
                    if (!isOwnMessage) {
                        Text(
                            text = message.senderLabel.ifBlank { message.senderRole.replaceFirstChar { it.uppercase() } },
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, color = if (isOwnMessage) White else Amber)
                        )
                    }

                    if (message.attachmentUrl.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        val isImage = message.attachmentType.startsWith("image/") ||
                            message.attachmentUrl.substringAfterLast('.', "").lowercase() in listOf("jpg", "jpeg", "png", "webp")
                        if (isImage) {
                            AsyncImage(
                                model = if (message.attachmentUrl.startsWith("http")) message.attachmentUrl else File(message.attachmentUrl),
                                contentDescription = message.attachmentName.ifBlank { "Photo" },
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 100.dp, max = 220.dp)
                                    .clip(RoundedCornerShape(10.dp))
                            )
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.InsertDriveFile, contentDescription = null, tint = if (isOwnMessage) White else Forest, modifier = Modifier.size(20.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    message.attachmentName.ifBlank { "Attachment" },
                                    style = MaterialTheme.typography.bodySmall.copy(color = if (isOwnMessage) White else Ink),
                                    maxLines = 2
                                )
                            }
                        }
                    }

                    if (message.text.isNotBlank() && message.text != message.attachmentName) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = message.text,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = if (isOwnMessage) White else Ink,
                                lineHeight = 20.sp
                            )
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Row(modifier = Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = timeLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                color = if (isOwnMessage) White.copy(alpha = 0.7f) else OnSurfaceVariant
                            )
                        )
                        if (isOwnMessage) {
                            Spacer(modifier = Modifier.width(4.dp))
                            val status = when {
                                message.pendingPush -> "…"
                                message.readAt != null -> "✓✓"
                                else -> "✓"
                            }
                            Text(
                                text = status,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = White.copy(alpha = 0.9f)
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatDateHeader(timestamp: Long, formatter: SimpleDateFormat): String {
    val msgCal = Calendar.getInstance().apply { timeInMillis = timestamp }
    val nowCal = Calendar.getInstance()

    return when {
        msgCal.get(Calendar.YEAR) == nowCal.get(Calendar.YEAR) &&
                msgCal.get(Calendar.DAY_OF_YEAR) == nowCal.get(Calendar.DAY_OF_YEAR) -> "Today"

        msgCal.get(Calendar.YEAR) == nowCal.get(Calendar.YEAR) &&
                msgCal.get(Calendar.DAY_OF_YEAR) == nowCal.get(Calendar.DAY_OF_YEAR) - 1 -> "Yesterday"

        else -> formatter.format(Date(timestamp))
    }
}
