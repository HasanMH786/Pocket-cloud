package com.example.data.cloud

import android.content.Context
import android.os.Build
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class FirebaseHubRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    suspend fun upsertUserProfile(displayName: String, photoUrl: String?, defaultServerCode: String): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val path = "users/$uid"
        return try {
            val docRef = db.collection("users").document(uid)
            val existing = docRef.get().await()
            val safeName = displayName.trim().ifBlank { "PocketCloud Host" }.take(80)
            val safeCode = defaultServerCode.trim().uppercase().take(16)
            if (existing.exists()) {
                val updates = mutableMapOf<String, Any>(
                    "displayName" to safeName,
                    "defaultServerCode" to safeCode,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (!photoUrl.isNullOrBlank()) {
                    updates["photoUrl"] = photoUrl.take(500)
                }
                docRef.update(updates).await()
            } else {
                val payload = mutableMapOf<String, Any>(
                    "userId" to uid,
                    "displayName" to safeName,
                    "defaultServerCode" to safeCode,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (!photoUrl.isNullOrBlank()) {
                    payload["photoUrl"] = photoUrl.take(500)
                }
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    fun observeHubNodes(userId: String): Flow<List<NetworkNode>> = flow {
        val path = "nodes"
        emitAll(
            db.collection(path)
                .whereArrayContains("memberUids", userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(NetworkNode::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.updatedAt?.seconds ?: 0L }
                }
                .catch { error ->
                    handleFlowStreamError(error, OperationType.LIST, path, userId)
                    throw error
                }
        )
    }

    fun observeLinkedNodes(userId: String): Flow<List<LinkedNode>> = flow {
        val path = "users/$userId/linked_nodes"
        emitAll(
            db.collection("users").document(userId).collection("linked_nodes")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(LinkedNode::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.updatedAt?.seconds ?: 0L }
                }
                .catch { error ->
                    handleFlowStreamError(error, OperationType.LIST, path, userId)
                    throw error
                }
        )
    }

    fun observeHubPosts(userId: String): Flow<List<HubPost>> = flow {
        val path = "hub_posts"
        emitAll(
            db.collection(path)
                .whereArrayContains("memberUids", userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(HubPost::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.createdAt?.seconds ?: 0L }
                }
                .catch { error ->
                    handleFlowStreamError(error, OperationType.LIST, path, userId)
                    throw error
                }
        )
    }

    fun observeWatchProgress(userId: String): Flow<List<WatchProgress>> = flow {
        val path = "users/$userId/watch_progress"
        emitAll(
            db.collection("users").document(userId).collection("watch_progress")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(WatchProgress::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.updatedAt?.seconds ?: 0L }
                }
                .catch { error ->
                    handleFlowStreamError(error, OperationType.LIST, path, userId)
                    throw error
                }
        )
    }

    suspend fun publishNodeStatus(
        serverCode: String,
        localIp: String,
        port: Int,
        relayUrl: String,
        online: Boolean,
        batteryPct: Int,
        thermalStatus: String,
        sharedCount: Int,
        extraMemberUids: List<String> = emptyList()
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val ownerName = (auth.currentUser?.displayName ?: "PocketCloud Host").trim().take(80).ifBlank { "Host" }
        val deviceName = Build.MODEL.ifBlank { "Android Node" }.take(80)
        val safeCode = serverCode.trim().uppercase().take(16)
        val safeIp = localIp.ifBlank { "127.0.0.1" }.take(64)
        val safeThermal = thermalStatus.ifBlank { "Nominal" }.take(32)
        val members = (listOf(uid) + extraMemberUids).distinct().take(25)
        val nodePath = "nodes/$uid"
        val dirPath = "node_directory/$safeCode"

        return try {
            val nodeRef = db.collection("nodes").document(uid)
            val existingNode = nodeRef.get().await()
            if (existingNode.exists()) {
                nodeRef.update(
                    mapOf(
                        "ownerName" to ownerName,
                        "deviceName" to deviceName,
                        "serverCode" to safeCode,
                        "localIp" to safeIp,
                        "port" to port.toLong(),
                        "relayUrl" to relayUrl.take(300),
                        "online" to online,
                        "batteryPct" to batteryPct.coerceIn(0, 100).toLong(),
                        "thermalStatus" to safeThermal,
                        "sharedCount" to sharedCount.coerceAtLeast(0).toLong(),
                        "memberUids" to members,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                nodeRef.set(
                    mapOf(
                        "ownerUid" to uid,
                        "ownerName" to ownerName,
                        "deviceName" to deviceName,
                        "serverCode" to safeCode,
                        "localIp" to safeIp,
                        "port" to port.toLong(),
                        "relayUrl" to relayUrl.take(300),
                        "online" to online,
                        "batteryPct" to batteryPct.coerceIn(0, 100).toLong(),
                        "thermalStatus" to safeThermal,
                        "sharedCount" to sharedCount.coerceAtLeast(0).toLong(),
                        "memberUids" to members,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            val dirRef = db.collection("node_directory").document(safeCode)
            val existingDir = dirRef.get().await()
            if (existingDir.exists()) {
                dirRef.update(
                    mapOf(
                        "ownerName" to ownerName,
                        "deviceName" to deviceName,
                        "localIp" to safeIp,
                        "port" to port.toLong(),
                        "relayUrl" to relayUrl.take(300),
                        "online" to online,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                dirRef.set(
                    mapOf(
                        "ownerUid" to uid,
                        "ownerName" to ownerName,
                        "deviceName" to deviceName,
                        "serverCode" to safeCode,
                        "localIp" to safeIp,
                        "port" to port.toLong(),
                        "relayUrl" to relayUrl.take(300),
                        "online" to online,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "$nodePath | $dirPath")
            Result.failure(e)
        }
    }

    suspend fun resolveServerCode(serverCode: String): Result<NodeDirectoryEntry?> {
        val code = serverCode.trim().uppercase()
        val path = "node_directory/$code"
        return try {
            requireUserId()
            require(code.length in 4..16) { "Server code must be 4-16 characters." }
            val snap = db.collection("node_directory").document(code).get().await()
            val entry = if (snap.exists()) {
                snap.toObject(NodeDirectoryEntry::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            } else null
            Result.success(entry)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    suspend fun saveLinkedNode(
        nodeId: String,
        serverCode: String,
        displayName: String,
        host: String,
        port: Int,
        relayUrl: String,
        transport: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val safeId = nodeId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(128).ifBlank { "peer_${System.currentTimeMillis()}" }
        val path = "users/$uid/linked_nodes/$safeId"
        return try {
            val docRef = db.collection("users").document(uid).collection("linked_nodes").document(safeId)
            val existing = docRef.get().await()
            val safeCode = serverCode.trim().uppercase().ifBlank { "PC-PEER" }.take(16)
            val safeName = displayName.trim().ifBlank { "Peer Node" }.take(80)
            val safeHost = host.trim().ifBlank { "127.0.0.1" }.take(200)
            if (existing.exists()) {
                docRef.update(
                    mapOf(
                        "serverCode" to safeCode,
                        "displayName" to safeName,
                        "host" to safeHost,
                        "port" to port.coerceIn(1, 65535).toLong(),
                        "relayUrl" to relayUrl.take(300),
                        "transport" to transport.take(32),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "ownerUid" to uid,
                        "serverCode" to safeCode,
                        "displayName" to safeName,
                        "host" to safeHost,
                        "port" to port.coerceIn(1, 65535).toLong(),
                        "relayUrl" to relayUrl.take(300),
                        "transport" to transport.take(32),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun createHubPost(
        message: String,
        attachedServerCode: String?,
        attachedFileName: String?
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val authorName = (auth.currentUser?.displayName ?: "Host").trim().take(80).ifBlank { "Host" }
        val path = "hub_posts"
        return try {
            val cleanMsg = message.trim().take(500)
            require(cleanMsg.isNotEmpty()) { "Message cannot be empty" }
            val docRef = db.collection(path).document()
            val payload = mutableMapOf<String, Any?>(
                "authorUid" to uid,
                "authorName" to authorName,
                "message" to cleanMsg,
                "attachedServerCode" to attachedServerCode?.trim()?.take(20)?.takeIf { it.isNotEmpty() },
                "attachedFileName" to attachedFileName?.trim()?.take(160)?.takeIf { it.isNotEmpty() },
                "memberUids" to listOf(uid),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null } as Map<String, Any>
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun syncWatchProgress(
        mediaKey: String,
        title: String,
        positionMs: Long,
        durationMs: Long
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
        val safeId = mediaKey.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(128)
        val path = "users/$uid/watch_progress/$safeId"
        return try {
            val docRef = db.collection("users").document(uid).collection("watch_progress").document(safeId)
            val existing = docRef.get().await()
            if (existing.exists()) {
                docRef.update(
                    mapOf(
                        "title" to title.take(200),
                        "positionMs" to positionMs.coerceAtLeast(0L),
                        "durationMs" to durationMs.coerceAtLeast(0L),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "mediaKey" to mediaKey.take(200),
                        "title" to title.take(200),
                        "positionMs" to positionMs.coerceAtLeast(0L),
                        "durationMs" to durationMs.coerceAtLeast(0L),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    private fun handleFlowStreamError(
        error: Throwable,
        operationType: OperationType,
        path: String,
        expectedUid: String
    ) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == expectedUid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
    }
}
