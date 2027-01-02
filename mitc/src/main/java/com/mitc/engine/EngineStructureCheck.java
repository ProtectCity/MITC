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
 * <p><b>T1–T5 模板</b>（2027-01-02 由玩家存档实测导出；以控制器为锚点 origin = 控制器 - 相对偏移）：</p>
 * <ul>
 *   <li>{@code I} = Create 工业铁块（{@code create:industrial_iron_block}，精确匹配）；</li>
 *   <li>{@code O} = 黑曜石（隔热层，精确匹配）；</li>
 *   <li>{@code C} = 控制器（本方块）；</li>
 *   <li>{@code T} = 推进器方块（{@code mitc:engine_thruster}，任意状态都算：多方块合并后
 *       size/controller/active 变化不影响校验 —— “推进器自动合并别忘”）；T1/T2 中心 1 个，T3/T4 中心 3×3，T5 中心 5×5；</li>
 *   <li>{@code G} = Create 金属桁架（{@code create:metal_girder}，四角立柱，仅 T2–T5）；</li>
 *   <li>{@code P} = 端口位：{@code engine_io_port} 可换成 {@code engine_input_port} /
 *       {@code engine_output_port} / 工业铁块（三选一均通过）；</li>
 *   <li>{@code .} = 空气位，不校验（允许装饰/管线穿过）。</li>
 * </ul>
 *
 * <p>模板来自玩家在存档 {@code 新的世界} 中搭好的 T1–T5（底板角 x=12/22/34/48/64、y=-60、z=9；
 * 控制器 (15,-59,10)/(26,-59,10)/(39,-59,10)/(54,-59,10)/(71,-58,10)）：工业铁底板 + 端口圈 + 内缩去角塔身
 * （外圈工业铁/桁架 + 黑曜石隔热 + 中空井）+ 中心推进器簇 + 顶部黑曜石封顶。T5 为 2 层满工业铁底板、
 * 内圈全黑曜石、中心 5×5 推进器 + 逐层收口至 3×3 顶口。</p>
 */
public final class EngineStructureCheck {
    private EngineStructureCheck() {
    }

    public static final int T1_SIZE = 7;
    public static final int T1_CTRL_DX = 3;
    public static final int T1_CTRL_DY = 1;
    public static final int T1_CTRL_DZ = 1;
    public static final int T2_CTRL_DX = 4;
    public static final int T2_CTRL_DY = 1;
    public static final int T2_CTRL_DZ = 1;
    public static final int T3_CTRL_DX = 5;
    public static final int T3_CTRL_DY = 1;
    public static final int T3_CTRL_DZ = 1;
    public static final int T4_CTRL_DX = 6;
    public static final int T4_CTRL_DY = 1;
    public static final int T4_CTRL_DZ = 1;
    public static final int T5_CTRL_DX = 7;
    public static final int T5_CTRL_DY = 2;
    public static final int T5_CTRL_DZ = 1;

    /** T1 模板：边长 7，自下而上 7 层，每层 7 行（dz=0..6）× 7 列（dx=0..6）。 */
    private static final String[][] T1 = {
            {
                    "IIIIIII", "IIIIIII", "IIIIIII", "IIIIIII", "IIIIIII", "IIIIIII", "IIIIIII"
            },
            {
                    ".......", ".IPCPI.", ".PIIIP.", ".PIIIP.", ".PIIIP.", ".IPPPI.", "......."
            },
            {
                    ".......", ".IIIII.", ".IOOOI.", ".IOTOI.", ".IOOOI.", ".IIIII.", "......."
            },
            {
                    ".......", "..III..", ".IOOOI.", ".IO.OI.", ".IOOOI.", "..III..", "......."
            },
            {
                    ".......", "..III..", ".IOOOI.", ".IO.OI.", ".IOOOI.", "..III..", "......."
            },
            {
                    ".......", "..III..", ".IOOOI.", ".IO.OI.", ".IOOOI.", "..III..", "......."
            },
            {
                    ".......", "..OOO..", ".O...O.", ".O...O.", ".O...O.", "..OOO..", "......."
            },
    };

