package com.locket.app.api

import com.google.gson.JsonElement
import com.google.gson.JsonObject

/** Accept only an explicit acknowledgement; an HTTP success alone is insufficient.
 * deleteMomentV2 returns result.data = an array of deleted moment UIDs (live observed).
 * Other deletion endpoints may still use an explicit status or boolean confirmation.
 * A returned ID array is authoritative and must contain the requested ID.
 */
internal object DeleteConfirmation {
    fun confirms(root: JsonElement?, expectedId: String, requireId: Boolean = false): Boolean {
        if (root == null || expectedId.isBlank()) return false
        var rejected = false
        var explicitSuccess = false
        var sawIds = false
        var matchedId = false
        fun visit(node: JsonElement, depth: Int) {
            if (depth > 6) { rejected = true; return }
            when {
                node.isJsonObject -> {
                    val obj = node.asJsonObject
                    obj.get("status")?.takeUnless { it.isJsonNull }?.let {
                        if (runCatching { it.asInt in 200..299 }.getOrDefault(false)) explicitSuccess = true
                        else rejected = true
                    }
                    obj.get("error")?.let { if (!it.isJsonNull) rejected = true }
                    obj.get("errors")?.let {
                        if (!it.isJsonNull && (!it.isJsonArray || it.asJsonArray.size() > 0)) rejected = true
                    }
                    obj.get("success")?.takeUnless { it.isJsonNull }?.let {
                        if (it.isJsonPrimitive && it.asJsonPrimitive.isBoolean && it.asBoolean) explicitSuccess = true
                        else rejected = true
                    }
                    for (key in listOf("result", "data")) obj.get(key)?.let { visit(it, depth + 1) }
                }
                node.isJsonArray -> {
                    sawIds = true
                    val ids = node.asJsonArray
                    if (ids.any { !it.isJsonPrimitive || !it.asJsonPrimitive.isString }) rejected = true
                    if (ids.any { it.isJsonPrimitive && it.asJsonPrimitive.isString && it.asString == expectedId }) matchedId = true
                }
                node.isJsonPrimitive && node.asJsonPrimitive.isBoolean -> {
                    if (node.asBoolean) explicitSuccess = true else rejected = true
                }
            }
        }
        visit(root, 0)
        return !rejected && if (sawIds || requireId) matchedId else explicitSuccess
    }
}
