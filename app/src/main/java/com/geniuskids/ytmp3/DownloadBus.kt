package com.geniuskids.ytmp3

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class DlState(
    val running: Boolean = false,
    val title: String = "",
    val progress: Int = -1,          // -1 = غير محدد
    val status: String = "",
    val item: String = "",           // مثال: 3/15 في قوائم التشغيل
    val finishedCount: Int = 0,
    val error: Boolean = false,
    val stamp: Long = 0L             // يتغيّر عند الانتهاء لتحديث السجل
)

object DownloadBus {
    private val _state = MutableStateFlow(DlState())
    val state: StateFlow<DlState> = _state
    fun set(s: DlState) { _state.value = s }
    fun update(f: (DlState) -> DlState) { _state.value = f(_state.value) }
}
