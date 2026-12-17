package com.myaiagent.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.myaiagent.app.data.AgentRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class AgentUiState(
    val loading: Boolean = false,
    val signedIn: Boolean = false,
    val awaitingTwoFactor: Boolean = false,
    val authEmail: String = "",
    val status: String = "جاهز",
    val error: String? = null,
    val taskId: String? = null,
    val awaitingApproval: Boolean = false
)

class AgentViewModel(private val repo: AgentRepository = AgentRepository()) : ViewModel() {
    private val _state = MutableStateFlow(AgentUiState())
    val state: StateFlow<AgentUiState> = _state.asStateFlow()

    fun signIn(email: String, password: String, create: Boolean = false) {
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null, status = "جاري التحقق…")
            val result = if (create) repo.signUp(email, password) else repo.signIn(email, password)
            result.onSuccess {
                repo.sendTwoFactorCode(email)
                    .onSuccess { _state.value = AgentUiState(awaitingTwoFactor = true, authEmail = email, status = "أرسلنا رمزًا من 6 أرقام إلى بريدك") }
                    .onFailure { _state.value = _state.value.copy(loading = false, error = it.message, status = "تعذر إرسال رمز التحقق") }
            }
                .onFailure { _state.value = _state.value.copy(loading = false, error = it.message, status = "تعذر تسجيل الدخول") }
        }
    }

    fun verifyTwoFactor(code: String) {
        if (code.length != 6 || !code.all(Char::isDigit)) return
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null)
            repo.verifyTwoFactorCode(_state.value.authEmail, code)
                .onSuccess { _state.value = AgentUiState(signedIn = true, status = "متصل بأمان بعد التحقق") }
                .onFailure { _state.value = _state.value.copy(loading = false, error = it.message, status = "رمز التحقق غير صالح") }
        }
    }

    fun submit(prompt: String) {
        if (prompt.isBlank()) return
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null, status = "بانتظار موافقتك…")
            repo.submitTask(prompt, true).onSuccess { task ->
                _state.value = _state.value.copy(loading = false, taskId = task.id, awaitingApproval = true, status = "مهمة جاهزة للموافقة")
            }.onFailure { _state.value = _state.value.copy(loading = false, error = it.message, status = "فشل إرسال المهمة") }
        }
    }

    fun approve(yes: Boolean) {
        val id = _state.value.taskId ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, awaitingApproval = false, status = if (yes) "تمت الموافقة، قيد التنفيذ…" else "تم الرفض")
            repo.approveTask(id, yes).onFailure { _state.value = _state.value.copy(error = it.message) }
                .onSuccess { _state.value = _state.value.copy(loading = false) }
        }
    }

    fun emergencyStop() {
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, status = "إيقاف طارئ…")
            repo.emergencyStop().onSuccess { _state.value = _state.value.copy(loading = false, status = "تم تفعيل الإيقاف الطارئ") }
                .onFailure { _state.value = _state.value.copy(loading = false, error = it.message) }
        }
    }
}