    /** T2 模板：边长 9，自下而上 9 层，每层 9 行（dz=0..8）× 9 列（dx=0..8）。 */
    private static final String[][] T2 = {
            {
                    "IIIIIIIII", "IIIIIIIII", "IIIIIIIII", "IIIIIIIII", "IIIIIIIII", "IIIIIIIII", "IIIIIIIII", "IIIIIIIII", "IIIIIIIII"
            },
            {
                    ".........", ".IPPCPPI.", ".POOOOOP.", ".POOOOOP.", ".POOOOOP.", ".POOOOOP.", ".POOOOOP.", ".IPPPPPI.", "........."
            },
            {
                    ".........", ".GIIIIIG.", ".IIOOOII.", ".IO...OI.", ".IO.T.OI.", ".IO...OI.", ".IIOOOII.", ".GIIIIIG.", "........."
            },
            {
                    ".........", ".GIIIIIG.", ".IIOOOII.", ".IO...OI.", ".IO...OI.", ".IO...OI.", ".IIOOOII.", ".GIIIIIG.", "........."
            },
            {
                    ".........", ".GIIIIIG.", ".IIOOOII.", ".IO...OI.", ".IO...OI.", ".IO...OI.", ".IIOOOII.", ".GIIIIIG.", "........."
            },
            {
                    ".........", ".G.....G.", "..IIIII..", "..IOOOI..", "..IO.OI..", "..IOOOI..", "..IIIII..", ".G.....G.", "........."
            },
            {
                    ".........", ".G.....G.", "..IIIII..", "..IOOOI..", "..IO.OI..", "..IOOOI..", "..IIIII..", ".G.....G.", "........."
            },
            {
                    ".........", ".G.....G.", "..OOOOO..", "..O...O..", "..O...O..", "..O...O..", "..OOOOO..", ".G.....G.", "........."
            },
            {
                    ".........", ".OOOOOOO.", ".OOOOOOO.", ".OO...OO.", ".OO...OO.", ".OO...OO.", ".OOOOOOO.", ".OOOOOOO.", "........."
            },
    };

    /** T3 模板：边长 11，自下而上 11 层，每层 11 行（dz=0..10）× 11 列（dx=0..10）。 */
    private static final String[][] T3 = {
            {
                    "IIIIIIIIIII", "IIIIIIIIIII", "IIIIIIIIIII", "IIIIIIIIIII", "IIIIIIIIIII", "IIIIIIIIIII", "IIIIIIIIIII", "IIIIIIIIIII", "IIIIIIIIIII", "IIIIIIIIIII", "IIIIIIIIIII"
            },
            {
                    "...........", ".IPPPCPPPI.", ".POOOOOOOP.", ".POOOOOOOP.", ".POOOOOOOP.", ".POOOOOOOP.", ".POOOOOOOP.", ".POOOOOOOP.", ".POOOOOOOP.", ".IPPPPPPPI.", "..........."
            },
            {
                    "...........", ".GIIIIIIIG.", ".IOOOOOOOI.", ".IOOOOOOOI.", ".IOOTTTOOI.", ".IOOTTTOOI.", ".IOOTTTOOI.", ".IOOOOOOOI.", ".IOOOOOOOI.", ".GIIIIIIIG.", "..........."
            },
            {
                    "...........", ".GIIIIIIIG.", ".IOOOOOOOI.", ".IOOOOOOOI.", ".IOOTTTOOI.", ".IOOTTTOOI.", ".IOOTTTOOI.", ".IOOOOOOOI.", ".IOOOOOOOI.", ".GIIIIIIIG.", "..........."
            },
            {
                    "...........", ".GIIIIIIIG.", ".IOOOOOOOI.", ".IOOOOOOOI.", ".IOOTTTOOI.", ".IOOTTTOOI.", ".IOOTTTOOI.", ".IOOOOOOOI.", ".IOOOOOOOI.", ".GIIIIIIIG.", "..........."
            },
            {
                    "...........", ".G.......G.", "..IIIIIII..", "..IOOOOOI..", "..IO...OI..", "..IO...OI..", "..IO...OI..", "..IOOOOOI..", "..IIIIIII..", ".G.......G.", "..........."
            },
            {
                    "...........", ".G.......G.", "..IIIIIII..", "..IOOOOOI..", "..IO...OI..", "..IO...OI..", "..IO...OI..", "..IOOOOOI..", "..IIIIIII..", ".G.......G.", "..........."
            },
            {
                    "...........", ".G.......G.", "..OOOOOOO..", "..OOOOOOO..", "..OO...OO..", "..OO...OO..", "..OO...OO..", "..OOOOOOO..", "..OOOOOOO..", ".G.......G.", "..........."
            },
            {
                    "...........", ".OOOOOOOOO.", ".OOOOOOOOO.", ".OOOOOOOOO.", ".OOO...OOO.", ".OOO...OOO.", ".OOO...OOO.", ".OOOOOOOOO.", ".OOOOOOOOO.", ".OOOOOOOOO.", "..........."
            },
            {
                    "...........", ".OOOOOOOOO.", ".OOOOOOOOO.", ".OO.....OO.", ".OO.....OO.", ".OO.....OO.", ".OO.....OO.", ".OO.....OO.", ".OOOOOOOOO.", ".OOOOOOOOO.", "..........."
            },
            {
                    "...........", ".OOOOOOOOO.", ".OOOOOOOOO.", ".OO.....OO.", ".OO.....OO.", ".OO.....OO.", ".OO.....OO.", ".OO.....OO.", ".OOOOOOOOO.", ".OOOOOOOOO.", "..........."
            },
    };

