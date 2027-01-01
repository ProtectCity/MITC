package com.mitc.debug;

import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

/**
 * MITC Debug（modid: mitc_debug，简称 mitcd）—— 面向 AI 的只读调试模组。
 *
 * <p>本模组不注册任何方块/物品、不改动任何游戏状态；它把 mitc 的状态、配置、气候层、
 * 发动机实例、世界与玩家信息以 JSON 形式导出到 {@code <gameDir>/mitcd/} 并提供
 * {@code /mitcd} 命令进行分段查询。所有信息面向机器解析，不追求人类可读性。</p>
 */
@Mod(Mitcd.MODID)
public class Mitcd {
    /** 模组 ID，与 neoforge.mods.toml 中的 modId 一致。 */
    public static final String MODID = "mitc_debug";
    /** 简称（命令与输出目录名）。 */
    public static final String SHORT = "mitcd";
    /** 日志。 */
    public static final Logger LOGGER = LogUtils.getLogger();

    public Mitcd(IEventBus modEventBus, ModContainer modContainer) {
        MitcdEvents.register();
        OptionsGuard.snapshotOnLaunch();
        MitcdWatchLauncher.ensureRunning();
        LOGGER.info("[mitcd] loaded (modid={}, short={})", MODID, SHORT);
    }
}
