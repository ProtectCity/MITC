package com.mitc.climate;

/**
 * 一次天气/大气采样（由 {@link WeatherProbe} 产生；有 Advanced Weather 时来自其 API，否则由原版天气回落）。
 *
 * @param type         天气类型名（Advanced Weather 的 {@code WeatherTypes.name()}，或 VANILLA_* 回落键）
 * @param humidityPct  相对湿度百分比（0..100）
 * @param windKmh      局地风速 km/h
 * @param localTempC   天气模组给出的局地气温（℃，未知为 NaN；仅用于调试展示）
 * @param source       数据来源标识（"advancedweather" / "vanilla" / "fallback"）
 */
public record WeatherSample(String type, double humidityPct, double windKmh, double localTempC, String source) {
}
