package com.mitc.engine;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 行星发动机结构校验（按存档 T1 结构导出的字符模板核验，C2 起步）。
 *
 * <p><b>T1 模板</b>（7×7×7，以控制器所在位置为锚点：origin = 控制器 + (-3, -1, -1)）：</p>
 * <ul>
 *   <li>{@code I} = Create 工业铁块（{@code create:industrial_iron_block}，精确匹配）；</li>
 *   <li>{@code O} = 黑曜石（隔热层，精确匹配）；</li>
 *   <li>{@code C} = 控制器（本方块）；</li>
 *   <li>{@code T} = 推进器方块（{@code mitc:engine_thruster}，任意状态都算：多方块合并后
 *       size/controller/active 变化不影响校验 —— “推进器自动合并别忘”）；</li>
 *   <li>{@code P} = 端口位：{@code engine_io_port} 可换成 {@code engine_input_port} /
 *       {@code engine_output_port} / 工业铁块（三选一均通过）；</li>
 *   <li>{@code .} = 空气位，不校验（允许装饰/管线穿过）。</li>
 * </ul>
 *
 * <p>模板来自玩家在存档 {@code 新的世界} 中搭好的 T1（x 12..18, y -60..-54, z 9..15，
 * 控制器 (15,-59,10)）：7×7 工业铁底板 / 底层 5×5 端口圈（1 控制器 + 11 端口位 + 13 工业铁）/
 * 5×5 去角塔身（外圈工业铁 + 内衬黑曜石 + 中空）/ 底层中心推进器 / 顶部 5×5 黑曜石圈。</p>
 */
public final class EngineStructureCheck {
    private EngineStructureCheck() {
    }

    public static final int T1_SIZE = 7;
    /** 控制器在模板内的相对位置（dx, dy, dz）。 */
    public static final int T1_CTRL_DX = 3;
    public static final int T1_CTRL_DY = 1;
    public static final int T1_CTRL_DZ = 1;

    private static final String[] T1_BOTTOM = {
            "IIIIIII", "IIIIIII", "IIIIIII", "IIIIIII", "IIIIIII", "IIIIIII", "IIIIIII"
    };

    /** dy=1（底层端口圈；控制器在此层 (3,1)）。 */
    private static final String[] T1_PORTS = {
            ".......",
            ".IPCPI.",
            ".PIIIP.",
            ".PIIIP.",
            ".PIIIP.",
            ".IPPPI.",
            "......."
    };

    /** dy=2（底层中心推进器 + 黑曜石内衬 + 工业铁外圈）。 */
    private static final String[] T1_THRUSTER = {
            ".......",
            ".IIIII.",
            ".IOOOI.",
            ".IOTOI.",
            ".IOOOI.",
            ".IIIII.",
            "......."
    };

    /** dy=3,4,5（塔身中段：工业铁外圈去四角 + 黑曜石内圈 + 中空）。 */
    private static final String[] T1_SHAFT = {
            ".......",
            "..III..",
            ".IOOOI.",
            ".IO.OI.",
            ".IOOOI.",
            "..III..",
            "......."
    };

    /** dy=6（顶部 5×5 黑曜石圈）。 */
    private static final String[] T1_TOP = {
            ".......",
            ".OOOOO.",
            ".O...O.",
            ".O...O.",
            ".O...O.",
            ".OOOOO.",
            "......."
    };

    /** 自下而上 7 层，每层 7 行（dz=0..6，即 z 从小到大），每行 7 列（dx=0..6）。 */
    private static final String[][] T1 = {
            T1_BOTTOM, T1_PORTS, T1_THRUSTER, T1_SHAFT, T1_SHAFT, T1_SHAFT, T1_TOP
    };

    private static final Block INDUSTRIAL_IRON = BuiltInRegistries.BLOCK
            .getOptional(ResourceLocation.fromNamespaceAndPath("create", "industrial_iron_block")).orElse(null);

    /** 控制器位置是否满足 T1 结构模板。区块未加载时返回 {@code null}（本轮跳过校验，保持原状态）。 */
    public static Boolean matchesT1(ServerLevel level, BlockPos controllerPos) {
        BlockPos origin = controllerPos.offset(-T1_CTRL_DX, -T1_CTRL_DY, -T1_CTRL_DZ);
        // 跨区块安全：模板覆盖的区块未全部加载时不作判断
        int x0 = origin.getX() >> 4, x1 = (origin.getX() + T1_SIZE - 1) >> 4;
        int z0 = origin.getZ() >> 4, z1 = (origin.getZ() + T1_SIZE - 1) >> 4;
        for (int cx = x0; cx <= x1; cx++) {
            for (int cz = z0; cz <= z1; cz++) {
                if (!level.hasChunk(cx, cz)) {
                    return null;
                }
            }
        }
        BlockState ctrl = level.getBlockState(controllerPos);
        if (!(ctrl.getBlock() instanceof EngineControllerBlock)) {
            return false;
        }
        return matches(level, origin, T1);
    }

    private static boolean matches(ServerLevel level, BlockPos origin, String[][] layers) {
        for (int dy = 0; dy < layers.length; dy++) {
            String[] layer = layers[dy];
            for (int dz = 0; dz < layer.length; dz++) {
                String row = layer[dz];
                for (int dx = 0; dx < row.length(); dx++) {
                    char c = row.charAt(dx);
                    if (c == '.') {
                        continue;
                    }
                    BlockPos p = origin.offset(dx, dy, dz);
                    BlockState st = level.getBlockState(p);
                    if (!cellOk(c, st.getBlock())) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static boolean cellOk(char c, Block b) {
        return switch (c) {
            case 'I' -> b == INDUSTRIAL_IRON;
            case 'O' -> b == Blocks.OBSIDIAN;
            case 'C' -> b instanceof EngineControllerBlock;
            case 'T' -> b instanceof EngineThrusterBlock;
            case 'P' -> b == MitcBlocks.ENGINE_INPUT_PORT.get()
                    || b == MitcBlocks.ENGINE_OUTPUT_PORT.get()
                    || b == MitcBlocks.ENGINE_IO_PORT.get()
                    || (INDUSTRIAL_IRON != null && b == INDUSTRIAL_IRON);
            default -> false;
        };
    }
}
