package com.duka.app.data.repository

import com.duka.app.data.local.dao.ChatMessageDao
import com.duka.app.data.local.entity.ChatMessage
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ChatRepository @Inject constructor(
    private val chatMessageDao: ChatMessageDao
) {
    suspend fun sendMessage(message: ChatMessage): Long = chatMessageDao.insert(message)
    fun getMessages(businessId: Long): Flow<List<ChatMessage>> =
        chatMessageDao.getMessagesByBusiness(businessId)
    fun getMessagesForMember(businessId: Long, memberKey: String): Flow<List<ChatMessage>> =
        chatMessageDao.getMessagesForMember(businessId, memberKey)
    suspend fun getPendingPush(businessId: Long): List<ChatMessage> =
        chatMessageDao.getPendingPush(businessId)
    suspend fun getAllByBusinessOnce(businessId: Long): List<ChatMessage> =
        chatMessageDao.getAllByBusinessOnce(businessId)
    suspend fun getByRemoteId(remoteId: String): ChatMessage? =
        chatMessageDao.getByRemoteId(remoteId)
    suspend fun confirmPush(localId: Long, remoteId: String) =
        chatMessageDao.confirmPush(localId, remoteId)
    suspend fun markIncomingRead(businessId: Long, memberKey: String, now: Long = System.currentTimeMillis()) =
        chatMessageDao.markIncomingRead(businessId, memberKey, now)
    suspend fun deleteClientMessages(businessId: Long) =
        chatMessageDao.deleteClientMessages(businessId)
}
