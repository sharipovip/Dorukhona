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
}
