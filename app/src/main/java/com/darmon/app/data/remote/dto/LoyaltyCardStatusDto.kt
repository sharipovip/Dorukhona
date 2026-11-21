package com.darmon.app.data.remote.dto

import kotlinx.serialization.Serializable

@Serializable
data class LoyaltyCardStatusDto(val version: Long, val revoked: Boolean)

@Serializable
data class LoyaltyReissueDto(val status: String, val version: Long) {
    /** superseded — старый повтор уже не является действующей карточкой. */
    val isCurrent: Boolean get() = status == "created" || status == "duplicate"
}
