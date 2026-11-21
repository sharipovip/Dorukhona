package com.darmon.app.data.remote

import com.darmon.app.core.loyalty.DiscountPolicy
import com.darmon.app.core.loyalty.DiscountTier
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test

class LoyaltyRpcBodiesTest {
    private val orgBranch = "00000000-0000-0000-0000-000000000001"
    private val id = "00000000-0000-0000-0000-000000000002"
    private val qr = "darmoncust:v1:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

    @Test fun registrationIsStableForRetryAndRedactedInLogs() {
        val registration = LoyaltyRegistration(id, orgBranch, "Имя", "Фамилия", "+992900000001", "branch", qr, true)
        val body = loyaltyRegisterBody(registration)
        assertEquals(body, loyaltyRegisterBody(registration))
        assertEquals(id, body["p_id"]!!.jsonPrimitive.content)
        assertFalse(body.containsKey("passport"))
        assertFalse(body.containsKey("photo"))
        assertFalse(body.containsKey("p_birth_year"))
        assertFalse(body.containsKey("p_gender"))
        assertFalse(registration.toString().contains("Имя"))
        assertFalse(registration.toString().contains(qr))
    }

    @Test fun policyUsesServerShapeAndGuardsRevision() {
        val policy = DiscountPolicy.Fixed(500)
        val body = loyaltyPolicyBody(orgBranch, "network", policy, 3)
        assertEquals("fixed", body["p_mode"]!!.jsonPrimitive.content)
        assertEquals("3", body["p_expected_revision"]!!.jsonPrimitive.content)
        assertEquals(500, body["p_fixed_basis_points"]!!.jsonPrimitive.int)
        mustFail { loyaltyPolicyBody(orgBranch, "network", DiscountPolicy.Fixed(1501), 3) }
        mustFail { loyaltyPolicyBody(orgBranch, "network", DiscountPolicy.Tiered(listOf(DiscountTier(1, 500))), 3) }
        mustFail { loyaltyPolicyBody(orgBranch, "network", policy, -1) }
    }

    @Test fun rejectWithoutConsentOrMalformedQr() {
        val noConsent = LoyaltyRegistration(id, orgBranch, "A", "B", "992900000001", "network", qr, false)
        mustFail { loyaltyRegisterBody(noConsent) }
        mustFail { loyaltyLookupBody(orgBranch, "passport-123") }
    }

    @Test fun reissueRequiresManualIdentityCheckAndStableRequest() {
        val payload = loyaltyReissueBody(id, orgBranch, 1, qr, true)
        assertEquals(payload, loyaltyReissueBody(id, orgBranch, 1, qr, true))
        assertEquals("1", payload["p_expected_version"]!!.jsonPrimitive.content)
        mustFail { loyaltyReissueBody(id, orgBranch, 1, qr, false) }
        mustFail { loyaltyReissueBody(id, orgBranch, 0, qr, true) }
        mustFail { loyaltyReissueBody(id, orgBranch, Long.MAX_VALUE, qr, true) }
    }

    private fun mustFail(block: () -> Unit) {
        try { block(); fail("Expected failure") } catch (_: IllegalArgumentException) { }
    }
}
