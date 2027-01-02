package com.mitc;

import com.mitc.config.MitcConfig;
import com.mitc.core.MitcEvents;
import com.mitc.engine.MitcBlocks;
import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

/**
 * MITC 核心模组（modid: mitc）—— 整合包「核心玩法」载体。
 *
 * <p>本模组承载《MinecraftIsTooCold》（MITC）中无法用 KubeJS 实现的服务端逻辑与客户端界面
 * （游戏日结算、隐藏变量 speed/vspeed/move、温度轨、发动机实例与控制会话等）。
 * 质量提升与兼容修复类内容属于 {@code mitc_compat}（mitcc），不放在本模组。</p>
 *
 * <p>约定：凡由 KubeJS 侧新增或魔改、且需要自定义命名空间的内容，统一使用
 * {@link #KUBEJS_NAMESPACE}（{@code mitck}）；模组本体的注册名仍使用 {@link #MODID}（{@code mitc}）。</p>
 */
@Mod(Mitc.MODID)
public class Mitc {
    /** 模组 ID，与 neoforge.mods.toml 中的 modId 一致。 */
    public static final String MODID = "mitc";
    /** KubeJS 内容的命名空间（资源包 assets/mitck、数据包 data/mitck、配方 ID mitck:*）。 */
    public static final String KUBEJS_NAMESPACE = "mitck";
    /** 通用日志。 */
    public static final Logger LOGGER = LogUtils.getLogger();

    /** mitc 命名空间下的资源位置（{@code mitc:<path>}）。 */
    public static net.minecraft.resources.ResourceLocation rl(String path) {
        return net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(MODID, path);
    }

    public Mitc(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.COMMON, MitcConfig.SPEC);
        NeoForge.EVENT_BUS.addListener(MitcEvents::onServerTick);
        NeoForge.EVENT_BUS.addListener(MitcEvents::onServerStarted);
        NeoForge.EVENT_BUS.addListener(MitcEvents::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(MitcEvents::onPlayerLoggedIn);
        com.mitc.net.MitcNetwork.init(modEventBus);
        MitcBlocks.register(modEventBus);
        com.mitc.engine.MitcSounds.register(modEventBus);
        if (net.neoforged.fml.ModList.get().isLoaded("computercraft")) {
            com.mitc.compat.cc.EngineCcIntegration.init(modEventBus);
        }
        com.mitc.climate.ClimateInit.init();
        LOGGER.info("MITC core loaded (modid={}, kubejs namespace={})", MODID, KUBEJS_NAMESPACE);
    }
}
