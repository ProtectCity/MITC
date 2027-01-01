package com.mitc.climate.coldsweat;

import com.mitc.Mitc;
import com.mitc.config.MitcConfig;
import com.momosoftworks.coldsweat.api.event.core.init.GatherDefaultTempModifiersEvent;
import com.momosoftworks.coldsweat.api.event.core.registry.TempModifierRegisterEvent;
import com.momosoftworks.coldsweat.api.temperature.modifier.BiomeTempModifier;
import com.momosoftworks.coldsweat.api.temperature.modifier.ElevationTempModifier;
import com.momosoftworks.coldsweat.api.temperature.modifier.ShadeTempModifier;
import com.momosoftworks.coldsweat.api.temperature.modifier.TempModifier;
import com.momosoftworks.coldsweat.api.temperature.modifier.compat.StormTempModifier;
import com.momosoftworks.coldsweat.api.util.Temperature;
import com.momosoftworks.coldsweat.api.util.placement.Matcher;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;

/**
 * mitc 与 ColdSweat 的联动（仅当 ColdSweat 已加载时由 {@link com.mitc.climate.ClimateInit} 调用）。
 *
 * <p>职责划分：主世界的「世界温度」由 mitc 气候模型统一负责（阶段温度 + 群系气候带 + 昼夜 + 海拔 +
 * 天气 + 体感 + 发动机废热）。为避免重复叠加，注册默认修正器时会移除 ColdSweat 自带的
 * 群系 / 海拔 / 阴影 / 风暴修正器，以及 Advanced Weather 自带的 ColdSweat 天气修正器；
 * 非主世界与关闭 {@code climate.enabled} 时保持 ColdSweat 原样。</p>
 */
public final class MitcColdSweatCompat {
    public static final ResourceLocation MODIFIER_ID = ResourceLocation.fromNamespaceAndPath(Mitc.MODID, "climate");

    private MitcColdSweatCompat() {
    }

    public static void init() {
        NeoForge.EVENT_BUS.addListener(MitcColdSweatCompat::onRegisterModifiers);
        NeoForge.EVENT_BUS.addListener(MitcColdSweatCompat::onGatherDefaults);
    }

    private static void onRegisterModifiers(TempModifierRegisterEvent event) {
        event.register(MODIFIER_ID, MitcClimateTempModifier::new);
    }

    private static void onGatherDefaults(GatherDefaultTempModifiersEvent event) {
        if (event.getTrait() != Temperature.Trait.WORLD) {
            return;
        }
        if (!MitcConfig.CLIMATE_ENABLED.get()) {
            return;
        }
        LivingEntity entity = event.getEntity();
        if (entity == null || !entity.level().hasChunkAt(entity.blockPosition())) {
            // 区块未加载时不改修正器表，避免弱加载实体
            return;
        }
        if (!(entity.level() instanceof ServerLevel level) || !level.dimension().equals(Level.OVERWORLD)) {
            return;
        }
        // 移除被 mitc 气候模型取代的 ColdSweat 默认世界温度修正器
        event.removeModifiers(new BiomeTempModifier(), Matcher.SAME_CLASS);
        event.removeModifiers(new ElevationTempModifier(), Matcher.SAME_CLASS);
        event.removeModifiers(new StormTempModifier(), Matcher.SAME_CLASS);
        event.removeModifiers(new ShadeTempModifier(), Matcher.SAME_CLASS);
        removeAdvancedWeatherModifier(event);
        event.addModifier(new MitcClimateTempModifier());
    }

    /**
     * Advanced Weather 自带一个 ColdSweat 天气修正器（advancedweather:weather），
     * 与 mitc 气候层的天气 / 体感项重复，故在默认修正器表中移除之。
     * 用反射拿到它的实例，避免 mitc 对 Advanced Weather 内部类形成编译期/加载期硬依赖。
     */
    private static void removeAdvancedWeatherModifier(GatherDefaultTempModifiersEvent event) {
        if (!ModList.get().isLoaded("advancedweather")) {
            return;
        }
        try {
            Class<?> cls = Class.forName("net.antopfr.advancedweather.compat.coldsweat.AWWeatherTempModifier");
            Object inst = cls.getDeclaredConstructor().newInstance();
            if (inst instanceof TempModifier modifier) {
                event.removeModifiers(modifier, Matcher.SAME_CLASS);
            }
        } catch (Throwable t) {
            Mitc.LOGGER.warn("[MITC] could not remove Advanced Weather ColdSweat modifier (will stack with mitc climate): {}",
                    t.toString());
        }
    }
}
