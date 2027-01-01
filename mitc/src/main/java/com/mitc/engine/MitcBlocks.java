package com.mitc.engine;

import com.mitc.Mitc;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * mitc 的方块 / 物品 / 方块实体 / 创造模式标签页注册。
 *
 * <p>行星发动机的物理结构由玩家自行搭建，mitc 只提供：控制器、输入口、输出口、输入输出口（四个方块），
 * 以及一个独立的创造模式物品标签页「MITC：核心」。</p>
 */
public final class MitcBlocks {
    private MitcBlocks() {
    }

    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(Mitc.MODID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Mitc.MODID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, Mitc.MODID);
    public static final DeferredRegister<CreativeModeTab> CREATIVE_TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, Mitc.MODID);

    private static BlockBehaviour.Properties machineProps() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(3.5F, 6.0F)
                .sound(SoundType.METAL)
                .noOcclusion();
    }

    /** 行星发动机控制器（引擎唯一控制入口，提供 CC 外设 planetary_engine）。 */
    public static final DeferredBlock<EngineControllerBlock> ENGINE_CONTROLLER = BLOCKS.registerBlock(
            "engine_controller", EngineControllerBlock::new, machineProps());

    /** 行星发动机输入口（只收输入）。 */
    public static final DeferredBlock<EngineInputPortBlock> ENGINE_INPUT_PORT = BLOCKS.registerBlock(
            "engine_input_port", EngineInputPortBlock::new, machineProps());

    /** 行星发动机输出口（只输出）。 */
    public static final DeferredBlock<EngineOutputPortBlock> ENGINE_OUTPUT_PORT = BLOCKS.registerBlock(
            "engine_output_port", EngineOutputPortBlock::new, machineProps());

    /** 行星发动机输入/输出口（输入 + 输出）。 */
    public static final DeferredBlock<EngineIoPortBlock> ENGINE_IO_PORT = BLOCKS.registerBlock(
            "engine_io_port", EngineIoPortBlock::new, machineProps());

    /**
     * 行星发动机推进器（喷口）：同一方块自动拼成 1/3/5/7 的多方块结构；
     * 点亮时自身发光（lightLevel 随 {@code active} 状态切换）。
     */
    public static final DeferredBlock<EngineThrusterBlock> ENGINE_THRUSTER = BLOCKS.registerBlock(
            "engine_thruster", EngineThrusterBlock::new, engineThrusterProps());

    private static BlockBehaviour.Properties engineThrusterProps() {
        return machineProps().lightLevel(state -> state.getValue(EngineThrusterBlock.ACTIVE) ? 15 : 0);
    }

    public static final DeferredItem<net.minecraft.world.item.BlockItem> ENGINE_CONTROLLER_ITEM =
            ITEMS.registerSimpleBlockItem("engine_controller", ENGINE_CONTROLLER);
    public static final DeferredItem<net.minecraft.world.item.BlockItem> ENGINE_INPUT_PORT_ITEM =
            ITEMS.registerSimpleBlockItem("engine_input_port", ENGINE_INPUT_PORT);
    public static final DeferredItem<net.minecraft.world.item.BlockItem> ENGINE_OUTPUT_PORT_ITEM =
            ITEMS.registerSimpleBlockItem("engine_output_port", ENGINE_OUTPUT_PORT);
    public static final DeferredItem<net.minecraft.world.item.BlockItem> ENGINE_IO_PORT_ITEM =
            ITEMS.registerSimpleBlockItem("engine_io_port", ENGINE_IO_PORT);
    public static final DeferredItem<net.minecraft.world.item.BlockItem> ENGINE_THRUSTER_ITEM =
            ITEMS.registerSimpleBlockItem("engine_thruster", ENGINE_THRUSTER);

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<EngineControllerBlockEntity>> ENGINE_CONTROLLER_BE =
            BLOCK_ENTITIES.register("engine_controller",
                    () -> BlockEntityType.Builder.of(EngineControllerBlockEntity::new, ENGINE_CONTROLLER.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<EnginePortBlockEntity>> ENGINE_PORT_BE =
            BLOCK_ENTITIES.register("engine_port",
                    () -> BlockEntityType.Builder.of(EnginePortBlockEntity::new,
                            ENGINE_INPUT_PORT.get(), ENGINE_OUTPUT_PORT.get(), ENGINE_IO_PORT.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<EngineThrusterBlockEntity>> ENGINE_THRUSTER_BE =
            BLOCK_ENTITIES.register("engine_thruster",
                    () -> BlockEntityType.Builder.of(EngineThrusterBlockEntity::new, ENGINE_THRUSTER.get()).build(null));

    /** 独立创造模式标签页：mitc 的全部物品集中在这里（不再是散落在原版建筑标签页）。 */
    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> MITC_TAB = CREATIVE_TABS.register("main",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.mitc"))
                    .icon(() -> new ItemStack(ENGINE_CONTROLLER_ITEM.get()))
                    .displayItems((params, output) -> {
                        output.accept(ENGINE_CONTROLLER_ITEM.get());
                        output.accept(ENGINE_INPUT_PORT_ITEM.get());
                        output.accept(ENGINE_OUTPUT_PORT_ITEM.get());
                        output.accept(ENGINE_IO_PORT_ITEM.get());
                        output.accept(ENGINE_THRUSTER_ITEM.get());
                    })
                    .build());

    public static void register(IEventBus modEventBus) {
        BLOCKS.register(modEventBus);
        ITEMS.register(modEventBus);
        BLOCK_ENTITIES.register(modEventBus);
        CREATIVE_TABS.register(modEventBus);
    }
}
