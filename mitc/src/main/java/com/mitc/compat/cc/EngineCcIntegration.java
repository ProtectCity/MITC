package com.mitc.compat.cc;

import com.mitc.engine.MitcBlocks;
import dan200.computercraft.api.peripheral.IPeripheral;
import dan200.computercraft.api.peripheral.PeripheralCapability;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

/**
 * CC:Tweaked 集成入口。仅当 {@code computercraft} 已加载时由 {@link com.mitc.Mitc} 调用，
 * 避免未安装 CC 时加载任何引用 CC API 的类。
 */
public final class EngineCcIntegration {
    private EngineCcIntegration() {
    }

    public static void init(IEventBus modBus) {
        modBus.addListener(EngineCcIntegration::onRegisterCapabilities);
    }

    private static void onRegisterCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(PeripheralCapability.get(), MitcBlocks.ENGINE_CONTROLLER_BE.get(),
                (be, side) -> (IPeripheral) be.getCcPeripheral());
    }
}
