use crate::CoreError;
use serde_json::Value;

fn invalid() -> CoreError {
    CoreError::Invalid("Invalid social response")
}
fn text(v: &Value, key: &str) -> bool {
    v.get(key)
        .and_then(Value::as_str)
        .is_some_and(|s| !s.is_empty())
}
fn num(v: &Value, key: &str) -> bool {
    v.get(key).and_then(Value::as_i64).is_some()
}

pub(crate) fn parse(bytes: &[u8], kind: i32) -> Result<Vec<u8>, CoreError> {
    if bytes.len() > 16 * 1024 * 1024 {
        return Err(CoreError::Limit("Social response too large"));
    }
    let root: Value = serde_json::from_slice(bytes).map_err(|_| invalid())?;
    let result = root.get("result").unwrap_or(&root);
    let status = result
        .get("status")
        .and_then(Value::as_i64)
        .ok_or_else(invalid)?;
    if status != 200 {
        return Err(CoreError::Server {
            status,
            message: "Social request rejected".into(),
        });
    }
    let outer = result.get("data").ok_or_else(invalid)?;
    let data = outer.get("data").unwrap_or(outer);
    let key = match kind {
        1 => "groups",
        2 => "messages",
        3 => "posts",
        _ => return Err(invalid()),
    };
    let rows = data
        .get(key)
        .and_then(Value::as_array)
        .ok_or_else(invalid)?;
    if rows.len() > 2048 {
        return Err(CoreError::Limit("Too many social records"));
    }
    for v in rows {
        let valid = match kind {
            1 => {
                text(v, "id")
                    && num(v, "last_updated_at")
                    && v.get("users")
                        .and_then(Value::as_array)
                        .is_some_and(|users| {
                            users
                                .iter()
                                .all(|u| text(u, "user_id") && num(u, "joined_at"))
                        })
            }
            2 => text(v, "id") && text(v, "user_id") && num(v, "created_at"),
            3 => {
                text(v, "uid")
                    && text(v, "user")
                    && v.get("items")
                        .and_then(Value::as_array)
                        .is_some_and(|items| items.iter().all(|item| text(item, "uid")))
            }
            _ => false,
        };
        if !valid {
            return Err(invalid());
        }
    }
    serde_json::to_vec(data).map_err(|_| invalid())
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn validates_empty_real_results_and_rejects_missing_arrays() {
        assert!(parse(
            br#"{"result":{"status":200,"data":{"data":{"groups":[]}}}}"#,
            1
        )
        .is_ok());
        assert!(parse(br#"{"result":{"status":200,"data":{"data":{}}}}"#, 1).is_err());
        assert!(parse(
            br#"{"result":{"status":403,"data":{"data":{"groups":[]}}}}"#,
            1
        )
        .is_err());
    }
}
