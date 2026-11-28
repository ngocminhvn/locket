use jni::objects::{JByteArray, JLongArray, JObject, JObjectArray, JString};
use jni::sys::jbyteArray;
use jni::JNIEnv;

#[no_mangle]
pub extern "system" fn Java_com_locket_app_rust_RustLocketCore_parseFeedNative(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    input: JByteArray<'_>,
) -> jbyteArray {
    let result = input_bytes(&env, &input)
        .and_then(|bytes| crate::parse_feed_response(&bytes))
        .and_then(|feed| crate::wire::encode_feed(&feed));
    return_bytes(&mut env, result)
}

fn input_bytes(env: &JNIEnv<'_>, input: &JByteArray<'_>) -> Result<Vec<u8>, crate::CoreError> {
    let size = env
        .get_array_length(input)
        .map_err(|_| crate::CoreError::Invalid("invalid JNI byte array"))?;
    if size as usize > crate::api::MAX_RESPONSE_BYTES {
        return Err(crate::CoreError::Limit("response exceeds parser limit"));
    }
    env.convert_byte_array(input)
        .map_err(|_| crate::CoreError::Invalid("cannot read JNI byte array"))
}

fn java_string(env: &mut JNIEnv<'_>, value: &JString<'_>) -> Result<String, crate::CoreError> {
    env.get_string(value)
        .map(Into::into)
        .map_err(|_| crate::CoreError::Invalid("cannot read JNI string"))
}

fn return_bytes(env: &mut JNIEnv<'_>, result: Result<Vec<u8>, crate::CoreError>) -> jbyteArray {
    match result {
        Ok(bytes) => env
            .byte_array_from_slice(&bytes)
            .map(JByteArray::into_raw)
            .unwrap_or(std::ptr::null_mut()),
        Err(error) => {
            let _ = env.throw_new("java/lang/IllegalArgumentException", error.to_string());
            std::ptr::null_mut()
        }
    }
}

fn string_array(
    env: &mut JNIEnv<'_>,
    values: &JObjectArray<'_>,
) -> Result<Vec<String>, crate::CoreError> {
    let length = env
        .get_array_length(values)
        .map_err(|_| crate::CoreError::Invalid("invalid JNI array"))?;
    let mut result = Vec::with_capacity(length as usize);
    for index in 0..length {
        let object = env
            .get_object_array_element(values, index)
            .map_err(|_| crate::CoreError::Invalid("invalid JNI string element"))?;
        result.push(java_string(env, &JString::from(object))?);
    }
    Ok(result)
}

fn long_array(env: &JNIEnv<'_>, values: &JLongArray<'_>) -> Result<Vec<i64>, crate::CoreError> {
    let mut result = vec![
        0;
        env.get_array_length(values)
            .map_err(|_| crate::CoreError::Invalid("invalid JNI long array"))?
            as usize
    ];
    env.get_long_array_region(values, 0, &mut result)
        .map_err(|_| crate::CoreError::Invalid("cannot read JNI long array"))?;
    Ok(result)
}

#[no_mangle]
pub extern "system" fn Java_com_locket_app_rust_RustLocketCore_parseHistoryNative(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    input: JByteArray<'_>,
    own_uid: JString<'_>,
    own_only: jni::sys::jboolean,
    limit: jni::sys::jint,
) -> jbyteArray {
    let result = input_bytes(&env, &input)
        .and_then(|bytes| {
            java_string(&mut env, &own_uid).and_then(|uid| {
                crate::parse_history_response(&bytes, &uid, own_only != 0, limit.max(1) as usize)
            })
        })
        .and_then(|page| crate::wire::encode_history(&page));
    return_bytes(&mut env, result)
}

#[no_mangle]
pub extern "system" fn Java_com_locket_app_rust_RustLocketCore_parseChatNative(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    input: JByteArray<'_>,
) -> jbyteArray {
    let result = input_bytes(&env, &input)
        .and_then(|bytes| crate::parse_chat_response(&bytes))
        .and_then(|page| crate::wire::encode_chat(&page));
    return_bytes(&mut env, result)
}

