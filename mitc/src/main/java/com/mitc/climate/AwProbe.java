package com.mitc.climate;

import net.antopfr.advancedweather.api.AdvancedWeatherAPI;
import net.antopfr.advancedweather.api.AtmosphereSnapshot;
import net.antopfr.advancedweather.weather.WeatherTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/**
 * Advanced Weather 探针：直接引用其公共 API 包 {@code net.antopfr.advancedweather.api}。
 * 仅当 {@link WeatherProbe#advancedWeatherLoaded()} 为真时才会被类加载，未安装 AW 时本类不会被加载。
 */
final class AwProbe {
    private AwProbe() {
    }

    static WeatherSample sample(ServerLevel level, BlockPos pos) {
        WeatherTypes current = AdvancedWeatherAPI.getCurrentWeather(level);
        String type = current == null ? "CLEAR" : current.name();
        double humidity = AdvancedWeatherAPI.getLocalHumidity(level, pos);
        double wind = AdvancedWeatherAPI.getWindSpeedKmh(level, Vec3.atCenterOf(pos));
        double temp = Double.NaN;
        AtmosphereSnapshot snap = AdvancedWeatherAPI.getAtmosphere(level);
        if (snap != null) {
            temp = snap.temperature();
        }
        return new WeatherSample(type, clamp(humidity, 0.0, 100.0), Math.max(0.0, wind), temp, "advancedweather");
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
