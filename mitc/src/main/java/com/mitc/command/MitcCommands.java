package com.mitc.command;

import com.mitc.Mitc;
import com.mitc.config.MitcConfig;
import com.mitc.core.FlashDirector;
import com.mitc.core.FlashEvent;
import com.mitc.core.MitcEvents;
import com.mitc.core.MitcSim;
import com.mitc.core.MitcState;
import com.mitc.core.Phase;
import com.mitc.engine.EngineControl;
import com.mitc.engine.EngineControlState;
import com.mitc.engine.EngineInstance;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * /mitc 调试与管理命令（权限等级 2）。发动机方块尚未实装前，用命令模拟台账，
 * 便于在存档里直接验算数值原型与结算规则。
 */
public final class MitcCommands {
    private MitcCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("mitc")
                .requires(src -> src.hasPermission(2))
                .then(Commands.literal("status").executes(ctx -> status(ctx.getSource())))
                .then(Commands.literal("temp").executes(ctx -> temp(ctx.getSource())))
                .then(Commands.literal("climate").executes(ctx -> climate(ctx.getSource())))
                .then(Commands.literal("engine")
                        .then(Commands.literal("add")
                                .then(Commands.argument("tier", IntegerArgumentType.integer(1, MitcState.TIERS))
                                        .executes(ctx -> engineChange(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "tier"), 1, true))
                                        .then(Commands.argument("count", IntegerArgumentType.integer(1, 10000))
                                                .executes(ctx -> engineChange(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "tier"), IntegerArgumentType.getInteger(ctx, "count"), true)))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("tier", IntegerArgumentType.integer(1, MitcState.TIERS))
                                        .executes(ctx -> engineChange(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "tier"), 1, false))
                                        .then(Commands.argument("count", IntegerArgumentType.integer(1, 10000))
                                                .executes(ctx -> engineChange(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "tier"), IntegerArgumentType.getInteger(ctx, "count"), false)))))
                        .then(Commands.literal("clear").executes(ctx -> engineClear(ctx.getSource())))
                        .then(Commands.literal("list").executes(ctx -> engineList(ctx.getSource())))
                        .then(Commands.literal("session")
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .then(Commands.literal("begin")
                                                .executes(ctx -> engineSession(ctx.getSource(),
                                                        BlockPosArgument.getBlockPos(ctx, "pos"), "begin", null))
                                                .then(Commands.argument("computer", BlockPosArgument.blockPos())
                                                        .executes(ctx -> engineSession(ctx.getSource(),
                                                                BlockPosArgument.getBlockPos(ctx, "pos"), "begin",
                                                                BlockPosArgument.getBlockPos(ctx, "computer")))))
                                        .then(Commands.literal("beat")
                                                .executes(ctx -> engineSession(ctx.getSource(),
                                                        BlockPosArgument.getBlockPos(ctx, "pos"), "beat", null)))
                                        .then(Commands.literal("stop")
                                                .executes(ctx -> engineSession(ctx.getSource(),
                                                        BlockPosArgument.getBlockPos(ctx, "pos"), "stop", null))))))
                .then(Commands.literal("supply")
                        .then(Commands.argument("value", DoubleArgumentType.doubleArg(0.0, 1.0))
                                .executes(ctx -> supply(ctx.getSource(), DoubleArgumentType.getDouble(ctx, "value")))))
                .then(Commands.literal("overload").executes(ctx -> overload(ctx.getSource())))
                .then(Commands.literal("set")
                        .then(Commands.literal("move")
                                .then(Commands.argument("value", DoubleArgumentType.doubleArg(0.0))
                                        .executes(ctx -> setValue(ctx.getSource(), true, DoubleArgumentType.getDouble(ctx, "value")))))
                        .then(Commands.literal("speed")
                                .then(Commands.argument("value", DoubleArgumentType.doubleArg(0.0))
                                        .executes(ctx -> setValue(ctx.getSource(), false, DoubleArgumentType.getDouble(ctx, "value"))))))
                .then(Commands.literal("flash")
                        .then(Commands.literal("status").executes(ctx -> flashStatus(ctx.getSource())))
                        .then(Commands.literal("start")
                                .then(Commands.literal("survive").executes(ctx -> flashStart(ctx.getSource(), true)))
                                .then(Commands.literal("fail").executes(ctx -> flashStart(ctx.getSource(), false))))
                        .then(Commands.literal("skip").executes(ctx -> flashSkip(ctx.getSource()))))
                .then(Commands.literal("reset").executes(ctx -> reset(ctx.getSource()))));
    }

    private static MitcState state(CommandSourceStack src) {
        return MitcEvents.getState(src.getServer());
    }

    private static int reply(CommandSourceStack src, String text) {
        src.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private static int status(CommandSourceStack src) {
        MitcState s = state(src);
        ServerLevel overworld = src.getServer().overworld();
        int worldDay = overworld == null ? 0 : (int) (overworld.getGameTime() / 24000L);
        reply(src, String.format("§6[MITC]§r 世界日=%d（模组日=%d） 阶段=%s%s",
                worldDay, s.getDay(), phaseName(s.getPhase()),
                s.getPhase() == Phase.FAILED && !s.getFailReason().isEmpty() ? " 原因：" + s.getFailReason() : ""));
        if (overworld != null) {
            reply(src, String.format("  主世界高度：Y=%d..%d（height=%d）",
                    overworld.getMinBuildHeight(), overworld.getMaxBuildHeight() - 1, overworld.getHeight()));
        }
        reply(src, String.format("  move=%.1f / M_survive=%.1f / M_target=%.1f",
                s.getMove(), MitcConfig.M_SURVIVE.get(), MitcConfig.M_TARGET.get()));
        reply(src, String.format("  speed=%.2f  vspeed=%.3f  stable(当前)=%.1f  drive(当前)=%.1f  supply=%.2f",
                s.getSpeed(), s.getVspeed(), MitcSim.engineStable(s), MitcSim.engineDrive(s), s.getSupply()));
        reply(src, String.format("  温度=%.2f℃  抵达日=%s  引擎总数=%d（已过载标记=%d，已爆炸=%d）",
                MitcSim.temperature(s), s.getArrivalDay() > 0 ? String.valueOf(s.getArrivalDay()) : "-",
                s.totalEngines(), s.totalOverloaded(), s.getExplodedEngines()));
        if (s.totalEngines() > 0) {
            StringBuilder sb = new StringBuilder("  发动机：");
            for (int i = 0; i < MitcState.TIERS; i++) {
                int n = s.getEngine(i) + s.countActiveInstances(i);
                if (n > 0) {
                    sb.append(String.format("T%d×%d ", i + 1, n));
                }
            }
            reply(src, sb.toString().trim());
        }
        int active = 0;
        int frozen = 0;
        int waiting = 0;
        int fault = 0;
        int exploded = 0;
        for (EngineInstance inst : s.getInstances()) {
            if (inst.exploded) {
                exploded++;
                continue;
            }
            switch (inst.controlState) {
                case ACTIVE -> active++;
                case FROZEN -> frozen++;
                case FAULT -> fault++;
                case NONE -> waiting++;
            }
        }
        int instOver = 0;
        for (EngineInstance inst : s.getInstances()) {
            if (inst.overloaded && !inst.exploded) {
                instOver++;
            }
        }
        reply(src, String.format("  多方块实例：受控=%d 冻结=%d 待握手=%d 失控=%d 过载=%d 已爆炸=%d（/mitc engine list 查看明细）",
                active, frozen, waiting, fault, instOver, exploded));
        MitcSim.OverloadResult check = MitcSim.checkOverload(s);
        reply(src, "  补救过载：" + (check == MitcSim.OverloadResult.OK ? "§a可启用§r" : "§c不可用§r（" + overloadReason(check) + "）")
                + (s.isOverloadUsed() ? " §7[已使用]§r" : ""));
        reply(src, String.format("  外推预测第 %d 日 move=%.1f",
                MitcConfig.FLASH_DAY.get() - 1,
                s.getMove() + Math.max(0, (MitcConfig.FLASH_DAY.get() - 1) - s.getDay()) * s.getSpeed()));
        return 1;
    }

    private static int temp(CommandSourceStack src) {
        MitcState s = state(src);
        return reply(src, String.format("§6[MITC]§r 当前地表温度 %.2f℃（day=%d, move=%.1f）",
                MitcSim.temperature(s), s.getDay(), s.getMove()));
    }

    private static int climate(CommandSourceStack src) {
        ServerLevel level = src.getLevel();
        BlockPos pos = BlockPos.containing(src.getPosition());
        com.mitc.climate.ClimateService.Breakdown b = com.mitc.climate.ClimateService.evaluate(level, pos);
        if (b == null) {
            return reply(src, "§6[MITC]§r 气候层只在主世界启用（当前维度：" + level.dimension().location() + "）");
        }
        reply(src, String.format("§6[MITC]§r 气候层 @ %d,%d,%d（%s，天空暴露=%s（密闭判定），天气=%s/[%s]，云量=%.2f，湿度=%.0f%%，风速=%.1f km/h）",
                pos.getX(), pos.getY(), pos.getZ(), level.dimension().location(),
                b.skyExposed() ? "是" : "否", b.weatherType(), b.weatherSource(), b.cloud(), b.humidityPct(), b.windKmh()));
        reply(src, String.format("  气温 = 阶段 %.2f + 群系 %+.2f + 昼夜 %+.2f + 海拔 %+.2f + 天气 %+.2f = %.2f℃",
                b.astroC(), b.biomeDeltaC(), b.diurnalC(), b.altitudeC(), b.weatherC(), b.airC()));
        reply(src, String.format("  体感 %+.2f℃（风寒/闷热），发动机废热 %+.2f℃（附近在线 %d 台）→ 终值 %.2f℃ = ColdSweat 世界温度 %.3f（%.0f℃/MC 单位）",
                b.apparentC(), b.engineC(), b.engineCount(), b.feltC(), b.mcTemp(), com.mitc.climate.ClimateModel.C_PER_MC));
        reply(src, "  §7ColdSweat 主世界默认修正器（群系/海拔/阴影/风暴）与 AW 自带 ColdSweat 修正器已由 mitc 接管；"
                + "关闭 config 的 climate.enabled 可还原。§r");
        return 1;
    }

    private static int engineChange(CommandSourceStack src, int tier, int count, boolean add) {
        MitcState s = state(src);
        int idx = tier - 1;
        int before = s.getEngine(idx);
        int after = add ? before + count : Math.max(0, before - count);
        s.setEngine(idx, after);
        s.setDirty();
        return reply(src, String.format("§6[MITC]§r T%d 发动机数量 %d -> %d（当前 stable=%.1f, drive=%.1f）",
                tier, before, after, MitcSim.engineStable(s), MitcSim.engineDrive(s)));
    }

    private static int engineList(CommandSourceStack src) {
        MitcState s = state(src);
        if (s.getInstances().isEmpty()) {
            return reply(src, "§6[MITC]§r 暂无行星发动机实例（在创造标签页「MITC：核心」拿控制器放下即可自动登记；引擎结构由玩家自行搭建）");
        }
        reply(src, "§6[MITC]§r 行星发动机实例（共 " + s.getInstances().size() + " 台）：");
        for (EngineInstance inst : s.getInstances()) {
            reply(src, "  " + inst.describe());
        }
        return 1;
    }

    private static int engineSession(CommandSourceStack src, BlockPos pos, String action, BlockPos computerPos) {
        MitcState s = state(src);
        EngineInstance inst = s.findInstance(src.getLevel().dimension(), pos);
        if (inst == null) {
            return reply(src, "§c[MITC]§r 该位置没有已登记的行星发动机实例（放下控制器后稍等片刻自动登记）");
        }
        long now = src.getServer().overworld().getGameTime();
        switch (action) {
            case "begin" -> {
                if (inst.exploded) {
                    return reply(src, "§c[MITC]§r 实例 #" + inst.id + " 已爆炸，无法建立控制会话。");
                }
                if (!inst.online) {
                    return reply(src, "§c[MITC]§r 实例 #" + inst.id + " 结构不完整，无法建立控制会话。");
                }
                EngineControl.beginSession(s, inst, now, computerPos);
                return reply(src, "§6[MITC]§r 实例 #" + inst.id + " 握手成功：控制态 -> " + inst.controlLabel()
                        + (computerPos != null ? "（电脑 " + computerPos.toShortString() + "）" : "")
                        + "；心跳租约 " + MitcConfig.ENGINE_LEASE_TICKS.get() + " tick");
            }
            case "beat" -> {
                boolean ok = EngineControl.heartbeat(s, inst, now);
                return reply(src, ok
                        ? "§6[MITC]§r 实例 #" + inst.id + " 心跳已刷新：控制态 " + inst.controlLabel()
                        : "§c[MITC]§r 实例 #" + inst.id + " 无法心跳（当前 " + inst.controlLabel() + "，需先握手）");
            }
            case "stop" -> {
                EngineControl.fail(s, inst, EngineControl.FAULT_STOPPED);
                return reply(src, "§6[MITC]§r 实例 #" + inst.id + " 显式停机：控制态 -> " + inst.controlLabel() + "（立即退出在线）");
            }
            default -> {
                return 0;
            }
        }
    }

    private static int engineClear(CommandSourceStack src) {
        MitcState s = state(src);
        for (int i = 0; i < MitcState.TIERS; i++) {
            s.setEngine(i, 0);
        }
        s.setDirty();
        return reply(src, "§6[MITC]§r 已清空发动机台账（过载标记保留）。");
    }

    private static int supply(CommandSourceStack src, double value) {
        MitcState s = state(src);
        s.setSupply(value);
        s.setDirty();
        return reply(src, String.format("§6[MITC]§r 供料系数设为 %.2f（目标速度 = supply × stable）", value));
    }

    private static int overload(CommandSourceStack src) {
        MitcState s = state(src);
        MitcSim.OverloadResult result = MitcSim.tryOverload(s, src.getServer().overworld().getRandom());
        if (result == MitcSim.OverloadResult.OK) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < MitcState.TIERS; i++) {
                int boom = s.getExplosionDay(i);
                if (boom > 0) {
                    sb.append(String.format("调试台账 T%d×%d@第%d日 ", i + 1, s.getOverloaded(i), boom));
                }
            }
            int instMarked = 0;
            int minBoom = Integer.MAX_VALUE;
            int maxBoom = 0;
            for (EngineInstance inst : s.getInstances()) {
                if (inst.overloaded && !inst.exploded) {
                    instMarked++;
                    minBoom = Math.min(minBoom, inst.explosionDay);
                    maxBoom = Math.max(maxBoom, inst.explosionDay);
                }
            }
            if (instMarked > 0) {
                sb.append(String.format("实例×%d@第%d–%d日 ", instMarked, minBoom, maxBoom));
            }
            return reply(src, String.format("§6[MITC]§r 补救过载已启用：speed ×1.5 -> %.2f；打标：%s",
                    s.getSpeed(), sb.length() == 0 ? "无（当前无在线发动机）" : sb.toString().trim()));
        }
        return reply(src, "§c[MITC]§r 无法启用补救过载：" + overloadReason(result));
    }

    private static int setValue(CommandSourceStack src, boolean move, double value) {
        MitcState s = state(src);
        if (move) {
            s.setMove(value);
        } else {
            s.setSpeed(value);
        }
        s.setDirty();
        return reply(src, String.format("§6[MITC]§r 已设 %s=%.1f（调试用）", move ? "move" : "speed", value));
    }

    private static int flashStatus(CommandSourceStack src) {
        MitcState s = state(src);
        ServerLevel ow = src.getServer().overworld();
        long elapsed = ow == null ? 0L : Math.max(0L, ow.getGameTime() - s.getFlashStartGameTime());
        String decided = s.isFlashDecided() ? (s.isSurvivedFlash() ? "幸存" : "失败") : "未判定";
        return reply(src, String.format(
                "§6[MITC]§r 氦闪演出：%s（event=%s，结果=%s，已过=%dt） 时长 grow=%dt peak=%dt shrink=%dt whiteout=%dt"
                        + "（/mitc flash start survive|fail 强制开演，/mitc flash skip 跳过演出）",
                FlashDirector.stageName(s.getFlashEvent()), s.getFlashEvent().key, decided, elapsed,
                MitcConfig.FLASH_GROW_TICKS.get(), MitcConfig.FLASH_PEAK_TICKS.get(),
                MitcConfig.FLASH_SHRINK_TICKS.get(), MitcConfig.FLASH_WHITE_TICKS.get()));
    }

    private static int flashStart(CommandSourceStack src, boolean survive) {
        MitcState s = state(src);
        if (s.getPhase() == Phase.ARRIVED) {
            return reply(src, "§c[MITC]§r 已抵达阶段不再播放氦闪演出（先 /mitc reset）。");
        }
        if (s.getFlashEvent().isPlaying()) {
            return reply(src, "§c[MITC]§r 氦闪演出正在进行中（当前 " + FlashDirector.stageName(s.getFlashEvent()) + "）。");
        }
        FlashDirector.begin(src.getServer(), s, survive);
        return reply(src, "§6[MITC]§r 氦闪演出已强制开始：" + (survive
                ? "幸存分支（太阳渐大 → 峰值 → 急缩抛射 → 流浪期/永夜）"
                : "失败分支（太阳渐大 → 峰值 → 白屏 → FAILED）"));
    }

    private static int flashSkip(CommandSourceStack src) {
        MitcState s = state(src);
        FlashEvent ev = s.getFlashEvent();
        if (ev == FlashEvent.DONE) {
            return reply(src, "§c[MITC]§r 当前没有进行中的氦闪演出（已结束）。");
        }
        if (ev == FlashEvent.IDLE && !s.isFlashDecided()) {
            FlashDirector.decide(s, s.getDay());
        }
        FlashDirector.finish(src.getServer(), s);
        return reply(src, "§6[MITC]§r 氦闪演出已跳过：结果="
                + (s.isSurvivedFlash() ? "幸存 → 流浪期" : "失败 → FAILED"));
    }

    private static int reset(CommandSourceStack src) {
        MitcState s = state(src);
        MinecraftServer server = src.getServer();
        int worldDay = server.overworld() == null ? 0 : (int) (server.overworld().getGameTime() / 24000L);
        s.setDay(worldDay);
        s.setInitialized(true);
        s.setMove(0.0);
        s.setSpeed(0.0);
        s.setVspeed(0.0);
        s.setStable(0.0);
        s.setDrive(0.0);
        s.setSupply(1.0);
        s.setPhase(Phase.ESCAPE);
        s.setSurvivedFlash(false);
        s.setFlashEvent(FlashEvent.IDLE);
        s.setFlashStartGameTime(0L);
        s.setFlashDecided(false);
        s.setOverloadUsed(false);
        s.setArrivalDay(-1);
        s.setArrivalClockApplied(false);
        s.setFailReason("");
        for (int i = 0; i < MitcState.TIERS; i++) {
            s.setEngine(i, 0);
            s.setOverloaded(i, 0);
            s.setExplosionDay(i, 0);
        }
        s.clearInstances();
        s.setDirty();
        Mitc.LOGGER.info("[MITC] state reset by command at world day {}", worldDay);
        return reply(src, "§6[MITC]§r 已重置状态（day 对齐当前世界日，move/speed/调试台账/实例/过载标记清零；已成形控制器会在下次扫描重新组合）。");
    }

    private static String phaseName(Phase phase) {
        return switch (phase) {
            case ESCAPE -> "逃逸期";
            case WANDER -> "流浪期";
            case ARRIVED -> "已抵达";
            case FAILED -> "失败";
        };
    }

    private static String overloadReason(MitcSim.OverloadResult r) {
        return switch (r) {
            case OK -> "可用";
            case WRONG_PHASE -> "不在逃逸期";
            case ALREADY_USED -> "已使用过唯一机会";
            case AFTER_WINDOW -> "已过第 " + MitcConfig.OVERLOAD_LAST_DAY.get() + " 日窗口";
            case ALREADY_REACHED -> "move 已达 M_survive（硬性禁用）";
            case PREDICTED_REACHED -> "按当前 speed 外推至第 " + (MitcConfig.FLASH_DAY.get() - 1) + " 日可达 M_survive";
        };
    }
}