    /** T4 模板：边长 13，自下而上 13 层，每层 13 行（dz=0..12）× 13 列（dx=0..12）。 */
    private static final String[][] T4 = {
            {
                    "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII"
            },
            {
                    ".............", ".IPPPPCPPPPI.", ".PIIIIIIIIIP.", ".PIIIIIIIIIP.", ".PIIIIIIIIIP.", ".PIIIIIIIIIP.", ".PIIIIIIIIIP.", ".PIIIIIIIIIP.", ".PIIIIIIIIIP.", ".PIIIIIIIIIP.", ".PIIIIIIIIIP.", ".IPPPPPPPPPI.", "............."
            },
            {
                    ".............", ".GIIIIIIIIIG.", ".IIIIIIIIIII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIIIIIIIIII.", ".GIIIIIIIIIG.", "............."
            },
            {
                    ".............", ".GIIIIIIIIIG.", ".IIIIIIIIIII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIOOTTTOOII.", ".IIOOTTTOOII.", ".IIOOTTTOOII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIIIIIIIIII.", ".GIIIIIIIIIG.", "............."
            },
            {
                    ".............", ".GIIIIIIIIIG.", ".IIIIIIIIIII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIOOTTTOOII.", ".IIOOTTTOOII.", ".IIOOTTTOOII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIIIIIIIIII.", ".GIIIIIIIIIG.", "............."
            },
            {
                    ".............", ".GIIIIIIIIIG.", ".IIIIIIIIIII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIOOTTTOOII.", ".IIOOTTTOOII.", ".IIOOTTTOOII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIIIIIIIIII.", ".GIIIIIIIIIG.", "............."
            },
            {
                    ".............", ".G.........G.", "..IIIIIIIII..", "..IOOOOOOOI..", "..IO.....OI..", "..IO.....OI..", "..IO.....OI..", "..IO.....OI..", "..IO.....OI..", "..IOOOOOOOI..", "..IIIIIIIII..", ".G.........G.", "............."
            },
            {
                    ".............", ".G.........G.", "..IIIIIIIII..", "..IOOOOOOOI..", "..IO.....OI..", "..IO.....OI..", "..IO.....OI..", "..IO.....OI..", "..IO.....OI..", "..IOOOOOOOI..", "..IIIIIIIII..", ".G.........G.", "............."
            },
            {
                    ".............", ".G.........G.", "..IIIIIIIII..", "..IOOOOOOOI..", "..IO.....OI..", "..IO.....OI..", "..IO.....OI..", "..IO.....OI..", "..IO.....OI..", "..IOOOOOOOI..", "..IIIIIIIII..", ".G.........G.", "............."
            },
            {
                    ".............", ".G.........G.", "..IIIIIIIII..", "..IOOOOOOOI..", "..IOOOOOOOI..", "..IOOOOOOOI..", "..IOOO.OOOI..", "..IOOOOOOOI..", "..IOOOOOOOI..", "..IOOOOOOOI..", "..IIIIIIIII..", ".G.........G.", "............."
            },
            {
                    ".............", ".G.........G.", "..IIIIIIIII..", "..IOOOOOOOI..", "..IOOOOOOOI..", "..IOO...OOI..", "..IOO...OOI..", "..IOO...OOI..", "..IOOOOOOOI..", "..IOOOOOOOI..", "..IIIIIIIII..", ".G.........G.", "............."
            },
            {
                    ".............", ".G.........G.", "..OOOOOOOOO..", "..OOOOOOOOO..", "..OOOOOOOOO..", "..OOO...OOO..", "..OOO...OOO..", "..OOO...OOO..", "..OOOOOOOOO..", "..OOOOOOOOO..", "..OOOOOOOOO..", ".G.........G.", "............."
            },
            {
                    ".............", ".OOOOOOOOOOO.", ".OOOOOOOOOOO.", ".OOOOOOOOOOO.", ".OOO.....OOO.", ".OOO.....OOO.", ".OOO.....OOO.", ".OOO.....OOO.", ".OOO.....OOO.", ".OOOOOOOOOOO.", ".OOOOOOOOOOO.", ".OOOOOOOOOOO.", "............."
            },
    };

