package com.darmon.app.data.repository
import kotlinx.coroutines.flow.MutableStateFlow
data class Staff(val id: String, val orgId: String, val role: String = "director", val isActive: Boolean = true)
data class Pharmacy(val id: String, val orgId: String)
data class Session(val staff: Staff?, val pharmacy: Pharmacy?)
class AuthRepository(val sessionFlow: MutableStateFlow<Session>)
