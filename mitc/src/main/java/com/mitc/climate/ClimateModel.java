package com.mitc.climate;

/**
 * mitc 气候层纯数学（不依赖 Minecraft / ColdSweat / Advanced Weather 类型，便于单独验算）。
 *
 * <p>单位约定：温度摄氏度（℃）、湿度百分比（0..100）、风速 km/h、高度以方块计（1 方块 = 1 米）。
 * ColdSweat 内部世界温度单位为「MC 单位」，1 MC 单位 = 25℃，换算与 ColdSweat 的
 * {@code Temperature.convert(..., MC)} 一致。</p>
 */
public final class ClimateModel {
    private ClimateModel() {
    }

    /** 1 MC 温度单位对应的摄氏度数（与 ColdSweat / Advanced Weather 的换算一致）。 */
    public static final double C_PER_MC = 25.0;

    public static double cToMc(double celsius) {
        return celsius / C_PER_MC;
    }

    public static double mcToC(double mc) {
        return mc * C_PER_MC;
    }

    public static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    private static double clamp01(double v) {
        return clamp(v, 0.0, 1.0);
    }

    /**
     * 昼夜项：太阳辐射加热 / 夜间辐射冷却。
     *
     * <p>{@code dayTime} 为世界时间刻（0 = 日出，6000 = 正午，12000 = 日落，18000 = 午夜）。
     * 峰值滞后太阳 1000 tick（约午后一小时），云量削弱白天升温并稍许保温夜间；
     * 未暴露天空（室内 / 地下 / 树下）时按 {@code shelterFactor} 衰减。</p>
     */
    public static double diurnalC(double dayTime, double amplitudeC, double cloud, boolean skyExposed, double shelterFactor) {
        double t = ((dayTime % 24000.0) + 24000.0) % 24000.0;
        double solar = Math.sin(Math.PI * 2.0 * (t - 1000.0) / 24000.0);
        double c = clamp01(cloud);
        double damping = solar >= 0.0 ? 1.0 - 0.75 * c : 1.0 - 0.35 * c;
        double exposure = skyExposed ? 1.0 : clamp01(shelterFactor);
        return amplitudeC * solar * damping * exposure;
    }

    /** 垂直递减率：以海平面为基准，每升高 1 格降温 {@code lapseCPerBlock}（现实约 6.5℃/km）。 */
    public static double altitudeC(int y, int seaLevel, double lapseCPerBlock) {
        return -(y - seaLevel) * lapseCPerBlock;
    }

    /**
     * 体感温度修正（澳大利亚气象局 Apparent Temperature 公式）：
     * <pre>
     *   AT = T + 0.33·e − 0.70·v − 4.0
     *   e  = RH/100 · 6.105 · exp(17.27·T / (237.7 + T))      （饱和水汽压 hPa）
     * </pre>
     * 返回 {@code AT − T} 并以「15℃ / 50% 湿度 / 静风」为中性点归零，
     * 使温和天气体感≈气温；风寒与闷热都落到同一个物理式里。
     *
     * @param windKmh 风速 km/h（遮蔽环境按 {@code shelterFactor} 衰减）
     */
    public static double apparentDeltaC(double airC, double humidityPct, double windKmh, boolean sheltered, double shelterFactor) {
        double rh = clamp01(humidityPct / 100.0);
        double v = Math.max(0.0, windKmh) / 3.6; // m/s
        if (sheltered) {
            v *= clamp01(shelterFactor);
        }
        double vapour = rh * 6.105 * Math.exp(17.27 * airC / (237.7 + airC));
        double delta = 0.33 * vapour - 0.70 * v;
        double refVapour = 0.5 * 6.105 * Math.exp(17.27 * 15.0 / (237.7 + 15.0));
        double ref = 0.33 * refVapour;
        return delta - ref;
    }

    /** Advanced Weather 天气类型 → 气温距平（℃）。未列出的类型返回 0。 */
    public static double weatherDeltaC(String weather) {
        if (weather == null) {
            return 0.0;
        }
        return switch (weather) {
            case "SUNNY" -> 2.5;
            case "CLEAR" -> 1.0;
            case "CLOUDY" -> 0.0;
            case "OVERCAST" -> -1.0;
            case "MIST" -> -1.5;
            case "DRIZZLE" -> -1.0;
            case "LIGHT_RAIN" -> -2.0;
            case "HEAVY_RAIN" -> -3.5;
            case "FREEZING_RAIN" -> -4.5;
            case "THUNDERSTORM" -> -4.0;
            case "SNOW" -> -3.0;
            case "BLIZZARD" -> -8.0;
            case "HAIL" -> -4.5;
            case "FOG" -> -2.0;
            case "DENSE_FOG" -> -3.0;
            case "WINDY" -> -2.0;
            case "SANDSTORM" -> 4.0;
            // 无 Advanced Weather 时的原版回落键
            case "VANILLA_RAIN" -> -2.0;
            case "VANILLA_THUNDER" -> -4.0;
            case "VANILLA_SNOW" -> -3.0;
            default -> 0.0;
        };
    }

    /** 天气类型 → 云量（0..1），用于昼夜项阻尼。 */
    public static double cloudCover(String weather) {
        if (weather == null) {
            return 0.0;
        }
        return switch (weather) {
            case "SUNNY" -> 0.0;
            case "CLEAR" -> 0.02;
            case "CLOUDY" -> 0.45;
            case "OVERCAST" -> 0.90;
            case "MIST" -> 0.75;
            case "DRIZZLE" -> 0.80;
            case "LIGHT_RAIN" -> 0.85;
            case "HEAVY_RAIN" -> 1.0;
            case "FREEZING_RAIN" -> 0.95;
            case "THUNDERSTORM" -> 1.0;
            case "SNOW" -> 0.90;
            case "BLIZZARD" -> 1.0;
            case "HAIL" -> 1.0;
            case "FOG" -> 0.80;
            case "DENSE_FOG" -> 0.95;
            case "WINDY" -> 0.40;
            case "SANDSTORM" -> 0.70;
            case "VANILLA_RAIN" -> 0.85;
            case "VANILLA_THUNDER" -> 1.0;
            case "VANILLA_SNOW" -> 0.90;
            default -> 0.0;
        };
    }

    /** 天气类型的降水强度（0 = 无降水），用于遮蔽判定与调试展示。 */
    public static double precipitation(String weather) {
        if (weather == null) {
            return 0.0;
        }
        return switch (weather) {
            case "DRIZZLE" -> 0.25;
            case "LIGHT_RAIN", "VANILLA_RAIN", "SNOW", "VANILLA_SNOW" -> 0.5;
            case "HEAVY_RAIN", "FREEZING_RAIN", "THUNDERSTORM", "VANILLA_THUNDER", "HAIL" -> 0.75;
            case "BLIZZARD" -> 1.0;
            default -> 0.0;
        };
    }
}
