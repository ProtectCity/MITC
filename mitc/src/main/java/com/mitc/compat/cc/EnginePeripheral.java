package com.mitc.compat.cc;

import com.mitc.Mitc;
import com.mitc.core.MitcEvents;
import com.mitc.core.MitcSim;
import com.mitc.core.MitcState;
import com.mitc.engine.EngineControl;
import com.mitc.engine.EngineControlState;
import com.mitc.engine.EngineControllerBlockEntity;
import com.mitc.engine.EngineInstance;
import com.mitc.engine.PeripheralBridge;
import dan200.computercraft.api.lua.IArguments;
import dan200.computercraft.api.lua.ILuaContext;
import dan200.computercraft.api.lua.IComputerSystem;
import dan200.computercraft.api.lua.LuaException;
import dan200.computercraft.api.lua.MethodResult;
import dan200.computercraft.api.peripheral.AttachedComputerSet;
import dan200.computercraft.api.peripheral.IComputerAccess;
import dan200.computercraft.api.peripheral.IDynamicPeripheral;
import dan200.computercraft.api.peripheral.IPeripheral;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

/**
 * 行星发动机控制器对外暴露的 CC 外设 {@code planetary_engine}（设计 §3.4.1 / M2）。
 *
 * <p>接口只暴露底层传感器与执行器，不提供"自动运行模式"：程序需自己轮询状态、维持心跳、
 * 实现启动序列。可写方法只改运行参数（供料/推力/冷却/热输出）与发起握手/心跳/停机，
 * 不触碰 {@code speed}/{@code move}/{@code speed_stable} 等结算字段。</p>
 *
 * <p>只读：{@code getState / getStatus / getTemperature}；可写：{@code start / heartbeat / stop /
 * setSupply / setThrust / setCooling / setHeatOutput}。</p>
 */
public final class EnginePeripheral implements IDynamicPeripheral, PeripheralBridge {
    private static final String TYPE = "planetary_engine";
    private static final String[] METHODS = {
            "getState", "getStatus", "getTemperature",
            "start", "heartbeat", "stop",
            "setSupply", "setThrust", "setCooling", "setHeatOutput"
    };

    private final EngineControllerBlockEntity controller;
    private final AttachedComputerSet computers = new AttachedComputerSet();

    public EnginePeripheral(EngineControllerBlockEntity controller) {
        this.controller = controller;
    }

    @Override
    public String getType() {
        return TYPE;
    }

    @Override
    public String[] getMethodNames() {
        return METHODS.clone();
    }

    @Override
    public boolean equals(IPeripheral other) {
        return this == other || (other instanceof EnginePeripheral p && p.controller == this.controller);
    }

    @Override
    public void attach(IComputerAccess computer) {
        computers.add(computer);
        BlockPos cp = null;
        ResourceLocation cd = null;
        if (computer instanceof IComputerSystem sys) {
            try {
                cp = sys.getPosition();
                cd = sys.getLevel().dimension().location();
            } catch (Throwable ignored) {
                // 拿不到电脑坐标时退化为只按发动机区块冻结（computerPos 保持原值）
            }
        }
        controller.onPeripheralAttached(this, cp, cd);
    }

    @Override
    public void detach(IComputerAccess computer) {
        computers.remove(computer);
        controller.onPeripheralDetached(this, computers.hasComputers());
    }

    @Override
    public void onControllerUnloaded() {
        // 控制器区块卸载：外设实体已失效，电脑侧会在区块恢复后重新 discovery；先标记为未连接，
        // 但此时 tickServer 会先因区块未加载进入 FROZEN，不会误判为外设断开。
        controller.onPeripheralDetached(this, false);
    }

    @Override
    public MethodResult callMethod(IComputerAccess computer, ILuaContext context, int method, IArguments args) throws LuaException {
        if (!(controller.getLevel() instanceof ServerLevel level)) {
            throw new LuaException("engine controller is not on a server level");
        }
        MitcState state = MitcEvents.getState(level.getServer());
        BlockPos pos = controller.getBlockPos();
        EngineInstance inst = state.findInstance(level.dimension(), pos);
        if (inst != null) {
            refreshLink(level, state, inst, computer);
        }
        long now = level.getGameTime();
        return switch (method) {
            case 0 -> getState(inst);
            case 1 -> getStatus(state, inst, now);
            case 2 -> getTemperature(state, inst);
            case 3 -> start(state, inst, now);
            case 4 -> heartbeat(state, inst, now);
            case 5 -> stop(state, inst);
            case 6 -> setCommand(state, inst, args, 0);
            case 7 -> setCommand(state, inst, args, 1);
            case 8 -> setCommand(state, inst, args, 2);
            case 9 -> setCommand(state, inst, args, 3);
            default -> throw new LuaException("unknown method");
        };
    }

    // ------------------------------------------------------------------ methods

    private MethodResult getState(EngineInstance inst) {
        return MethodResult.of(inst == null ? EngineControlState.NONE.name() : inst.controlState.name());
    }

