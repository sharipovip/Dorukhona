package com.dorukhona.app.ui.screens.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dorukhona.app.ui.components.DorukhonaTopBar
import com.dorukhona.app.ui.components.LogoBox
import com.dorukhona.app.ui.components.PrimaryButton
import com.dorukhona.app.ui.components.tr
import com.dorukhona.app.ui.viewmodel.AppViewModel
import kotlinx.coroutines.delay

@Composable
fun SplashScreen(vm: AppViewModel, onFinished: () -> Unit) {
    val lang = vm.language
    LaunchedEffect(Unit) {
        delay(1500)
        onFinished()
    }
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        LogoBox(120)
        Spacer(Modifier.height(16.dp))
        Text(tr(lang, "app_name"), fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Color(0xFF0E7C7B))
        Text(tr(lang, "tagline"), color = Color.Gray)
    }
}

@Composable
fun LoginScreen(
    vm: AppViewModel,
    onLoggedIn: () -> Unit,
    onForgot: () -> Unit,
    onRegister: () -> Unit
) {
    val lang = vm.language
    var login by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    LazyColumn(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Spacer(Modifier.height(24.dp))
            LogoBox(96)
            Text(tr(lang, "app_name"), fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Color(0xFF0E7C7B))
            Spacer(Modifier.height(24.dp))
            OutlinedTextField(
                value = login, onValueChange = { login = it; error = "" },
                label = { Text(tr(lang, "login")) },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = password, onValueChange = { password = it; error = "" },
                label = { Text(tr(lang, "password")) },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            if (error.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(error, color = Color(0xFFC62828), fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(16.dp))
            PrimaryButton(tr(lang, "enter"), onClick = {
                vm.login(login, password) { ok ->
                    if (ok) onLoggedIn() else error = tr(lang, "wrong_login")
                }
            })
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onForgot) { Text(tr(lang, "forgot")) }
                TextButton(onClick = onRegister) { Text(tr(lang, "register_pharmacy")) }
            }
            Spacer(Modifier.height(16.dp))
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFEFFAF9))) {
                Column(Modifier.padding(16.dp)) {
                    Text(tr(lang, "demo_accounts"), fontWeight = FontWeight.Bold)
                    Text("director — Director\nhead — ${tr(lang, "warehouse")}\ncashier — ${tr(lang, "cashier")}", fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
fun RegisterPharmacyScreen(vm: AppViewModel, onBack: () -> Unit) {
    val lang = vm.language
    var pharmacyName by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var fullName by remember { mutableStateOf("") }
    var login by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var done by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "register_pharmacy"), onBack = onBack)
        LazyColumn(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                OutlinedTextField(pharmacyName, { pharmacyName = it }, label = { Text(tr(lang, "pharmacy_name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(address, { address = it }, label = { Text(tr(lang, "address")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(fullName, { fullName = it }, label = { Text(tr(lang, "full_name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(login, { login = it }, label = { Text(tr(lang, "login")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(password, { password = it }, label = { Text(tr(lang, "password")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(email, { email = it }, label = { Text(tr(lang, "email")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                if (done) Text(tr(lang, "created_ok"), color = Color(0xFF2FA84F), fontWeight = FontWeight.Bold)
                PrimaryButton(tr(lang, "create"), onClick = {
                    if (pharmacyName.isNotBlank() && login.isNotBlank() && password.isNotBlank()) {
                        vm.registerPharmacy(pharmacyName, address, login, password, fullName) {
                            done = true
                        }
                    }
                })
            }
        }
    }
}

@Composable
fun ForgotPasswordScreen(vm: AppViewModel, onBack: () -> Unit) {
    val lang = vm.language
    var email by remember { mutableStateOf("") }
    var sent by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "forgot"), onBack = onBack)
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(tr(lang, "forgot"), fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("Email → Resend → Supabase Auth", color = Color.Gray, fontSize = 12.sp)
            OutlinedTextField(email, { email = it }, label = { Text(tr(lang, "email")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (sent) Text(tr(lang, "sent_email"), color = Color(0xFF2FA84F), fontWeight = FontWeight.Bold)
            PrimaryButton(tr(lang, "create").let { if (vm.language.name == "TG") "Фиристодан" else "Отправить" }, onClick = { sent = true })
        }
    }
}
