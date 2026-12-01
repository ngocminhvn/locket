pub fn needs_full_refresh(
    incremental: bool,
    newest_cached_id: &str,
    received_ids: &[String],
) -> bool {
    incremental
        && !newest_cached_id.is_empty()
        && !received_ids.iter().any(|id| id == newest_cached_id)
}

/// Build the Firebase callable envelope, preserving explicit null for ordinary chat.
pub fn build_send_chat_message_payload(
    receiver_uid: &str,
    message: &str,
    moment_uid: Option<&str>,
    client_token: &str,
) -> Result<Vec<u8>, crate::CoreError> {
    if receiver_uid.trim().is_empty() || message.trim().is_empty() {
        return Err(crate::CoreError::Invalid("Thiếu người nhận hoặc nội dung"));
    }
    if client_token.trim().is_empty() {
        return Err(crate::CoreError::Invalid("Thiếu client token"));
    }
    let payload = serde_json::json!({
        "data": {
            "msg": message,
            "receiver_uid": receiver_uid,
            "moment_uid": moment_uid.filter(|uid| !uid.trim().is_empty()),
            "client_token": client_token,
        }
    });
    serde_json::to_vec(&payload)
        .map_err(|_| crate::CoreError::Invalid("cannot encode chat payload"))
}