    /** T5 模板：边长 15，自下而上 15 层，每层 15 行（dz=0..14）× 15 列（dx=0..14）。 */
    private static final String[][] T5 = {
            {
                    "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII"
            },
            {
                    "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII"
            },
            {
                    "...............", ".IPPPPPCPPPPPI.", ".PIIIIIIIIIIIP.", ".PIIIIIIIIIIIP.", ".PIIIIIIIIIIIP.", ".PIIIIIIIIIIIP.", ".PIIIIIIIIIIIP.", ".PIIIIIIIIIIIP.", ".PIIIIIIIIIIIP.", ".PIIIIIIIIIIIP.", ".PIIIIIIIIIIIP.", ".PIIIIIIIIIIIP.", ".PIIIIIIIIIIIP.", ".IPPPPPPPPPPPI.", "..............."
            },
            {
                    "...............", "..IIIIIIIIIII..", ".IIIIIIIIIIIII.", ".IIOOOOOOOOOII.", ".IIOOOOOOOOOII.", ".IIOOOOOOOOOII.", ".IIOOOOOOOOOII.", ".IIOOOOOOOOOII.", ".IIOOOOOOOOOII.", ".IIOOOOOOOOOII.", ".IIOOOOOOOOOII.", ".IIOOOOOOOOOII.", ".IIIIIIIIIIIII.", "..IIIIIIIIIII..", "..............."
            },
            {
                    "...............", "...............", "...IIIIIIIII...", "..IOOOOOOOOOI..", "..IOOOOOOOOOI..", "..IOOTTTTTOOI..", "..IOOTTTTTOOI..", "..IOOTTTTTOOI..", "..IOOTTTTTOOI..", "..IOOTTTTTOOI..", "..IOOOOOOOOOI..", "..IOOOOOOOOOI..", "...IIIIIIIII...", "...............", "..............."
            },
            {
                    "...............", "...............", "...IIIIIIIII...", "..IOOOOOOOOOI..", "..IOOOOOOOOOI..", "..IOOTTTTTOOI..", "..IOOTTTTTOOI..", "..IOOTTTTTOOI..", "..IOOTTTTTOOI..", "..IOOTTTTTOOI..", "..IOOOOOOOOOI..", "..IOOOOOOOOOI..", "...IIIIIIIII...", "...............", "..............."
            },
            {
                    "...............", "...............", "...............", "...IIIIIIIII...", "...IOOOOOOOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOOOOOOOI...", "...IIIIIIIII...", "...............", "...............", "..............."
            },
            {
                    "...............", "...............", "...............", "...IIIIIIIII...", "...IOOOOOOOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOOOOOOOI...", "...IIIIIIIII...", "...............", "...............", "..............."
            },
            {
                    "...............", "...............", "...............", "...IIIIIIIII...", "...IOOOOOOOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOOOOOOOI...", "...IIIIIIIII...", "...............", "...............", "..............."
            },
            {
                    "...............", "...............", "...............", "...IIIIIIIII...", "...IOOOOOOOI...", "...IO.....OI...", "...IO.....OI...", "...IO.....OI...", "...IO.....OI...", "...IO.....OI...", "...IOOOOOOOI...", "...IIIIIIIII...", "...............", "...............", "..............."
            },
            {
                    "...............", "...............", "...............", "...G.......G...", "....IIOOOII....", "....IOOOOOI....", "....OO...OO....", "....OO...OO....", "....OO...OO....", "....IOOOOOI....", "....IIOOOII....", "...G.......G...", "...............", "...............", "..............."
            },
            {
                    "...............", "...............", "...............", "...G.......G...", "...............", ".....IOOOI.....", ".....OOOOO.....", ".....OO.OO.....", ".....OOOOO.....", ".....IOOOI.....", "...............", "...G.......G...", "...............", "...............", "..............."
            },
            {
                    "...............", "...............", "...............", "...G.......G...", "......OOO......", ".....OOOOO.....", "....OO...OO....", "....OO...OO....", "....OO...OO....", ".....OOOOO.....", "......OOO......", "...G.......G...", "...............", "...............", "..............."
            },
            {
                    "...............", "...............", "...............", "...G.......G...", ".....OOOOO.....", "....OO...OO....", "....O.....O....", "....O.....O....", "....O.....O....", "....OO...OO....", ".....OOOOO.....", "...G.......G...", "...............", "...............", "..............."
            },
            {
                    "...............", "...............", "...............", "...OOOOOOOOO...", "...OO.....OO...", "...O.......O...", "...O.......O...", "...O.......O...", "...O.......O...", "...O.......O...", "...OO.....OO...", "...OOOOOOOOO...", "...............", "...............", "..............."
            },
    };


