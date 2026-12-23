package com.example.syncscreen;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;

public class PanelBlock extends BaseEntityBlock {
    static final DirectionProperty FACING = BlockStateProperties.FACING;
    /** Which way is "up" for the picture on floors and ceilings. */
    static final DirectionProperty TOP = DirectionProperty.create("top", Direction.Plane.HORIZONTAL);
    static final IntegerProperty GLOW = IntegerProperty.create("glow", 0, 2);
    static final MapCodec<PanelBlock> CODEC = simpleCodec(PanelBlock::new);

    public PanelBlock(Properties p) {
        super(p);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH)
            .setValue(TOP, Direction.NORTH).setValue(GLOW, 0));
    }

    @Override protected VoxelShape getShape(BlockState s, BlockGetter level, BlockPos pos, CollisionContext c) {
        return switch (s.getValue(FACING)) {
            case NORTH -> Block.box(0, 0, 15, 16, 16, 16);
            case SOUTH -> Block.box(0, 0, 0, 16, 16, 1);
            case WEST -> Block.box(15, 0, 0, 16, 16, 16);
            case EAST -> Block.box(0, 0, 0, 1, 16, 16);
            case UP -> Block.box(0, 0, 0, 16, 1, 16);
            case DOWN -> Block.box(0, 15, 0, 16, 16, 16);
        };
    }

    @Override protected MapCodec<? extends BaseEntityBlock> codec() { return CODEC; }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) { b.add(FACING, TOP, GLOW); }
    @Override public BlockState getStateForPlacement(BlockPlaceContext c) {
        Direction face = c.getClickedFace();
        Direction look = c.getHorizontalDirection();
        return defaultBlockState().setValue(FACING, face)
            .setValue(TOP, face == Direction.DOWN ? look.getOpposite() : look);
    }
    @Override protected RenderShape getRenderShape(BlockState s) { return RenderShape.MODEL; }
    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new PanelEntity(pos, state); }

    @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity by, ItemStack stack) {
        if (by != null && level.getBlockEntity(pos) instanceof PanelEntity panel) {
            panel.data.putUUID("owner", by.getUUID());
            panel.sync();
        }
    }
    @Override protected InteractionResult useWithoutItem(BlockState s, Level level, BlockPos pos, Player p, BlockHitResult hit) {
        if (level.isClientSide) PanelScreen.open(pos);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState s, BlockEntityType<T> type) {
        return level.isClientSide ? null
            : createTickerHelper(type, SyncScreen.PANEL_ENTITY.get(), (l, p, st, panel) -> panel.serverTick());
    }
}
