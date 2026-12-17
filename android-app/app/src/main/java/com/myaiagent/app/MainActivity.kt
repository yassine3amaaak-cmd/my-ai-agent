package com.myaiagent.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.myaiagent.app.service.ApkDownloadService
import com.myaiagent.app.ui.AgentViewModel
import com.myaiagent.app.ui.theme.MyAiAgentTheme

class MainActivity : ComponentActivity() {
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent { MyAiAgentTheme { AgentApp() } }
    }

    @Composable
    private fun AgentApp(vm: AgentViewModel = viewModel()) {
        val state by vm.state.collectAsState()
        var splash by remember { mutableStateOf(true) }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(1300); splash = false }
        when { splash -> Splash(); state.awaitingTwoFactor -> TwoFactorScreen(state, vm); !state.signedIn -> AuthScreen(state.loading, state.error) { email, password, create -> vm.signIn(email, password, create) }; else -> Dashboard(state, vm) }
    }

    @Composable private fun Splash() {
        val transition = rememberInfiniteTransition(label = "logo")
        val alpha by transition.animateFloat(.45f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "alpha")
        Column(Modifier.fillMaxSize().background(Color(0xFF090B12)), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(Icons.Default.Shield, null, Modifier.size(78.dp).alpha(alpha), tint = Color(0xFF9B8CFF)); Spacer(Modifier.height(18.dp)); Text("MY AI AGENT", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold); Text("تنفيذ آمن، بموافقتك", color = Color(0xFF9EA5BD))
        }
    }

    @Composable private fun AuthScreen(loading: Boolean, error: String?, onAuth: (String, String, Boolean) -> Unit) {
        var email by remember { mutableStateOf("") }; var password by remember { mutableStateOf("") }; var create by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxSize().background(Color(0xFF090B12)).padding(24.dp), verticalArrangement = Arrangement.Center) {
            Text(if (create) "إنشاء حساب آمن" else "مرحباً بعودتك", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Text("تسجيل الدخول عبر Supabase Auth", color = Color(0xFF9EA5BD), modifier = Modifier.padding(top = 8.dp, bottom = 24.dp))
            OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth(), label = { Text("البريد الإلكتروني") }, singleLine = true)
            Spacer(Modifier.height(12.dp)); OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("كلمة المرور") }, singleLine = true)
            Spacer(Modifier.height(18.dp)); Button({ onAuth(email, password, create) }, Modifier.fillMaxWidth(), enabled = !loading && email.isNotBlank() && password.length >= 6) { Text(if (create) "إنشاء الحساب" else "تسجيل الدخول") }
            TextButton({ create = !create }, Modifier.align(Alignment.CenterHorizontally)) { Text(if (create) "لدي حساب بالفعل" else "إنشاء حساب جديد") }
            if (error != null) Text(error, color = Color(0xFFFF6B7A), modifier = Modifier.padding(top = 10.dp))
        }
    }

    @Composable private fun TwoFactorScreen(state: com.myaiagent.app.ui.AgentUiState, vm: AgentViewModel) {
        var code by remember { mutableStateOf("") }
        Column(Modifier.fillMaxSize().background(Color(0xFF090B12)).padding(24.dp), verticalArrangement = Arrangement.Center) {
            Icon(Icons.Default.Shield, null, Modifier.size(52.dp), tint = Color(0xFF9B8CFF))
            Spacer(Modifier.height(18.dp)); Text("تحقق بخطوتين", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text("أدخل الرمز المكون من 6 أرقام المرسل إلى بريدك", color = Color(0xFF9EA5BD), modifier = Modifier.padding(vertical = 12.dp))
            OutlinedTextField(code, { if (it.length <= 6 && it.all(Char::isDigit)) code = it }, Modifier.fillMaxWidth(), label = { Text("رمز التحقق") }, singleLine = true)
            Spacer(Modifier.height(18.dp)); Button({ vm.verifyTwoFactor(code) }, Modifier.fillMaxWidth(), enabled = code.length == 6 && !state.loading) { Text("تحقق ودخول") }
            if (state.error != null) Text(state.error, color = Color(0xFFFF6B7A), modifier = Modifier.padding(top = 10.dp))
        }
    }

    @Composable private fun Dashboard(state: com.myaiagent.app.ui.AgentUiState, vm: AgentViewModel) {
        var prompt by remember { mutableStateOf("") }
        LazyColumn(Modifier.fillMaxSize().background(Color(0xFF090B12)).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) { Column { Text("لوحة التحكم", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold); Text("مركز الوكيل الشخصي", color = Color(0xFF9EA5BD)) }; Icon(Icons.Default.Shield, null, tint = Color(0xFF9B8CFF), modifier = Modifier.size(36.dp)) } }
            item { Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF151827))) { Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Check, null, tint = Color(0xFF66D7C6)); Text("  ${state.status}", color = Color.White) } } }
            item { OutlinedTextField(prompt, { prompt = it }, Modifier.fillMaxWidth(), label = { Text("اكتب أمرًا للوكيل") }, placeholder = { Text("مثال: حلل هذا الملف…") }, trailingIcon = { Icon(Icons.Default.Mic, "صوت") }) }
            item { Button({ vm.submit(prompt); prompt = "" }, Modifier.fillMaxWidth(), enabled = prompt.isNotBlank() && !state.loading) { Text("إرسال مع طلب موافقة") } }
            item { Button({ vm.emergencyStop() }, Modifier.fillMaxWidth(), colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color(0xFF8E3043))) { Icon(Icons.Default.Warning, null); Text("  إيقاف طارئ") } }
            item { AnimatedVisibility(state.awaitingApproval) { Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF24213B))) { Column(Modifier.padding(16.dp)) { Text("طلب استئذان", color = Color.White, fontWeight = FontWeight.Bold); Text("يريد الوكيل تنفيذ المهمة المحددة. هل توافق؟", color = Color(0xFFCBC9DE), modifier = Modifier.padding(vertical = 8.dp)); Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Button({ vm.approve(true) }) { Icon(Icons.Default.Check, null); Text(" موافق") }; OutlinedButton({ vm.approve(false) }) { Icon(Icons.Default.Close, null); Text(" رفض") } } } } } }
            item { Text("المزامنة اللحظية: مرتبطة عبر API الخادم؛ لا يتم تثبيت APK دون فتح واجهة النظام الرسمية.", color = Color(0xFF777F9B), fontSize = 12.sp) }
        }
    }
}
