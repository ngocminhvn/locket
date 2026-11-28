// Host comparison for the already decoded Firestore Listen transport. The
// field numbers follow google/firestore/v1/document.proto.
use crate::models::{ChatMessage, ChatPage, FeedDelta, Moment, Reaction};
use crate::CoreError;
use base64::Engine;
use chrono::{DateTime, SecondsFormat};
use prost::Message;
use serde_json::{json, Value as Json};
use std::collections::HashMap;

#[derive(PartialEq, Message)]
struct Batch {
    #[prost(message, repeated, tag = "1")]
    documents: Vec<Document>,
}

#[derive(PartialEq, Message)]
struct Document {
    #[prost(string, tag = "1")]
    name: String,
    #[prost(map = "string, message", tag = "2")]
    fields: HashMap<String, Value>,
}

#[derive(PartialEq, Message)]
struct Value {
    #[prost(oneof = "Field", tags = "1, 2, 3, 5, 6, 8, 9, 10, 11, 17, 18")]
    kind: Option<Field>,
}

#[derive(PartialEq, prost::Oneof)]
enum Field {
    #[prost(bool, tag = "1")]
    Boolean(bool),
    #[prost(int64, tag = "2")]
    Integer(i64),
    #[prost(double, tag = "3")]
    Double(f64),
    #[prost(string, tag = "5")]
    Reference(String),
    #[prost(message, tag = "6")]
    Map(MapValue),
    #[prost(message, tag = "8")]
    Geo(Geo),
    #[prost(message, tag = "9")]
    Array(ArrayValue),
    #[prost(message, tag = "10")]
    Timestamp(Timestamp),
    #[prost(int32, tag = "11")]
    Null(i32),
    #[prost(string, tag = "17")]
    Text(String),
    #[prost(bytes, tag = "18")]
    Bytes(Vec<u8>),
}

#[derive(PartialEq, Message)]
struct MapValue {
    #[prost(map = "string, message", tag = "1")]
    fields: HashMap<String, Value>,
}

#[derive(PartialEq, Message)]
struct ArrayValue {
    #[prost(message, repeated, tag = "1")]
    values: Vec<Value>,
}

#[derive(PartialEq, Message)]
struct Timestamp {
    #[prost(int64, tag = "1")]
    seconds: i64,
    #[prost(int32, tag = "2")]
    nanos: i32,
}

#[derive(PartialEq, Message)]
struct Geo {
    #[prost(double, tag = "1")]
    latitude: f64,
    #[prost(double, tag = "2")]
    longitude: f64,
}

type Fields = HashMap<String, Value>;

fn field<'a>(fields: &'a Fields, name: &str) -> Option<&'a Field> {
    fields.get(name)?.kind.as_ref()
}

fn text<'a>(fields: &'a Fields, name: &str) -> &'a str {
    match field(fields, name) {
        Some(Field::Text(text)) => text,
        _ => "",
    }
}

fn nonblank(text: &str) -> Option<String> {
    (!text.trim().is_empty()).then(|| text.to_owned())
}

fn timestamp(fields: &Fields, name: &str) -> Option<(i64, u32)> {
    match field(fields, name)? {
        Field::Timestamp(value) => valid_timestamp(value.seconds, value.nanos),
        Field::Map(map) => match field(&map.fields, "seconds")? {
            Field::Integer(seconds) => valid_timestamp(*seconds, 0),
            _ => None,
        },
        _ => None,
    }
}

fn valid_timestamp(seconds: i64, nanos: i32) -> Option<(i64, u32)> {
    ((-62_135_596_800..=253_402_300_799).contains(&seconds) && (0..=999_999_999).contains(&nanos))
        .then_some((seconds, nanos as u32))
}

fn millis(time: (i64, u32)) -> i64 {
    time.0 * 1000 + i64::from(time.1 / 1_000_000)
}

fn plain(value: &Value, depth: u8) -> Result<Json, CoreError> {
    if depth > 64 {
        return Err(CoreError::Limit("Firestore overlay nesting exceeds limit"));
    }
    Ok(match value.kind.as_ref() {
        Some(Field::Text(v)) => json!(v),
        Some(Field::Integer(v)) => json!(v),
        Some(Field::Double(v)) if v.is_finite() => json!(v),
        Some(Field::Double(v)) if v.is_nan() => json!("NaN"),
        Some(Field::Double(v)) if v.is_sign_positive() => json!("Infinity"),
        Some(Field::Double(_)) => json!("-Infinity"),
        Some(Field::Boolean(v)) => json!(v),
        Some(Field::Timestamp(v)) => {
            let date = valid_timestamp(v.seconds, v.nanos)
                .and_then(|(s, n)| DateTime::from_timestamp(s, n))
                .ok_or(CoreError::Invalid("invalid overlay timestamp"))?;
            json!(date.to_rfc3339_opts(SecondsFormat::AutoSi, true))
        }
        Some(Field::Reference(v)) => json!({"referenceValue": v}),
        Some(Field::Bytes(v)) => {
            json!({"bytesValue": base64::engine::general_purpose::STANDARD.encode(v)})
        }
        Some(Field::Geo(v)) => {
            json!({"geoPointValue": {"latitude": v.latitude, "longitude": v.longitude}})
        }
        Some(Field::Map(v)) => Json::Object(
            v.fields
                .iter()
                .map(|(key, val)| Ok((key.clone(), plain(val, depth + 1)?)))
                .collect::<Result<_, CoreError>>()?,
        ),
        Some(Field::Array(v)) => Json::Array(
            v.values
                .iter()
                .map(|val| plain(val, depth + 1))
                .collect::<Result<_, _>>()?,
        ),
        _ => Json::Null,
    })
}

