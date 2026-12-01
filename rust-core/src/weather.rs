// Android original, 34 conditions, as verified in the iOS port deep-dive §8.
const SYMBOLS: [(&str, &str); 34] = [
    ("blowingDust", "wind"),
    ("clear", "sun.max.fill"),
    ("cloudy", "cloud.fill"),
    ("foggy", "cloud.fog.fill"),
    ("haze", "sun.haze.fill"),
    ("mostlyClear", "sun.max.fill"),
    ("mostlyCloudy", "cloud.fill"),
    ("partlyCloudy", "cloud.sun.fill"),
    ("smoky", "smoke.fill"),
    ("breezy", "wind"),
    ("windy", "wind"),
    ("drizzle", "cloud.drizzle.fill"),
    ("heavyRain", "cloud.heavyrain.fill"),
    ("isolatedThunderstorms", "cloud.bolt.fill"),
    ("rain", "cloud.rain.fill"),
    ("sunShowers", "cloud.sun.rain.fill"),
    ("scatteredThunderstorms", "cloud.bolt.fill"),
    ("strongStorms", "cloud.bolt.rain.fill"),
    ("thunderstorms", "cloud.bolt.fill"),
    ("frigid", "thermometer.snowflake"),
    ("hail", "cloud.hail.fill"),
    ("hot", "sun.max.fill"),
    ("flurries", "cloud.snow.fill"),
    ("sleet", "cloud.sleet.fill"),
    ("snow", "cloud.snow.fill"),
    ("sunFlurries", "sun.snow.fill"),
    ("wintryMix", "cloud.sleet.fill"),
    ("blizzard", "wind.snow"),
    ("blowingSnow", "wind.snow"),
    ("freezingDrizzle", "cloud.drizzle.fill"),
    ("freezingRain", "cloud.rain.fill"),
    ("heavySnow", "cloud.snow.fill"),
    ("hurricane", "hurricane"),
    ("tropicalStorm", "tropicalstorm"),
];
const TWILIGHT: [&str; 8] = [
    "breezy",
    "clear",
    "frigid",
    "hot",
    "mostlyClear",
    "partlyCloudy",
    "sunFlurries",
    "sunShowers",
];

pub(crate) fn style(
    condition: &str,
    daylight: bool,
    twilight: &str,
) -> (&'static str, &'static str, &'static str) {
    let Some((_, symbol)) = SYMBOLS.iter().find(|(key, _)| *key == condition) else {
        return ("cloud.fill", "#000000", "#000000");
    };
    if !TWILIGHT.contains(&condition) {
        return (symbol, "#7790A6", "#AAAAAA");
    }
    match twilight {
        "sunrise" => return ("sunrise.fill", "#AE88FF", "#FFC1AD"),
        "sunset" => return ("sunset.fill", "#6C77DA", "#FFC896"),
        _ => {}
    }
    if daylight {
        return (symbol, "#2D9AFF", "#6BDCFF");
    }
    let night = match condition {
        "clear" | "mostlyClear" | "hot" => "moon.stars.fill",
        "partlyCloudy" => "cloud.moon.fill",
        _ => symbol,
    };
    (night, "#370C6F", "#575CD4")
}

// v2 s07: emitter parameters. Mapping cloud cover to intensity is a port choice.
pub(crate) fn snow_params(intensity: f32) -> [f32; 4] {
    let i = if intensity.is_finite() {
        intensity.clamp(0.0, 1.0)
    } else {
        0.0
    };
    if i <= 0.1 {
        [10.0, 496.0, 992.0, 2.0]
    } else if i < 1.0 {
        [14.0 * i + 10.0, 700.0 * i + 496.0, 992.0, 0.1]
    } else {
        [60.0, 1700.0, 1200.0, 1.8]
    }
}
