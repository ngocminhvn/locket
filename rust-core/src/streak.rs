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

#[cfg(test)]
mod tests {
    use super::calculate;
    #[test]
    fn uses_named_timezone_calendar_days() {
        let timestamps = [1_700_000_000, 1_699_913_600];
        assert_eq!(
            calculate(&timestamps, 1_700_000_000_000, "Asia/Ho_Chi_Minh").unwrap(),
            2
        );
    }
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
#[cfg(test)]
mod recovery_tests {
    use super::*;
    #[test]
    fn calendar_boundary_and_one_day_streak() {
        let now = Utc
            .with_ymd_and_hms(2026, 11, 1, 12, 0, 0)
            .single()
            .unwrap();
        let prior = Utc
            .with_ymd_and_hms(2026, 10, 30, 12, 0, 0)
            .single()
            .unwrap();
        assert_eq!(
            recovery_date(&[prior.timestamp()], now.timestamp_millis(), "UTC"),
            Some(20261031)
        );
        assert_eq!(recovery_date(&[], now.timestamp_millis(), "UTC"), None);
        assert_eq!(
            recovery_date(
                &[prior.timestamp(), now.timestamp() - 86400],
                now.timestamp_millis(),
                "UTC"
            ),
            None
        );
    }
}
