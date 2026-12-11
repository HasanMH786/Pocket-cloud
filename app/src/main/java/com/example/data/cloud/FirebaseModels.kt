package com.example.data.cloud

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val photoUrl: String? = null,
    val defaultServerCode: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class NetworkNode(
    @DocumentId val id: String = "",
    val ownerUid: String = "",
    val ownerName: String = "",
    val deviceName: String = "",
    val serverCode: String = "",
    val localIp: String = "",
    val port: Long = 8421L,
    val relayUrl: String = "",
    val online: Boolean = false,
    val batteryPct: Long = 100L,
    val thermalStatus: String = "Nominal",
    val sharedCount: Long = 0L,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class NodeDirectoryEntry(
    @DocumentId val id: String = "",
    val ownerUid: String = "",
    val ownerName: String = "",
    val deviceName: String = "",
    val serverCode: String = "",
    val localIp: String = "",
    val port: Long = 8421L,
    val relayUrl: String = "",
    val online: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class LinkedNode(
    @DocumentId val id: String = "",
    val ownerUid: String = "",
    val serverCode: String = "",
    val displayName: String = "",
    val host: String = "",
    val port: Long = 8421L,
    val relayUrl: String = "",
    val transport: String = "LAN",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class HubPost(
    @DocumentId val id: String = "",
    val authorUid: String = "",
    val authorName: String = "",
    val message: String = "",
    val attachedServerCode: String? = null,
    val attachedFileName: String? = null,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class WatchProgress(
    @DocumentId val id: String = "",
    val mediaKey: String = "",
    val title: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudActivityLog(
    @DocumentId val id: String = "",
    val eventType: String = "",
    val actorLabel: String = "",
    val detail: String = "",
    val bytesTransferred: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null
)
