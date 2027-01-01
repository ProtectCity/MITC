package com.mitc.climate.coldsweat;

import com.mitc.climate.ClimateModel;
import com.mitc.climate.ClimateService;
import com.mitc.config.MitcConfig;
import com.momosoftworks.coldsweat.api.temperature.modifier.TempModifier;
import com.momosoftworks.coldsweat.api.util.Temperature;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;

import java.util.function.Function;

/**
 * mitc 气候层在 ColdSweat 里的世界温度修正器（id: {@code mitc:climate}）。
 *
 * <p>ColdSweat 的 WORLD 修正器链从 0 起算并累加各修正器；本修正器直接加上 mitc 气候模型算出的
 * 世界温度（MC 单位 = ℃ / 25）。冷 sweat 的区块热源、水温、装备等其它修正器仍叠加在其上。</p>
 */
public class MitcClimateTempModifier extends TempModifier {
    public MitcClimateTempModifier() {
        tickRate(20);
    }

    @Override
    protected Function<Double, Double> calculate(LivingEntity entity, Temperature.Trait trait) {
        if (trait != Temperature.Trait.WORLD) {
            return d -> d;
        }
        if (!(entity.level() instanceof ServerLevel level) || !level.dimension().equals(Level.OVERWORLD)) {
            return d -> d;
        }
        if (!MitcConfig.CLIMATE_ENABLED.get()) {
            return d -> d;
        }
        BlockPos pos = entity.blockPosition();
        double feltC = ClimateService.feltC(level, pos);
        if (Double.isNaN(feltC)) {
            return d -> d;
        }
        double mc = ClimateModel.cToMc(feltC);
        if (Double.isNaN(mc) || Double.isInfinite(mc)) {
            return d -> d;
        }
        return d -> d + mc;
    }
}
