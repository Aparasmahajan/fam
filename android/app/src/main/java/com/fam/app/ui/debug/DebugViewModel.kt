package com.fam.app.ui.debug

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fam.app.BuildConfig
import com.fam.app.core.network.ApiClient
import com.fam.app.core.network.ApiResult
import com.fam.app.core.util.Clock
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DebugState(
    val endpoint: String,
    val loading: Boolean = false,
    val result: HealthResult? = null,
)

sealed interface HealthResult {
    val ms: Long
    data class Ok(val apiVersion: Int, val appMinVersion: Int, override val ms: Long) : HealthResult
    data class Error(val code: String, val message: String, override val ms: Long) : HealthResult
}

@HiltViewModel
class DebugViewModel @Inject constructor(
    private val api: ApiClient,
    private val clock: Clock,
) : ViewModel() {

    private val _state = MutableStateFlow(DebugState(endpoint = BuildConfig.DEFAULT_ENDPOINT))
    val state: StateFlow<DebugState> = _state.asStateFlow()

    fun onEndpointChange(value: String) = _state.update { it.copy(endpoint = value, result = null) }

    fun testConnection() {
        if (_state.value.loading) return
        _state.update { it.copy(loading = true, result = null) }
        viewModelScope.launch {
            val started = clock.now()
            val result = api.health(_state.value.endpoint)
            val ms = clock.now() - started
            _state.update {
                it.copy(
                    loading = false,
                    result = when (result) {
                        is ApiResult.Success -> HealthResult.Ok(result.data.apiVersion, result.data.appMinVersion, ms)
                        is ApiResult.Failure -> HealthResult.Error(result.error.code.name, result.error.message.orEmpty(), ms)
                    },
                )
            }
        }
    }
}