    private static final Block INDUSTRIAL_IRON = BuiltInRegistries.BLOCK
            .getOptional(ResourceLocation.fromNamespaceAndPath("create", "industrial_iron_block")).orElse(null);
    private static final Block METAL_GIRDER = BuiltInRegistries.BLOCK
            .getOptional(ResourceLocation.fromNamespaceAndPath("create", "metal_girder")).orElse(null);

    /** 一个等级的结构模板：tier 等级 + 控制器在模板内的相对偏移 + 字符模板（自下而上各层）。 */
    public record Template(int tier, int ctrlDx, int ctrlDy, int ctrlDz, String[][] layers) {
        int size() {
            return layers[0].length;
        }
    }

    /**
     * 已登记的等级模板（2027-01-02 由玩家存档「新的世界」中搭好的 T1–T5 逐格导出，单一事实源）。
     * 边长规则：T1 7 / T2 9 / T3 11 / T4 13 / T5 15（高度 = 边长，立方体）。
     * 控制器位置：始终在外圈北边中点（dx = core/2 = SIZES-2 的一半，dz=1，dy=1；T5 因底板多垫一层 dy=2）。
     * 模板字符含义见类注释；另含 {@code G} = Create 金属桁架（create:metal_girder，四角立柱，仅 T2–T5）。
     */
    private static final java.util.List<Template> TEMPLATES = java.util.List.of(
            new Template(1, T1_CTRL_DX, T1_CTRL_DY, T1_CTRL_DZ, T1),
            new Template(2, T2_CTRL_DX, T2_CTRL_DY, T2_CTRL_DZ, T2),
            new Template(3, T3_CTRL_DX, T3_CTRL_DY, T3_CTRL_DZ, T3),
            new Template(4, T4_CTRL_DX, T4_CTRL_DY, T4_CTRL_DZ, T4),
            new Template(5, T5_CTRL_DX, T5_CTRL_DY, T5_CTRL_DZ, T5)
    );

    /** 兼容旧调用：是否满足 T1 模板（未加载返回 null）。 */
    public static Boolean matchesT1(ServerLevel level, BlockPos controllerPos) {
        int t = matchTier(level, controllerPos);
        return t < 0 ? null : (t == 1);
    }

    /**
     * 按模板表匹配控制器所在结构。
     *
     * @return 匹配到的等级（1..5）；{@code 0} = 不匹配任何模板；
     *         {@code -1} = 有模板覆盖的区块未加载（本轮跳过校验，保持原状态）
     */
    public static int matchTier(ServerLevel level, BlockPos controllerPos) {
        BlockState ctrl = level.getBlockState(controllerPos);
        if (!(ctrl.getBlock() instanceof EngineControllerBlock)) {
            return 0;
        }
        for (Template t : TEMPLATES) {
            BlockPos origin = controllerPos.offset(-t.ctrlDx(), -t.ctrlDy(), -t.ctrlDz());
            int size = t.size();
            int x0 = origin.getX() >> 4, x1 = (origin.getX() + size - 1) >> 4;
            int z0 = origin.getZ() >> 4, z1 = (origin.getZ() + size - 1) >> 4;
            boolean loaded = true;
            for (int cx = x0; cx <= x1 && loaded; cx++) {
                for (int cz = z0; cz <= z1; cz++) {
                    if (!level.hasChunk(cx, cz)) {
                        loaded = false;
                        break;
                    }
                }
            }
            if (!loaded) {
                return -1;
            }
            if (matches(level, origin, t.layers())) {
                return t.tier();
            }
        }
        return 0;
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
            case 'G' -> b == METAL_GIRDER;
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
