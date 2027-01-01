package com.duka.phase3.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.SentimentSatisfiedAlt
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.duka.app.data.local.entity.ClientChatMessage
import com.duka.app.data.media.MediaStorage
import com.duka.app.data.repository.EmployeeRepository
import com.duka.app.ui.theme.Amber
import com.duka.app.ui.theme.Canvas
import com.duka.app.ui.theme.Clay
import com.duka.app.ui.theme.Forest
import com.duka.app.ui.theme.Ink
import com.duka.app.ui.theme.Mist
import com.duka.app.ui.theme.OnSurfaceVariant
import com.duka.app.ui.theme.White
import com.duka.app.ui.screens.CommerceBackgroundCanvas
import com.duka.phase3.chat.ClientChatService
import com.duka.phase3.data.Phase3Repository
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClientChatScreen(
    repository: Phase3Repository,
    service: ClientChatService,
    shopRemoteId: String,
    clientUserId: Long,
    senderRole: String,
    senderName: String,
    onBack: () -> Unit,
    mediaStorage: MediaStorage? = null,
    employeeRepository: EmployeeRepository? = null,
    isStaff: Boolean = senderRole != "client",
    shopPhone: String = "",
    initialProductRef: String = "",
    initialProductName: String = "",
    staffBusinessId: Long = 0L
) {
    val context = LocalContext.current
    val conversationId = remember(shopRemoteId, clientUserId) {
        service.conversationId(shopRemoteId, clientUserId)
    }
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    val sendState by service.sendState.collectAsState()

    val shop by repository.observeShop(shopRemoteId).collectAsState(initial = null)
    val shopName = shop?.name ?: "Shop"
    val effectivePhone = shopPhone.ifBlank { shop?.phone.orEmpty() }

    val messages by remember(conversationId, shopRemoteId) {
        service.observeConversationInShop(conversationId, shopRemoteId)
    }.collectAsState(initial = emptyList())
    val listState = rememberLazyListState()

    val assignedEmployeeId = messages.lastOrNull { it.assignedEmployeeId > 0L }?.assignedEmployeeId ?: 0L
    val resolvedAt = messages.maxOfOrNull { it.resolvedAt } ?: 0L
    val isResolved = resolvedAt > 0L
    val clientTitle = messages.lastOrNull { it.senderRole == "client" && it.senderLabel.isNotBlank() }?.senderLabel
        ?: "Client #$clientUserId"

    var shopEmployees by remember { mutableStateOf<List<Pair<Long, String>>>(emptyList()) }
    var assignMenuOpen by remember { mutableStateOf(false) }
    LaunchedEffect(employeeRepository, isStaff, staffBusinessId) {
        if (isStaff && employeeRepository != null && staffBusinessId > 0L) {
            shopEmployees = runCatching {
                employeeRepository.getEmployeesByBusinessOnce(staffBusinessId)
                    .filter { it.isActive }
                    .map { it.id to it.name }
            }.getOrDefault(emptyList())
        }
    }
    val assignedName = shopEmployees.firstOrNull { it.first == assignedEmployeeId }?.second

    LaunchedEffect(conversationId, shopRemoteId) {
        val job = service.startPolling(this, conversationId, shopRemoteId, clientUserId)
        try {
            job.join()
        } finally {
            job.cancel()
        }
    }

    LaunchedEffect(messages.size, isStaff) {
        if (messages.isNotEmpty()) {
            service.markConversationRead(conversationId, shopRemoteId, viewerIsStaff = isStaff)
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    data class PendingAttachment(val path: String, val name: String, val type: String)
    var pendingAttachment by remember { mutableStateOf<PendingAttachment?>(null) }
    var showProductContext by remember(initialProductName) { mutableStateOf(initialProductName.isNotBlank()) }
    var showEmojiBar by remember { mutableStateOf(false) }
    var typingNames by remember { mutableStateOf<List<String>>(emptyList()) }
    val quickEmojis = listOf("👍", "🛍️", "📦", "💰", "🧾", "✅", "📍", "👏")

    LaunchedEffect(conversationId, shopRemoteId) {
        while (true) {
            typingNames = runCatching { service.typingNames(conversationId, shopRemoteId) }.getOrDefault(emptyList())
            kotlinx.coroutines.delay(2_500)
        }
    }
    LaunchedEffect(input, conversationId, shopRemoteId) {
        if (input.isNotBlank()) {
            kotlinx.coroutines.delay(500)
            service.publishTyping(conversationId, shopRemoteId, senderName)
        }
    }
    var cameraFilePath by rememberSaveable { mutableStateOf("") }
    var galleryUriRaw by rememberSaveable { mutableStateOf("") }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) galleryUriRaw = uri.toString()
    }
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) galleryUriRaw = uri.toString()
    }

    LaunchedEffect(galleryUriRaw) {
        if (galleryUriRaw.isNotBlank() && mediaStorage != null) {
            val uri = Uri.parse(galleryUriRaw)
            galleryUriRaw = ""
            val stored = mediaStorage.persistFromUri(uri, "uploads")
            if (stored != null) {
                pendingAttachment = PendingAttachment(stored.localPath, stored.displayName, stored.mimeType)
            }
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val path = cameraFilePath
        if (success && path.isNotBlank() && File(path).exists()) {
            pendingAttachment = PendingAttachment(path, File(path).name, mediaStorage?.mimeForPath(path) ?: "image/jpeg")
        } else if (path.isNotBlank()) {
            File(path).delete()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && mediaStorage != null) {
            val f = mediaStorage.createCameraOutputFile("camera")
            cameraFilePath = f.absolutePath
            cameraLauncher.launch(FileProvider.getUriForFile(context, context.packageName + ".fileprovider", f))
        }
    }

    fun launchCamera() {
        if (mediaStorage == null) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            val f = mediaStorage.createCameraOutputFile("camera")
            cameraFilePath = f.absolutePath
            cameraLauncher.launch(FileProvider.getUriForFile(context, context.packageName + ".fileprovider", f))
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    Scaffold(
        containerColor = Canvas,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            if (isStaff) clientTitle else shopName,
                            color = White, fontSize = 17.sp, fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (isStaff) {
                                val assignedText = if (assignedEmployeeId > 0L) "Assigned to ${assignedName ?: "#$assignedEmployeeId"}" else "Unassigned"
                                "${if (isResolved) "Resolved" else "Open"} • $assignedText"
                            } else "Chat with $shopName",
                            color = White.copy(alpha = 0.8f), fontSize = 11.sp
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = White)
                    }
                },
                actions = {
                    if (effectivePhone.isNotBlank()) {
                        IconButton(onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$effectivePhone")))
                            }
                        }) {
                            Icon(Icons.Outlined.Phone, contentDescription = "Call", tint = White)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Forest)
            )
        },
        bottomBar = {
            Column(modifier = Modifier.background(White).imePadding()) {
                if (isStaff) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box {
                            TextButton(onClick = { assignMenuOpen = true }) {
                                Text(
                                    if (assignedEmployeeId > 0L) "Assigned: ${assignedName ?: "#$assignedEmployeeId"} ▾" else "Assign ▾",
                                    fontSize = 12.sp, color = Forest
                                )
                            }
                            DropdownMenu(expanded = assignMenuOpen, onDismissRequest = { assignMenuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text("Unassigned") },
                                    onClick = {
                                        assignMenuOpen = false
                                        scope.launch { service.assignConversation(conversationId, shopRemoteId, 0L) }
                                    }
                                )
                                shopEmployees.forEach { (id, name) ->
                                    DropdownMenuItem(
                                        text = { Text(name) },
                                        onClick = {
                                            assignMenuOpen = false
                                            scope.launch { service.assignConversation(conversationId, shopRemoteId, id) }
                                        }
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        OutlinedButton(
                            onClick = {
                                scope.launch { service.setConversationResolved(conversationId, shopRemoteId, !isResolved) }
                            }
                        ) {
                            Text(if (isResolved) "Reopen" else "Mark resolved", fontSize = 12.sp)
                        }
                    }
                }

                if (showProductContext && initialProductName.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp)
                            .background(Forest.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "About: $initialProductName",
                            color = Forest, fontSize = 12.sp, modifier = Modifier.weight(1f)
                        )
                        Icon(
                            Icons.Outlined.Close, contentDescription = "Dismiss product context",
                            tint = OnSurfaceVariant,
                            modifier = Modifier.size(16.dp).clickable { showProductContext = false }
                        )
                    }
                }

                if (typingNames.isNotEmpty()) {
                    Text(
                        "${typingNames.joinToString(", ")} typing…",
                        color = OnSurfaceVariant,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
                if (showEmojiBar) {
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
                                modifier = Modifier.clickable { input += emoji }.padding(4.dp)
                            )
                        }
                    }
                }

                pendingAttachment?.let { att ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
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
                            Icon(Icons.Outlined.InsertDriveFile, contentDescription = null, tint = Forest)
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(att.name, fontSize = 12.sp, color = Forest, modifier = Modifier.weight(1f), maxLines = 1)
                        Icon(
                            Icons.Outlined.Close, contentDescription = "Remove",
                            tint = OnSurfaceVariant,
                            modifier = Modifier.size(18.dp).clickable { pendingAttachment = null }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = {
                        galleryLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }, enabled = mediaStorage != null) {
                        Icon(Icons.Outlined.AttachFile, contentDescription = "Attach photo", tint = OnSurfaceVariant)
                    }
                    IconButton(onClick = { fileLauncher.launch("*/*") }, enabled = mediaStorage != null) {
                        Icon(Icons.Outlined.InsertDriveFile, contentDescription = "Attach file", tint = OnSurfaceVariant)
                    }
                    IconButton(onClick = { launchCamera() }, enabled = mediaStorage != null) {
                        Icon(Icons.Outlined.PhotoCamera, contentDescription = "Camera", tint = OnSurfaceVariant)
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Message…", color = OnSurfaceVariant) },
                        maxLines = 3,
                        shape = RoundedCornerShape(20.dp),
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
                            unfocusedBorderColor = Mist
                        )
                    )
                    IconButton(
                        enabled = input.isNotBlank() || pendingAttachment != null,
                        onClick = {
                            val text = input.trim()
                            val att = pendingAttachment
                            if (text.isNotEmpty() || att != null) {
                                input = ""
                                pendingAttachment = null
                                scope.launch {
                                    service.sendMessage(
                                        conversationId = conversationId,
                                        shopRemoteId = shopRemoteId,
                                        clientUserId = clientUserId,
                                        senderRole = if (isStaff) senderRole else "client",
                                        senderLabel = senderName,
                                        text = text,
                                        attachmentUrl = att?.path ?: "",
                                        attachmentName = att?.name ?: "",
                                        attachmentType = att?.type ?: "",
                                        productRef = if (showProductContext) initialProductRef else "",
                                        productName = if (showProductContext) initialProductName else ""
                                    )
                                }
                            }
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send", tint = Forest)
                    }
                }
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            sendState.lastError?.let { errorText ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Clay.copy(alpha = 0.12f))
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        errorText,
                        modifier = Modifier.weight(1f),
                        color = Clay,
                        fontSize = 12.sp
                    )
                    TextButton(onClick = {
                        scope.launch {
                            service.retryPending(conversationId, shopRemoteId)
                            service.pullMessages(conversationId, shopRemoteId)
                        }
                    }) {
                        Text("Retry", color = Clay, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            CommerceBackgroundCanvas(modifier = Modifier.fillMaxSize())
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (messages.isEmpty()) {
                    item {
                        Text(
                            if (isStaff) "No messages in this conversation yet."
                            else "Say hello — your message goes to this shop's team.",
                            color = OnSurfaceVariant, fontSize = 13.sp
                        )
                    }
                }
                items(messages, key = { it.remoteId.ifEmpty { "local-${it.timestamp}" } }) { msg ->
                    if (msg.senderRole == "system") {
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Surface(shape = RoundedCornerShape(12.dp), color = Mist.copy(alpha = 0.4f)) {
                                Text(
                                    msg.text,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    fontSize = 11.sp, color = OnSurfaceVariant
                                )
                            }
                        }
                    } else {
                        val isMine = if (isStaff) msg.senderRole != "client" else msg.senderRole == "client"
                        ChatBubble(msg, isMine = isMine)
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun ChatBubble(msg: ClientChatMessage, isMine: Boolean) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (isMine) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 280.dp)
                .background(
                    if (isMine) Forest else White,
                    RoundedCornerShape(
                        topStart = 14.dp, topEnd = 14.dp,
                        bottomStart = if (isMine) 14.dp else 4.dp,
                        bottomEnd = if (isMine) 4.dp else 14.dp
                    )
                )
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Text(
                if (isMine) "You" else msg.senderLabel.ifBlank { if (msg.senderRole == "client") "Client" else "Shop" },
                color = if (isMine) White.copy(alpha = 0.85f) else Amber,
                fontSize = 11.sp, fontWeight = FontWeight.Bold
            )
            if (msg.productName.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Surface(shape = RoundedCornerShape(6.dp), color = if (isMine) White.copy(alpha = 0.18f) else Forest.copy(alpha = 0.08f)) {
                    Text(
                        "Re: ${msg.productName}",
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        fontSize = 11.sp,
                        color = if (isMine) White else Forest
                    )
                }
            }
            if (msg.attachmentUrl.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                val isImage = msg.attachmentType.startsWith("image/") ||
                    msg.attachmentUrl.substringAfterLast('.', "").lowercase() in listOf("jpg", "jpeg", "png", "webp")
                if (isImage) {
                    AsyncImage(
                        model = if (msg.attachmentUrl.startsWith("http")) msg.attachmentUrl else File(msg.attachmentUrl),
                        contentDescription = msg.attachmentName.ifBlank { "Image" },
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 210.dp).clip(RoundedCornerShape(8.dp))
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.InsertDriveFile, contentDescription = null, tint = if (isMine) White else Forest, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(msg.attachmentName.ifBlank { "File" }, color = if (isMine) White else Ink, fontSize = 12.sp, maxLines = 2)
                    }
                }
            }
            if (msg.text.isNotBlank() && msg.text != msg.attachmentName) {
                Spacer(Modifier.height(4.dp))
                Text(msg.text, color = if (isMine) White else Ink, fontSize = 14.sp)
            }
            Spacer(Modifier.height(2.dp))
            Text(
                formatTime(msg.timestamp) + if (isMine) {
                    when {
                        msg.pendingPush -> " · Pending"
                        msg.readAt > 0L -> " · Read"
                        else -> " · Sent"
                    }
                } else "",
                color = if (isMine) White.copy(alpha = 0.7f) else OnSurfaceVariant,
                fontSize = 10.sp,
                modifier = Modifier.align(Alignment.End)
            )
        }
    }
}
