package com.locket.app.api

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/** Private posts must never fall back to an empty (all-friends) audience. */
internal object MomentAudience {
    fun validate(owner: String, recipients: List<String>, selfOnly: Boolean) {
        require(owner.isNotBlank()) { "Thiếu tài khoản gửi" }
        if (selfOnly) {
            require(recipients == listOf(owner)) { "Khoảnh khắc riêng tư chỉ được gửi cho chính bạn" }
        } else {
            require(owner !in recipients) { "Danh sách gửi thường không được chứa chính bạn" }
        }
    }

    fun write(payload: JsonObject, owner: String, recipients: List<String>, selfOnly: Boolean) {
        validate(owner, recipients, selfOnly)
        payload.add("recipients", JsonArray().apply { recipients.forEach { add(it) } })
        if (selfOnly) payload.addProperty("sent_to_self_only", true)
    }
}
