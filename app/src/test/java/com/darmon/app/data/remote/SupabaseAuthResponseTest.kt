package com.darmon.app.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SupabaseAuthResponseTest {
    @Test
    fun directUserResponse_isNormalizedWithoutInventingAnId() {
        val response = normalizeAuthResponse(
            """
            {
              "id": "server-user-123",
              "email": "director@example.com",
              "aud": "authenticated",
              "role": "authenticated"
            }
            """.trimIndent(),
        )

        assertEquals("server-user-123", response.user?.id)
        assertEquals("director@example.com", response.user?.email)
        assertNull(response.accessToken)
    }

    @Test
    fun signupResponse_preservesEmptyIdentitiesForDuplicateUnconfirmedUser() {
        val response = normalizeAuthResponse(
            """
            {
              "id": "server-user-789",
              "email": "director@example.com",
              "identities": []
            }
            """.trimIndent(),
        )

        assertNotNull(response.user)
        assertNotNull(response.user?.identities)
        assertEquals(0, response.user?.identities?.size)
        assertEquals(true, isExistingSignupWithoutSessionResponse(response))
    }

    @Test
    fun signupResponse_preservesIdentityForNewUser() {
        val response = normalizeAuthResponse(
            """
            {
              "id": "server-user-790",
              "email": "new@example.com",
              "identities": [
                {"identity_id": "identity-1", "provider": "email"}
              ]
            }
            """.trimIndent(),
        )

        assertEquals(1, response.user?.identities?.size)
        assertEquals("email", response.user?.identities?.single()?.provider)
        assertEquals(false, isExistingSignupWithoutSessionResponse(response))
    }

    @Test
    fun nestedSessionResponse_keepsServerUserAndSession() {
        val response = normalizeAuthResponse(
            """
            {
              "access_token": "access-token",
              "refresh_token": "refresh-token",
              "expires_in": 3600,
              "user": {
                "id": "server-user-456",
                "email": "director@example.com",
                "aud": "authenticated"
              }
            }
            """.trimIndent(),
        )

        assertNotNull(response.user)
        assertEquals("server-user-456", response.user?.id)
        assertEquals("access-token", response.accessToken)
        assertEquals("refresh-token", response.refreshToken)
        assertEquals(3600L, response.expiresIn)
    }

    @Test
    fun signupResendPayload_usesGoTrueJsonContract() {
        val payload = buildSignupResendPayload("director@example.com")

        assertEquals("signup", payload["type"]?.toString()?.trim('"'))
        assertEquals("director@example.com", payload["email"]?.toString()?.trim('"'))
    }

    @Test
    fun passwordRecoveryPayload_usesStableGoTrueJsonContract() {
        val payload = buildPasswordRecoveryPayload("director@example.com")

        assertEquals("director@example.com", payload["email"]?.toString()?.trim('"'))
        assertNull(payload["gotrue_meta_security"])
    }
}
