package com.locket.app.api

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/** Private posts use empty recipients with an explicit self-only flag; never drop that flag. */
internal object MomentAudience {
    fun validate(owner: String, recipients: List<String>, selfOnly: Boolean) {
        require(owner.isNotBlank()) { "Thiếu tài khoản gửi" }
        if (selfOnly) {
            require(recipients.isEmpty()) { "Khoảnh khắc riêng tư phải có danh sách người nhận rỗng" }
        } else {
            require(owner !in recipients) { "Danh sách gửi thường không được chứa chính bạn" }
        }
    }

    fun write(payload: JsonObject, owner: String, recipients: List<String>, selfOnly: Boolean) {
        validate(owner, recipients, selfOnly)
        payload.add("recipients", JsonArray().apply { recipients.forEach { add(it) } })
        if (selfOnly) payload.addProperty("sent_to_self_only", true)
        else payload.remove("sent_to_self_only")
    }
}
