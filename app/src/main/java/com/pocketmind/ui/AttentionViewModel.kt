package com.pocketmind.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pocketmind.data.AttentionItemEntity
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AttentionViewModel(application: Application) : AndroidViewModel(application) {
    private val dao = PocketMindDatabase.get(application).dao()
    private val _items = MutableStateFlow<List<AttentionItemEntity>>(emptyList())
    val items = _items.asStateFlow()

    init {
        viewModelScope.launch { dao.observeAllAttentionItems().collect { _items.value = it } }
    }

    fun approve(item: AttentionItemEntity) = update(item, AttentionItemEntity.STATUS_APPROVED)
    fun dismiss(item: AttentionItemEntity) = update(item, AttentionItemEntity.STATUS_DISMISSED)
    fun complete(item: AttentionItemEntity) = update(item, AttentionItemEntity.STATUS_COMPLETED)

    private fun update(item: AttentionItemEntity, status: String) {
        viewModelScope.launch {
            dao.updateAttentionStatus(item.id, status, item.userNote, System.currentTimeMillis())
        }
    }
}
