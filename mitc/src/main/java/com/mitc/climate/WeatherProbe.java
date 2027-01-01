package com.mitc.climate;

import com.mitc.Mitc;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.fml.ModList;

/**
 * 天气采样入口：优先读取 Advanced Weather 的公共 API（天气类型 / 局地湿度 / 局地风速 / 大气快照），
 * 未安装时回落到原版天气（晴 / 雨 / 雷），并把原版状态映射到同一套天气类型名。
 */
public final class WeatherProbe {
    private WeatherProbe() {
    }

    /** 是否已加载 Advanced Weather（客户端/服务端都可能调用，做一次 ModList 查询）。 */
    private static volatile Boolean awPresent;

    public static boolean advancedWeatherLoaded() {
        Boolean p = awPresent;
        if (p == null) {
            p = ModList.get().isLoaded("advancedweather");
            awPresent = p;
        }
        return p;
    }

    public static WeatherSample sample(ServerLevel level, BlockPos pos) {
        if (advancedWeatherLoaded()) {
            try {
                return AwProbe.sample(level, pos);
            } catch (Throwable t) {
                Mitc.LOGGER.warn("[MITC] Advanced Weather probe failed at {}, falling back to vanilla weather: {}",
                        pos.toShortString(), t.toString());
            }
        }
        return vanillaSample(level, pos);
    }

    /** 无 Advanced Weather 时的回落：按原版降雨 / 雷暴 / 群系降雪判定。 */
    public static WeatherSample vanillaSample(ServerLevel level, BlockPos pos) {
        String type;
        if (level.isThundering() && level.getRainLevel(1.0F) > 0.0F) {
            type = "VANILLA_THUNDER";
        } else if (level.isRaining()) {
            boolean snow = level.getBiome(pos).value().coldEnoughToSnow(pos);
            type = snow ? "VANILLA_SNOW" : "VANILLA_RAIN";
        } else {
            type = "CLEAR";
        }
        double humidity = switch (type) {
            case "VANILLA_THUNDER" -> 90.0;
            case "VANILLA_RAIN", "VANILLA_SNOW" -> 80.0;
            default -> 50.0;
        };
        // 原版没有风场，给一个与天气匹配的轻风估计（km/h）
        double wind = switch (type) {
            case "VANILLA_THUNDER" -> 18.0;
            case "VANILLA_RAIN", "VANILLA_SNOW" -> 10.0;
            default -> 3.0;
        };
        return new WeatherSample(type, humidity, wind, Double.NaN, "vanilla");
    }
}