#[no_mangle]
pub extern "system" fn Java_com_locket_app_rust_RustLocketCore_buildSendChatMessagePayloadNative(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    receiver_uid: JString<'_>,
    message: JString<'_>,
    moment_uid: JString<'_>,
    client_token: JString<'_>,
) -> jbyteArray {
    let result = (|| {
        let receiver = java_string(&mut env, &receiver_uid)?;
        let text = java_string(&mut env, &message)?;
        let moment = java_string(&mut env, &moment_uid)?;
        let token = java_string(&mut env, &client_token)?;
        crate::chat::build_send_chat_message_payload(&receiver, &text, Some(&moment), &token)
    })();
    return_bytes(&mut env, result)
}

#[no_mangle]
pub extern "system" fn Java_com_locket_app_rust_RustLocketCore_mergeMomentOrderNative(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    ids: JObjectArray<'_>,
    owners: JObjectArray<'_>,
    timestamps: JLongArray<'_>,
    deleted: JObjectArray<'_>,
    hidden: JObjectArray<'_>,
) -> jni::sys::jintArray {
    let result = string_array(&mut env, &ids).and_then(|ids| {
        let owners = string_array(&mut env, &owners)?;
        let timestamps = long_array(&env, &timestamps)?;
        let deleted = string_array(&mut env, &deleted)?;
        let hidden = string_array(&mut env, &hidden)?;
        Ok(crate::feed::merge_indices(
            &ids,
            &owners,
            &timestamps,
            &deleted,
            &hidden,
        ))
    });
    match result {
        Ok(values) => match env.new_int_array(values.len() as i32) {
            Ok(array) => {
                if env.set_int_array_region(&array, 0, &values).is_ok() {
                    array.into_raw()
                } else {
                    std::ptr::null_mut()
                }
            }
            Err(_) => std::ptr::null_mut(),
        },
        Err(error) => {
            let _ = env.throw_new("java/lang/IllegalArgumentException", error.to_string());
            std::ptr::null_mut()
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_locket_app_rust_RustLocketCore_calculateStreakNative(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    timestamps: JLongArray<'_>,
    now_millis: jni::sys::jlong,
    timezone: JString<'_>,
) -> jni::sys::jint {
    let result = long_array(&env, &timestamps).and_then(|values| {
        java_string(&mut env, &timezone).and_then(|timezone| {
            crate::streak::calculate(&values, now_millis, &timezone)
                .map_err(crate::CoreError::Invalid)
        })
    });
    match result {
        Ok(value) => value,
        Err(error) => {
            let _ = env.throw_new("java/lang/IllegalArgumentException", error.to_string());
            -1
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_locket_app_rust_RustLocketCore_tokenActionNative(
    _env: JNIEnv<'_>,
    _this: JObject<'_>,
    has_token: jni::sys::jboolean,
    stale: jni::sys::jboolean,
    has_refresh: jni::sys::jboolean,
) -> jni::sys::jint {
    crate::auth::token_action(has_token != 0, stale != 0, has_refresh != 0) as i32
}

#[no_mangle]
pub extern "system" fn Java_com_locket_app_rust_RustLocketCore_needsFullChatRefreshNative(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    incremental: jni::sys::jboolean,
    newest_cached: JString<'_>,
    received: JObjectArray<'_>,
) -> jni::sys::jboolean {
    let result = java_string(&mut env, &newest_cached).and_then(|newest| {
        string_array(&mut env, &received)
            .map(|ids| crate::chat::needs_full_refresh(incremental != 0, &newest, &ids))
    });
    match result {
        Ok(value) => u8::from(value),
        Err(error) => {
            let _ = env.throw_new("java/lang/IllegalArgumentException", error.to_string());
            0
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_locket_app_rust_RustLocketCore_verifyUpdateManifestNative(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    input: JByteArray<'_>,
    build: jni::sys::jlong,
    version: JString<'_>,
    url: JString<'_>,
    size: jni::sys::jlong,
    asset_digest: JString<'_>,
) -> jni::sys::jstring {
    let result = input_bytes(&env, &input).and_then(|bytes| {
        let version = java_string(&mut env, &version)?;
        let url = java_string(&mut env, &url)?;
        let digest = java_string(&mut env, &asset_digest)?;
        crate::update::verify_manifest(
            &bytes,
            build,
            &version,
            &url,
            size,
            (!digest.is_empty()).then_some(digest.as_str()),
        )
    });
    match result {
        Ok(value) => env
            .new_string(value)
            .map(JString::into_raw)
            .unwrap_or(std::ptr::null_mut()),
        Err(error) => {
            let _ = env.throw_new("java/lang/IllegalArgumentException", error.to_string());
            std::ptr::null_mut()
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_locket_app_rust_RustLocketCore_receiptStatusNative(
    _env: JNIEnv<'_>,
    _this: JObject<'_>,
    created: i64,
    read: i64,
    delivered: i64,
) -> jni::sys::jint {
    crate::receipt::status(created, read, delivered)
}

#[no_mangle]
pub extern "system" fn Java_com_locket_app_rust_RustLocketCore_weatherStyleNative(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    condition: JString<'_>,
    daylight: jni::sys::jboolean,
    twilight: JString<'_>,
) -> jni::sys::jstring {
    let Ok(condition) = java_string(&mut env, &condition) else {
        return std::ptr::null_mut();
    };
    let Ok(twilight) = java_string(&mut env, &twilight) else {
        return std::ptr::null_mut();
    };
    let (symbol, first, second) = crate::weather::style(&condition, daylight != 0, &twilight);
    env.new_string(format!("{symbol}|{first}|{second}"))
        .map(JString::into_raw)
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_locket_app_rust_RustLocketCore_motionVideoOffsetNative(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    path: JString<'_>,
    length: i64,
) -> i64 {
    let Ok(path) = java_string(&mut env, &path) else {
        return -1;
    };
    if length <= 0 {
        return -1;
    }
    crate::motion_photo::video_offset(&path, length as u64)
        .map(|offset| offset as i64)
        .unwrap_or(-1)
}

#[no_mangle]
pub extern "system" fn Java_com_locket_app_rust_RustLocketCore_snowParamsNative(
    env: JNIEnv<'_>,
    _this: JObject<'_>,
    intensity: f32,
) -> jni::sys::jfloatArray {
    let values = crate::weather::snow_params(intensity);
    let Ok(array) = env.new_float_array(4) else {
        return std::ptr::null_mut();
    };
    if env.set_float_array_region(&array, 0, &values).is_err() {
        return std::ptr::null_mut();
    }
    array.into_raw()
}

#[no_mangle]
pub extern "system" fn Java_com_locket_app_rust_RustLocketCore_parseSocialNative(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    input: JByteArray<'_>,
    kind: jni::sys::jint,
) -> jbyteArray {
    let result = input_bytes(&env, &input).and_then(|bytes| crate::social::parse(&bytes, kind));
    return_bytes(&mut env, result)
}

#[no_mangle]
pub extern "system" fn Java_com_locket_app_rust_RustLocketCore_recoveryDateNative(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    timestamps: JLongArray<'_>,
    now: i64,
    timezone: JString<'_>,
) -> jni::sys::jint {
    let Ok(values) = long_array(&env, &timestamps) else {
        return 0;
    };
    let Ok(zone) = java_string(&mut env, &timezone) else {
        return 0;
    };
    crate::streak::recovery_date(&values, now, &zone).unwrap_or(0)
}

#[cfg(feature = "realtime-benchmark")]
#[no_mangle]
pub extern "system" fn Java_com_locket_app_api_RealtimeNativeProbe_decodeNative(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    input: JByteArray<'_>,
    chat: jni::sys::jboolean,
) -> jbyteArray {
    let result = input_bytes(&env, &input)
        .and_then(|bytes| crate::realtime_proto::decode(&bytes, chat != 0));
    return_bytes(&mut env, result)
}
