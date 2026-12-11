package com.example.ui.files

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.fragment.app.FragmentActivity
import coil.compose.AsyncImage
import com.example.data.local.LockedEntryEntity
import com.example.data.local.SharedFolderEntity
import com.example.server.SecurityLockManager
import com.example.server.ServerRuntimeState
import com.example.server.formatByteSize
import com.example.ui.components.PocketCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.LocalPocketCloudExtras
import com.example.ui.theme.StatusLockedRed
import com.example.ui.theme.StatusOnlineGreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class VaultFileItem(
    val uriString: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val mimeType: String,
    val lastModifiedMs: Long
)

private tailrec fun Context?.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilesVaultScreen(
    serverState: ServerRuntimeState,
    sharedFolders: List<SharedFolderEntity>,
    lockedEntries: List<LockedEntryEntity>,
    unlockedTargets: Set<String>,
    movieCount: Int,
    trackCount: Int,
    onPickSharedFolder: (Uri) -> Unit,
    onOpenPdf: (title: String, uriString: String) -> Unit,
    onOpenVideo: (title: String, uriString: String) -> Unit,
    onShareNearby: (Uri, String) -> Unit,
    onLockItem: (targetUri: String, displayName: String, lockType: String, secret: String) -> Unit,
    onUnlockWithSecret: (LockedEntryEntity, String) -> Boolean,
    onMarkBiometricUnlocked: (targetUri: String, displayName: String) -> Unit,
    onRemoveLock: (String) -> Unit
) {
    val context = LocalContext.current
    val extras = LocalPocketCloudExtras.current

    var activeFolder by remember { mutableStateOf<SharedFolderEntity?>(null) }
    var folderChildren by remember { mutableStateOf<List<VaultFileItem>>(emptyList()) }
    var loadingChildren by remember { mutableStateOf(false) }

    var previewImageItem by remember { mutableStateOf<VaultFileItem?>(null) }
    var pendingUnlockEntry by remember { mutableStateOf<LockedEntryEntity?>(null) }
    var pendingUnlockAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var unlockInput by remember { mutableStateOf("") }
    var unlockError by remember { mutableStateOf<String?>(null) }

    var lockConfigTarget by remember { mutableStateOf<Pair<String, String>?>(null) } // uri to displayName
    var selectedLockType by remember { mutableStateOf("PIN") }
    var lockSecretInput by remember { mutableStateOf("") }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) onPickSharedFolder(uri)
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val doc = DocumentFile.fromSingleUri(context, uri)
            val name = doc?.name ?: "Shared Photo"
            previewImageItem = VaultFileItem(
                uriString = uri.toString(),
                name = name,
                isDirectory = false,
                sizeBytes = doc?.length() ?: 0L,
                mimeType = context.contentResolver.getType(uri) ?: "image/*",
                lastModifiedMs = doc?.lastModified() ?: System.currentTimeMillis()
            )
        }
    }

    val documentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val doc = DocumentFile.fromSingleUri(context, uri)
            val name = doc?.name ?: "Document"
            val mime = context.contentResolver.getType(uri).orEmpty()
            if (name.endsWith(".pdf", true) || mime.contains("pdf")) {
                onOpenPdf(name, uri.toString())
            } else if (mime.startsWith("video/")) {
                onOpenVideo(name, uri.toString())
            } else {
                previewImageItem = VaultFileItem(
                    uriString = uri.toString(),
                    name = name,
                    isDirectory = false,
                    sizeBytes = doc?.length() ?: 0L,
                    mimeType = mime,
                    lastModifiedMs = doc?.lastModified() ?: System.currentTimeMillis()
                )
            }
        }
    }

    LaunchedEffect(activeFolder) {
        val folder = activeFolder ?: run {
            folderChildren = emptyList()
            return@LaunchedEffect
        }
        loadingChildren = true
        folderChildren = withContext(Dispatchers.IO) {
            val tree = DocumentFile.fromTreeUri(context, Uri.parse(folder.uriString))
            tree?.listFiles()?.map { doc ->
                VaultFileItem(
                    uriString = doc.uri.toString(),
                    name = doc.name ?: "Unnamed",
                    isDirectory = doc.isDirectory,
                    sizeBytes = doc.length(),
                    mimeType = doc.type ?: "",
                    lastModifiedMs = doc.lastModified()
                )
            }?.sortedWith(compareByDescending<VaultFileItem> { it.isDirectory }.thenBy { it.name.lowercase() })
                .orEmpty()
        }
        loadingChildren = false
    }

    BackHandler(enabled = activeFolder != null || previewImageItem != null) {
        when {
            previewImageItem != null -> previewImageItem = null
            activeFolder != null -> activeFolder = null
        }
    }

    fun guardAccess(targetUri: String, onGranted: () -> Unit) {
        val entry = lockedEntries.firstOrNull { it.targetUri == targetUri }
        if (entry == null || unlockedTargets.contains(targetUri)) {
            onGranted()
            return
        }
        if (entry.lockType == "BIOMETRIC") {
            val activity = context.findFragmentActivity()
            if (activity != null && SecurityLockManager.canUseBiometrics(activity)) {
                SecurityLockManager.promptBiometricUnlock(
                    activity = activity,
                    title = "Unlock ${entry.displayName}",
                    subtitle = "Verify identity to view private vault item",
                    onSuccess = {
                        onMarkBiometricUnlocked(entry.targetUri, entry.displayName)
                        onGranted()
                    },
                    onError = { err ->
                        unlockError = err
                        pendingUnlockEntry = entry
                        pendingUnlockAction = onGranted
                    }
                )
                return
            }
        }
        unlockError = null
        unlockInput = ""
        pendingUnlockEntry = entry
        pendingUnlockAction = onGranted
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = activeFolder?.displayName ?: "Files & Vault",
                subtitle = if (activeFolder != null) {
                    "${folderChildren.size} items in folder"
                } else {
                    "Encrypted shared folders, PDFs & storage"
                },
                trailing = {
                    if (activeFolder != null) {
                        OutlinedButton(
                            onClick = { activeFolder = null },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("files_back_folder_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("All Folders")
                        }
                    } else {
                        OutlinedButton(
                            onClick = { folderPicker.launch(null) },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("add_shared_folder_button")
                        ) {
                            Icon(Icons.Filled.CreateNewFolder, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Add Folder")
                        }
                    }
                }
            )
        }

        if (activeFolder == null) {
            // Google Files style storage & category card
            item {
                val usedBytes = (serverState.totalStorageBytes - serverState.freeStorageBytes).coerceAtLeast(0L)
                val usedFraction = if (serverState.totalStorageBytes > 0L) {
                    (usedBytes.toFloat() / serverState.totalStorageBytes.toFloat()).coerceIn(0f, 1f)
                } else 0f

                PocketCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Internal & Shared Storage", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${serverState.freeStorageLabel} free of ${serverState.totalStorageLabel}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        StatusPill(
                            label = "${lockedEntries.size} Locked",
                            dotColor = if (lockedEntries.isNotEmpty()) StatusLockedRed else StatusOnlineGreen
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { usedFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp))
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CategoryPill(Icons.Filled.Movie, "$movieCount Movies", Modifier.weight(1f))
                        CategoryPill(Icons.Filled.AudioFile, "$trackCount Tracks", Modifier.weight(1f))
                        CategoryPill(Icons.Filled.Folder, "${sharedFolders.size} Folders", Modifier.weight(1f))
                    }
                }
            }

            // Quick Native Pickers (Zero-permission Photo Picker & PDF/Document Opener)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("photo_picker_button")
                    ) {
                        Icon(Icons.Filled.PhotoLibrary, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Photos")
                    }
                    OutlinedButton(
                        onClick = {
                            documentPicker.launch(arrayOf("application/pdf", "image/*", "video/*", "text/*"))
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("open_pdf_doc_button")
                    ) {
                        Icon(Icons.Filled.PictureAsPdf, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Open PDF / File")
                    }
                }
            }

            item {
                SectionHeader(
                    title = "Shared Folders",
                    subtitle = "Tap folder to browse or lock icon to hide from guests"
                )
            }

            if (sharedFolders.isEmpty()) {
                item {
                    PocketCard {
                        Text("No shared folders added yet.", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Tap 'Add Folder' above to expose any device or SD card folder over HTTP, Nearby, and Web Portal.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = { folderPicker.launch(null) },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Grant Folder Access")
                        }
                    }
                }
            } else {
                items(sharedFolders, key = { it.uriString }) { folder ->
                    val lockEntry = lockedEntries.firstOrNull { it.targetUri == folder.uriString }
                    val isUnlocked = unlockedTargets.contains(folder.uriString)
                    PocketCard(
                        onClick = {
                            guardAccess(folder.uriString) {
                                activeFolder = folder
                            }
                        }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (lockEntry != null && !isUnlocked) Icons.Filled.Lock else Icons.Filled.Folder,
                                    contentDescription = null,
                                    tint = if (lockEntry != null) StatusLockedRed else MaterialTheme.colorScheme.primary
                                )
                                Column {
                                    Text(folder.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${folder.category} • ${folder.itemCount} items" +
                                            if (lockEntry != null) " • ${lockEntry.lockType} Locked" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    if (lockEntry != null) {
                                        guardAccess(folder.uriString) {
                                            lockConfigTarget = folder.uriString to folder.displayName
                                        }
                                    } else {
                                        lockConfigTarget = folder.uriString to folder.displayName
                                    }
                                },
                                modifier = Modifier.testTag("lock_folder_${folder.displayName}")
                            ) {
                                Icon(
                                    imageVector = if (lockEntry != null) Icons.Filled.Lock else Icons.Filled.LockOpen,
                                    contentDescription = "Manage lock",
                                    tint = if (lockEntry != null) StatusLockedRed else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        } else {
            if (loadingChildren) {
                item {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            } else if (folderChildren.isEmpty()) {
                item {
                    PocketCard {
                        Text("Folder is empty", style = MaterialTheme.typography.titleMedium)
                    }
                }
            } else {
                items(folderChildren, key = { it.uriString }) { file ->
                    val lockEntry = lockedEntries.firstOrNull { it.targetUri == file.uriString }
                    val isUnlocked = unlockedTargets.contains(file.uriString)
                    val fileIcon = when {
                        file.isDirectory -> Icons.Filled.Folder
                        file.name.endsWith(".pdf", true) -> Icons.Filled.PictureAsPdf
                        file.mimeType.startsWith("video/") -> Icons.Filled.VideoFile
                        file.mimeType.startsWith("image/") -> Icons.Filled.Image
                        else -> Icons.Filled.Description
                    }
                    PocketCard(
                        onClick = {
                            guardAccess(file.uriString) {
                                when {
                                    file.name.endsWith(".pdf", true) || file.mimeType.contains("pdf") ->
                                        onOpenPdf(file.name, file.uriString)
                                    file.mimeType.startsWith("video/") ->
                                        onOpenVideo(file.name, file.uriString)
                                    else ->
                                        previewImageItem = file
                                }
                            }
                        }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    fileIcon,
                                    contentDescription = null,
                                    tint = if (lockEntry != null && !isUnlocked) StatusLockedRed else MaterialTheme.colorScheme.primary
                                )
                                Column {
                                    Text(file.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${formatByteSize(file.sizeBytes)} • ${DateFormat.format("MMM dd, HH:mm", file.lastModifiedMs)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Row {
                                IconButton(
                                    onClick = { onShareNearby(Uri.parse(file.uriString), file.name) },
                                    modifier = Modifier.testTag("share_nearby_file_button")
                                ) {
                                    Icon(Icons.Filled.Share, contentDescription = "Send via Nearby")
                                }
                                IconButton(
                                    onClick = { lockConfigTarget = file.uriString to file.name }
                                ) {
                                    Icon(
                                        if (lockEntry != null) Icons.Filled.Lock else Icons.Filled.LockOpen,
                                        contentDescription = "Lock file",
                                        tint = if (lockEntry != null) StatusLockedRed else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Unlock Prompt Dialog
    pendingUnlockEntry?.let { entry ->
        AlertDialog(
            onDismissRequest = {
                pendingUnlockEntry = null
                pendingUnlockAction = null
            },
            title = { Text("Unlock ${entry.displayName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "This item is protected (${entry.lockType}) and hidden from network guests.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = unlockInput,
                        onValueChange = { unlockInput = it; unlockError = null },
                        label = { Text("Enter PIN or Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("vault_unlock_secret_input")
                    )
                    unlockError?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (onUnlockWithSecret(entry, unlockInput)) {
                            val act = pendingUnlockAction
                            pendingUnlockEntry = null
                            pendingUnlockAction = null
                            act?.invoke()
                        } else {
                            unlockError = "Incorrect PIN/Password."
                        }
                    },
                    modifier = Modifier.testTag("vault_unlock_confirm_button")
                ) {
                    Text("Unlock")
                }
            },
            dismissButton = {
                Row {
                    val activity = context.findFragmentActivity()
                    if (activity != null && SecurityLockManager.canUseBiometrics(activity)) {
                        TextButton(
                            onClick = {
                                SecurityLockManager.promptBiometricUnlock(
                                    activity = activity,
                                    title = "Unlock ${entry.displayName}",
                                    subtitle = "Use device biometric or credential",
                                    onSuccess = {
                                        onMarkBiometricUnlocked(entry.targetUri, entry.displayName)
                                        val act = pendingUnlockAction
                                        pendingUnlockEntry = null
                                        pendingUnlockAction = null
                                        act?.invoke()
                                    },
                                    onError = { unlockError = it }
                                )
                            }
                        ) {
                            Icon(Icons.Filled.Fingerprint, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Biometric")
                        }
                    }
                    TextButton(onClick = {
                        pendingUnlockEntry = null
                        pendingUnlockAction = null
                    }) {
                        Text("Cancel")
                    }
                }
            }
        )
    }

    // Lock Configuration Dialog
    lockConfigTarget?.let { (targetUri, targetName) ->
        val existing = lockedEntries.firstOrNull { it.targetUri == targetUri }
        AlertDialog(
            onDismissRequest = { lockConfigTarget = null },
            title = { Text(if (existing != null) "Vault Lock: $targetName" else "Lock $targetName") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Locked folders & files are hidden from Guest portal sessions and encrypted from snooping.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("PIN", "PASSWORD", "BIOMETRIC").forEach { mode ->
                            FilterChip(
                                selected = selectedLockType == mode,
                                onClick = { selectedLockType = mode },
                                label = { Text(mode) }
                            )
                        }
                    }
                    if (selectedLockType != "BIOMETRIC") {
                        OutlinedTextField(
                            value = lockSecretInput,
                            onValueChange = { lockSecretInput = it },
                            label = { Text(if (selectedLockType == "PIN") "Custom PIN (blank = Admin PIN)" else "Password") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onLockItem(targetUri, targetName, selectedLockType, lockSecretInput)
                        lockSecretInput = ""
                        lockConfigTarget = null
                    },
                    modifier = Modifier.testTag("save_vault_lock_button")
                ) {
                    Text(if (existing != null) "Update Lock" else "Lock Item")
                }
            },
            dismissButton = {
                Row {
                    if (existing != null) {
                        TextButton(
                            onClick = {
                                onRemoveLock(targetUri)
                                lockConfigTarget = null
                            }
                        ) {
                            Text("Remove Lock", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    TextButton(onClick = { lockConfigTarget = null }) {
                        Text("Close")
                    }
                }
            }
        )
    }

    // File / Image Preview Bottom Sheet
    previewImageItem?.let { item ->
        ModalBottomSheet(
            onDismissRequest = { previewImageItem = null },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(item.name, style = MaterialTheme.typography.titleLarge)
                Text(
                    "${item.mimeType.ifBlank { "File" }} • ${formatByteSize(item.sizeBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (item.mimeType.startsWith("image/") ||
                    item.name.endsWith(".jpg", true) ||
                    item.name.endsWith(".png", true) ||
                    item.name.endsWith(".webp", true)
                ) {
                    AsyncImage(
                        model = Uri.parse(item.uriString),
                        contentDescription = item.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(extras.elevatedSurface)
                    )
                }
                Button(
                    onClick = {
                        onShareNearby(Uri.parse(item.uriString), item.name)
                        previewImageItem = null
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.Share, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Send via Nearby Connections")
                }
            }
        }
    }
}

@Composable
private fun CategoryPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier
) {
    val extras = LocalPocketCloudExtras.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(extras.elevatedSurface)
            .border(1.dp, extras.hairlineBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