fn doc_id(document: &Document) -> &str {
    document.name.rsplit('/').next().unwrap_or("")
}

fn moment(doc: Document) -> Result<Moment, CoreError> {
    let fields = &doc.fields;
    let id = nonblank(text(fields, "canonical_uid"))
        .or_else(|| nonblank(doc_id(&doc)))
        .ok_or(CoreError::Invalid("missing moment id"))?;
    let user_uid =
        nonblank(text(fields, "user")).ok_or(CoreError::Invalid("missing moment owner"))?;
    let thumbnail_url = nonblank(text(fields, "thumbnail_url"))
        .ok_or(CoreError::Invalid("missing moment thumbnail"))?;
    let time = timestamp(fields, "date").ok_or(CoreError::Invalid("missing moment timestamp"))?;
    let overlays = fields
        .get("overlays")
        .filter(|v| matches!(v.kind, Some(Field::Array(_))))
        .map(|v| plain(v, 0))
        .transpose()?;
    let (overlays_json, overlay) = crate::overlay::decode(overlays.as_ref());
    let missing_fields = ["overlays", "caption", "video_url", "md5"]
        .iter()
        .enumerate()
        .fold(0, |mask, (i, name)| {
            mask | (u8::from(!fields.contains_key(*name)) << i)
        });
    Ok(Moment {
        id,
        user_uid,
        thumbnail_url,
        video_url: nonblank(text(fields, "video_url")),
        caption: text(fields, "caption").to_owned(),
        overlays_json,
        overlay,
        missing_fields,
        timestamp_seconds: time.0,
        timestamp_nanoseconds: time.1,
        md5: text(fields, "md5").to_owned(),
    })
}

fn chat(doc: Document) -> Result<Option<ChatMessage>, CoreError> {
    let fields = &doc.fields;
    let id = nonblank(doc_id(&doc)).ok_or(CoreError::Invalid("missing message id"))?;
    let created_at_ms = millis(
        timestamp(fields, "created_at").ok_or(CoreError::Invalid("missing message timestamp"))?,
    );
    let thumbnail_url = match field(fields, "deleted_moment") {
        None | Some(Field::Null(_)) => nonblank(text(fields, "thumbnail_url")),
        _ => None,
    };
    let body = text(fields, "body");
    if body.trim().is_empty() && thumbnail_url.is_none() {
        return Ok(None);
    }
    let reactions = match field(fields, "reactions") {
        Some(Field::Array(v)) => v
            .values
            .iter()
            .filter_map(|x| {
                let Some(Field::Map(map)) = &x.kind else {
                    return None;
                };
                let fields = &map.fields;
                Some(Reaction {
                    sender_uid: nonblank(text(fields, "sender"))?,
                    emoji: nonblank(text(fields, "emoji"))?,
                    created_at_ms: timestamp(fields, "created_at").map(millis).unwrap_or(0),
                })
            })
            .collect(),
        _ => Vec::new(),
    };
    Ok(Some(ChatMessage {
        id,
        sender_uid: text(fields, "sender").to_owned(),
        body: body.to_owned(),
        created_at_ms,
        client_token: nonblank(text(fields, "client_token")),
        reply_moment_uid: nonblank(text(fields, "reply_moment")),
        thumbnail_url,
        reactions,
    }))
}

pub(crate) fn decode(bytes: &[u8], is_chat: bool) -> Result<Vec<u8>, CoreError> {
    let batch =
        Batch::decode(bytes).map_err(|_| CoreError::Invalid("invalid Firestore protobuf batch"))?;
    if batch.documents.len() > 100 {
        return Err(CoreError::Limit("too many realtime documents"));
    }
    if is_chat {
        let messages = batch
            .documents
            .into_iter()
            .map(chat)
            .filter_map(Result::transpose)
            .collect::<Result<_, _>>()?;
        crate::wire::encode_chat(&ChatPage {
            messages,
            next_page_token: None,
        })
    } else {
        let moments = batch
            .documents
            .into_iter()
            .map(moment)
            .collect::<Result<_, _>>()?;
        crate::wire::encode_feed(&FeedDelta {
            moments,
            not_modified: false,
            sync_token: None,
        })
    }
}
