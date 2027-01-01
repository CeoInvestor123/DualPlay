// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.settings

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hdrdualcontroller.app.common.LogFile
import com.hdrdualcontroller.app.common.LogManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class SettingsLogsViewModel(val logManager: LogManager): ViewModel()
{
    private val _sessionLogs = MutableLiveData<List<LogFile>>(emptyList())
    val sessionLogs: LiveData<List<LogFile>> get() = _sessionLogs
    private val operations = Mutex()

    init { refresh() }

    private fun updateLogs(delete: LogFile? = null) {
        viewModelScope.launch {
            operations.withLock {
                val files = withContext(Dispatchers.IO) {
                    if(delete != null) delete.file.delete()
                    logManager.files
                }
                _sessionLogs.value = files
            }
        }
    }

    fun deleteLog(file: LogFile) = updateLogs(file)
    fun refresh() = updateLogs()
}
