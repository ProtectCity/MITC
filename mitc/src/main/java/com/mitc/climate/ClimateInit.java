package com.mitc.climate;

import com.mitc.Mitc;
import com.mitc.climate.coldsweat.MitcColdSweatCompat;
import net.neoforged.fml.ModList;

/**
 * 气候层入口：按已安装模组决定挂接哪些联动。
 *
 * <ul>
 *   <li>ColdSweat 存在 → 注册 {@code mitc:climate} 世界温度修正器并接管主世界世界温度；</li>
 *   <li>Advanced Weather 存在 → 由 {@link WeatherProbe} 自动走其公共 API 采样天气 / 湿度 / 风速；</li>
 *   <li>两者都没有 → 气候层仍可在 /mitc climate 调试输出中使用原版天气回落。</li>
 * </ul>
 */
public final class ClimateInit {
    private ClimateInit() {
    }

    public static void init() {
        if (ModList.get().isLoaded("cold_sweat")) {
            try {
                MitcColdSweatCompat.init();
                Mitc.LOGGER.info("[MITC] climate layer linked with ColdSweat (advancedweather={})",
                        ModList.get().isLoaded("advancedweather"));
            } catch (Throwable t) {
                Mitc.LOGGER.error("[MITC] failed to link climate layer with ColdSweat", t);
            }
        } else {
            Mitc.LOGGER.info("[MITC] ColdSweat not installed, climate layer runs in debug-only mode");
        }
    }
}
