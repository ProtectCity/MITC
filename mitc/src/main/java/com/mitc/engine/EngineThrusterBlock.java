package com.mitc.engine;

import com.mojang.serialization.MapCodec;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DirectionalBlock;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;

/**
 * 行星发动机推进器（喷口）方块：同一方块自动拼成 1×1×1 / 3×3×3 / 5×5×5 / 7×7×7 的多方块结构。
 *
 * <p>拼装规则（服务端，见 {@link EngineThrusterBlockEntity}）：</p>
 * <ul>
 *   <li>立方体边长为奇数，几何中心块即“中心块（控制块，{@link #CONTROLLER}=true）”，
 *       其余为成员块（带中心坐标指向中心）。</li>
 *   <li>相邻的同朝向推进器方块放置/变动后，自动寻找以自己为中心的最大完整立方体并拼装；
 *       可拼到 7 就拼 7，其次 5、3，否则保持单块。</li>
 *   <li>缺少任意一块时，原中心从大到小重试：7 缺外层 → 退 5；5 缺外层 → 退 3；
 *       连 3 都不完整 → 全部退回单块（成员块各自成为单块并可在别处重新组成小结构）。</li>
 *   <li>推进光效：中心块每 10 tick 检查一次附近是否存在<b>处于在线控制态（ACTIVE/FROZEN）且推力目标 &gt; 0</b>
 *       的发动机实例（距离见配置 {@code [thruster] light_link_distance}）；满足时把整个结构标记为
 *       {@link #ACTIVE}=true（发光外观 + 模型光效）并向附近玩家发送 {@code thruster_light} 包，
 *       客户端据此在喷口面生成离子羽流粒子。</li>
 * </ul>
 */
public class EngineThrusterBlock extends DirectionalBlock implements EntityBlock {
    public static final MapCodec<EngineThrusterBlock> CODEC = simpleCodec(EngineThrusterBlock::new);

    /** 结构边长：只取 1 / 3 / 5 / 7（单块或 n×n×n 立方体多方块；属性范围 1..7，状态只写这四个值）。 */
    public static final IntegerProperty SIZE = IntegerProperty.create("size", 1, 7);
    /** 是否为中心块（控制块）：n×n×n 立方体正中的那一块。 */
    public static final BooleanProperty CONTROLLER = BooleanProperty.create("controller");
    /** 推进光效是否点亮（由服务端按发动机控制态写入）。 */
    public static final BooleanProperty ACTIVE = BooleanProperty.create("active");

    public EngineThrusterBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.UP)
                .setValue(SIZE, 1)
                .setValue(CONTROLLER, true)
                .setValue(ACTIVE, false));
    }

    @Override
    protected MapCodec<? extends DirectionalBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, SIZE, CONTROLLER, ACTIVE);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.setValue(FACING, mirror.mirror(state.getValue(FACING)));
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction dir = context.getNearestLookingDirection();
        if (context.getPlayer() != null && context.getPlayer().isShiftKeyDown()) {
            dir = dir.getOpposite();
        }
        return defaultBlockState().setValue(FACING, dir);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new EngineThrusterBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (lvl, pos, st, be) -> {
            if (be instanceof EngineThrusterBlockEntity thruster) {
                EngineThrusterBlockEntity.serverTick(lvl, pos, st, thruster);
            }
        };
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (!level.isClientSide && !state.is(oldState.getBlock())
                && level.getBlockEntity(pos) instanceof EngineThrusterBlockEntity be) {
            be.onPlaced();
        }
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighborBlock, BlockPos neighborPos, boolean movedByPiston) {
        super.neighborChanged(state, level, pos, neighborBlock, neighborPos, movedByPiston);
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof EngineThrusterBlockEntity be) {
            be.onNeighborChanged(level);
        }
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && !level.isClientSide
                && level.getBlockEntity(pos) instanceof EngineThrusterBlockEntity be) {
            be.onBlockRemoved(state);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    @Override
    protected net.minecraft.world.ItemInteractionResult useItemOn(net.minecraft.world.item.ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, net.minecraft.world.InteractionHand hand, BlockHitResult hit) {
        if (stack.getItem() instanceof net.minecraft.world.item.BlockItem) {
            // 手持推进器（或任意方块）右键推进器：放置优先，不弹状态提示
            return net.minecraft.world.ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
        }
        return super.useItemOn(stack, state, level, pos, player, hand, hit);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof EngineThrusterBlockEntity be) {
            be.sendStatus(player);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
