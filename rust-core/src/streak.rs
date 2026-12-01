use chrono::{DateTime, Duration, TimeZone, Utc};
use chrono_tz::Tz;
use std::collections::HashSet;

pub fn calculate(
    timestamps_seconds: &[i64],
    now_millis: i64,
    timezone: &str,
) -> Result<i32, &'static str> {
    let tz: Tz = timezone.parse().map_err(|_| "invalid timezone")?;
    let now: DateTime<Utc> = Utc
        .timestamp_millis_opt(now_millis)
        .single()
        .ok_or("invalid current time")?;
    let days: HashSet<_> = timestamps_seconds
        .iter()
        .filter_map(|seconds| Utc.timestamp_opt(*seconds, 0).single())
        .map(|value| value.with_timezone(&tz).date_naive())
        .collect();
    let today = now.with_timezone(&tz).date_naive();
    let mut day = if days.contains(&today) {
        today
    } else {
        let yesterday = today - Duration::days(1);
        if days.contains(&yesterday) {
            yesterday
        } else {
            return Ok(0);
        }
    };
    let mut count = 0i32;
    while days.contains(&day) {
        count = count.saturating_add(1);
        day -= Duration::days(1);
    }
    Ok(count)
}

/// Local candidate: most recent missed day of a broken streak. A single
/// day is submitted per request; no minimum streak length or usage counter.
pub fn recovery_date(timestamps: &[i64], now_ms: i64, timezone: &str) -> Option<i32> {
    use chrono::Datelike;
    let tz: Tz = timezone.parse().ok()?;
    let today = Utc
        .timestamp_millis_opt(now_ms)
        .single()?
        .with_timezone(&tz)
        .date_naive();
    let days: HashSet<_> = timestamps
        .iter()
        .filter_map(|v| Utc.timestamp_opt(*v, 0).single())
        .map(|v| v.with_timezone(&tz).date_naive())
        .collect();
    // A streak breaks on the first missing calendar day after a real post.
    // Do not offer arbitrary old days once the user starts a new streak.
    let yesterday = today.checked_sub_signed(Duration::days(1))?;
    let previous = yesterday.checked_sub_signed(Duration::days(1))?;
    if days.contains(&yesterday) || !days.contains(&previous) {
        return None;
    }
    Some(yesterday.year() * 10000 + yesterday.month() as i32 * 100 + yesterday.day() as i32)
}
