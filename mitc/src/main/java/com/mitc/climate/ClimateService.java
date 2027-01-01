package com.mitc.climate;

import com.mitc.config.MitcConfig;
import com.mitc.core.MitcEvents;
import com.mitc.core.MitcSim;
import com.mitc.core.MitcState;
import com.mitc.engine.EngineInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/**
 * mitc 气候层：把行星阶段温度（设计稿 2.6）与现实的温度机制合成「环境体感温度」，再交给 ColdSweat 作为世界温度。
 *
 * <pre>
 *   T_air  = T_astro(day, move)                 §2.6 行星阶段温度（℃）
 *          + ΔT_biome(biome − 15℃)              群系气候带距平
 *          + ΔT_diurnal(dayTime, 云量, 遮蔽)     昼夜（太阳辐射 / 夜间辐射冷却）
 *          + ΔT_altitude(y − 64)                垂直递减率（默认 6.5℃/km）
 *          + ΔT_weather(AW 天气类型 × 遮蔽)      云雨/暴雪/沙尘暴的降温或升温
 *   T_felt = T_air
 *          + ΔT_apparent(T_air, AW 湿度, AW 风速) 体感温度（风寒 / 闷热，Apparent Temperature 公式）
 *          + ΔT_engine(附近运行中的行星发动机)    发动机废热（距离平方衰减）
 * </pre>
 *
 * <p>所有量以摄氏度计算，输出时除以 25 转成 ColdSweat 的 MC 单位。</p>
 */
public final class ClimateService {
    private ClimateService() {
    }

    /** 一次完整的气候计算明细（供 ColdSweat 修正器与 /mitc climate 使用）。 */
    public record Breakdown(
            double astroC,
            double biomeDeltaC,
            double diurnalC,
            double altitudeC,
            double weatherC,
            double airC,
            double apparentC,
            double engineC,
            double feltC,
            double mcTemp,
            double humidityPct,
            double windKmh,
            double cloud,
            String weatherType,
            String weatherSource,
            boolean skyExposed,
            int engineCount) {
    }

    /**
     * 计算 {@code level} 中坐标 {@code pos} 处的环境体感温度（℃）。
     * 非主世界返回 {@link Double#NaN}（非主世界沿用 ColdSweat 自带维度温度，不接管）。
     */
    public static double feltC(ServerLevel level, BlockPos pos) {
        Breakdown b = evaluate(level, pos);
        return b == null ? Double.NaN : b.feltC();
    }

    /** 完整明细；非主世界或世界状态不可用时返回 {@code null}。 */
    public static Breakdown evaluate(ServerLevel level, BlockPos pos) {
        if (level == null || !level.dimension().equals(Level.OVERWORLD)) {
            return null;
        }
        MinecraftServer server = level.getServer();
        if (server == null) {
            return null;
        }
        MitcState state = MitcEvents.getState(server);

        // 1) 行星阶段温度（设计稿 2.6）
        double astroC = MitcConfig.CLIMATE_ASTRO_ENABLED.get()
                ? MitcSim.temperature(state)
                : MitcConfig.CLIMATE_BIOME_REF_C.get();

        // 2) 群系气候带距平（原版群系温度 0..2 视作 ×20℃）
        double biomeC = level.getBiome(pos).value().getBaseTemperature() * 20.0;
        double biomeDelta = biomeC - MitcConfig.CLIMATE_BIOME_REF_C.get();

        // 3) 天气 / 大气采样（Advanced Weather 或原版回落）
        WeatherSample wx = WeatherProbe.sample(level, pos);
        double cloud = ClimateModel.cloudCover(wx.type());
        // 密闭空间判定（有界洪泛求是否与天空连通，而非仅看头顶一格）
        boolean skyExposed = SkyExposure.isExposedToSky(level, pos);
        double exposureDamp = skyExposed ? 1.0 : ClimateModel.clamp(MitcConfig.CLIMATE_WEATHER_SHELTER_FACTOR.get(), 0.0, 1.0);

        // 4) 昼夜
        double diurnalC = ClimateModel.diurnalC(level.getDayTime(), MitcConfig.CLIMATE_DIURNAL_C.get(), cloud,
                skyExposed, MitcConfig.CLIMATE_SHELTER_FACTOR.get());

        // 5) 海拔垂直递减
        double altitudeC = ClimateModel.altitudeC(pos.getY(), MitcConfig.CLIMATE_SEA_LEVEL.get(),
                MitcConfig.CLIMATE_LAPSE_C_PER_BLOCK.get());

        // 6) 天气类型距平
        double weatherC = ClimateModel.weatherDeltaC(wx.type()) * exposureDamp;

        double airC = astroC + biomeDelta + diurnalC + altitudeC + weatherC;

        // 7) 体感温度（风寒 / 闷热）
        double apparentC = MitcConfig.CLIMATE_APPARENT_ENABLED.get()
                ? ClimateModel.apparentDeltaC(airC, wx.humidityPct(), wx.windKmh(), !skyExposed,
                        MitcConfig.CLIMATE_SHELTER_FACTOR.get())
                : 0.0;

        // 8) 行星发动机废热
        EngineHeat heat = engineHeatC(state, level, pos);
        double engineC = MitcConfig.CLIMATE_ENGINE_HEAT_ENABLED.get() ? heat.heatC : 0.0;

        double feltC = ClimateModel.clamp(airC + apparentC + engineC,
                MitcConfig.CLIMATE_MIN_C.get(), MitcConfig.CLIMATE_MAX_C.get());

        return new Breakdown(astroC, biomeDelta, diurnalC, altitudeC, weatherC, airC, apparentC, engineC, feltC,
                ClimateModel.cToMc(feltC), wx.humidityPct(), wx.windKmh(), cloud, wx.type(), wx.source(),
                skyExposed, heat.count);
    }

    private record EngineHeat(double heatC, int count) {
        private static final EngineHeat NONE = new EngineHeat(0.0, 0);
    }

    /** 附近在线发动机的辐射废热（℃）。距离衰减 (1 − d/R)^2，仅在主世界生效。 */
    private static EngineHeat engineHeatC(MitcState state, ServerLevel level, BlockPos pos) {
        if (!MitcConfig.CLIMATE_ENGINE_HEAT_ENABLED.get()) {
            return EngineHeat.NONE;
        }
        double radius = MitcConfig.CLIMATE_ENGINE_HEAT_RADIUS.get();
        if (radius <= 0.0) {
            return EngineHeat.NONE;
        }
        double peak = MitcConfig.CLIMATE_ENGINE_HEAT_T1_C.get();
        double cx = pos.getX() + 0.5;
        double cy = pos.getY() + 0.5;
        double cz = pos.getZ() + 0.5;
        double total = 0.0;
        int count = 0;
        for (EngineInstance inst : state.getInstances()) {
            if (!inst.isActive() || inst.tier != 1) {
                continue;
            }
            if (!inst.dimension.equals(level.dimension().location())) {
                continue;
            }
            double dx = inst.pos.getX() + 0.5 - cx;
            double dy = inst.pos.getY() + 0.5 - cy;
            double dz = inst.pos.getZ() + 0.5 - cz;
            double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (d <= radius) {
                double f = 1.0 - d / radius;
                total += peak * f * f;
                count++;
            }
        }
        return count == 0 ? EngineHeat.NONE : new EngineHeat(total, count);
    }
}