    private MethodResult getTemperature(MitcState state, EngineInstance inst) throws LuaException {
        requireInstance(inst);
        return MethodResult.of(MitcSim.temperature(state));
    }

    private MethodResult start(MitcState state, EngineInstance inst, long now) throws LuaException {
        requireInstance(inst);
        if (inst.exploded) {
            throw new LuaException("engine has exploded");
        }
        if (!inst.online) {
            throw new LuaException("engine structure is incomplete");
        }
        boolean ok;
        if (inst.controlState == EngineControlState.NONE || inst.controlState == EngineControlState.FAULT) {
            ok = EngineControl.beginSession(state, inst, now, inst.computerPos);
        } else {
            ok = EngineControl.heartbeat(state, inst, now);
        }
        if (!ok) {
            throw new LuaException("handshake rejected (state=" + inst.controlState.name() + ", fault=" + inst.faultCode + ")");
        }
        return MethodResult.of(true, inst.controlState.name());
    }

    private MethodResult heartbeat(MitcState state, EngineInstance inst, long now) throws LuaException {
        requireInstance(inst);
        boolean ok = EngineControl.heartbeat(state, inst, now);
        return MethodResult.of(ok, inst.controlState.name(), inst.faultCode);
    }

    private MethodResult stop(MitcState state, EngineInstance inst) throws LuaException {
        requireInstance(inst);
        EngineControl.fail(state, inst, EngineControl.FAULT_STOPPED);
        return MethodResult.of(true, inst.controlState.name(), inst.faultCode);
    }

    private MethodResult setCommand(MitcState state, EngineInstance inst, IArguments args, int which) throws LuaException {
        requireInstance(inst);
        double value = args.getFiniteDouble(0);
        if (value < 0.0 || value > 1.0) {
            throw new LuaException("value must be between 0 and 1");
        }
        if (inst.controlState != EngineControlState.ACTIVE && inst.controlState != EngineControlState.FROZEN) {
            throw new LuaException("no control session (call start() first)");
        }
        switch (which) {
            case 0 -> inst.supplyTarget = value;
            case 1 -> inst.thrustTarget = value;
            case 2 -> inst.coolingLevel = value;
            case 3 -> inst.heatOutput = value;
            default -> throw new LuaException("unknown command");
        }
        state.setDirty();
        return MethodResult.of(value, inst.controlState.name());
    }

    private MethodResult getStatus(MitcState state, EngineInstance inst, long now) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (inst == null) {
            map.put("registered", false);
            map.put("structure", false);
            map.put("state", EngineControlState.NONE.name());
            map.put("fault", "");
            return MethodResult.of(map);
        }
        map.put("registered", true);
        map.put("id", inst.id);
        map.put("tier", inst.tier);
        map.put("structure", inst.online);
        map.put("state", inst.controlState.name());
        map.put("fault", inst.faultCode);
        map.put("exploded", inst.exploded);
        map.put("overloaded", inst.overloaded && !inst.exploded);
        map.put("explosion_day", inst.explosionDay);
        map.put("supply", inst.supplyTarget);
        map.put("thrust", inst.thrustTarget);
        map.put("cooling", inst.coolingLevel);
        map.put("heat_output", inst.heatOutput);
        map.put("temperature_c", MitcSim.temperature(state));
        map.put("heartbeat_age_ticks", inst.controlState == EngineControlState.ACTIVE
                ? Math.max(0L, now - inst.lastHeartbeatGameTime) : -1L);
        return MethodResult.of(map);
    }

    // ------------------------------------------------------------------ helpers

    private static EngineInstance requireInstance(EngineInstance inst) throws LuaException {
        if (inst == null) {
            throw new LuaException("engine not registered (structure not formed yet)");
        }
        return inst;
    }

    /** 用调用方电脑的位置刷新实例的电脑坐标/维度，并标记外设已连接。 */
    private static void refreshLink(ServerLevel level, MitcState state, EngineInstance inst, IComputerAccess computer) {
        inst.peripheralLinked = true;
        inst.peripheralAttached = true;
        if (computer instanceof IComputerSystem sys) {
            try {
                BlockPos cp = sys.getPosition();
                ResourceLocation cd = sys.getLevel().dimension().location();
                boolean changed = false;
                if (cp != null && !cp.equals(inst.computerPos)) {
                    inst.computerPos = cp.immutable();
                    changed = true;
                }
                if (cd != null && !cd.equals(inst.computerDimension)) {
                    inst.computerDimension = cd;
                    changed = true;
                }
                if (changed) {
                    state.setDirty();
                    Mitc.LOGGER.info("[MITC] [engine] instance #{} linked to computer at {} ({})",
                            inst.id, inst.computerPos == null ? "?" : inst.computerPos.toShortString(), inst.computerDimension);
                }
            } catch (Throwable ignored) {
                // 同上：取不到坐标就只按发动机区块冻结
            }
        }
    }
}
