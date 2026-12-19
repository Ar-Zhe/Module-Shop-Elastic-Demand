package cn.autoforged.module_shop_elastic_demand.block;

import cn.autoforged.module_shop_elastic_demand.server.MarketService;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.network.chat.Component;
import java.util.HashSet;
import java.util.Set;
import org.jetbrains.annotations.Nullable;

/** Two-block interactive crate. Its combined collision box is 30x14x14 pixels, like a vanilla double chest. */
public final class ElasticMarketCrateBlock extends BaseEntityBlock {
    public static final MapCodec<ElasticMarketCrateBlock> CODEC = simpleCodec(ElasticMarketCrateBlock::new);
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final EnumProperty<CratePart> PART = EnumProperty.create("part", CratePart.class);
    private static final Set<BlockPos> REMOVING_PARTNER = new HashSet<>();

    public enum CratePart implements StringRepresentable {
        MAIN("main"), SECONDARY("secondary");
        private final String serialized;
        CratePart(String serialized) { this.serialized = serialized; }
        @Override public String getSerializedName() { return serialized; }
    }

    public ElasticMarketCrateBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(PART, CratePart.MAIN));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    public static Direction partnerDirection(Direction facing, CratePart part) {
        return part == CratePart.MAIN ? facing.getClockWise() : facing.getCounterClockWise();
    }

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction facing = context.getHorizontalDirection().getOpposite();
        BlockPos partner = context.getClickedPos().relative(facing.getClockWise());
        Level level = context.getLevel();
        if (!level.getWorldBorder().isWithinBounds(partner)
                || !level.getBlockState(partner).canBeReplaced(context)) return null;
        return defaultBlockState().setValue(FACING, facing).setValue(PART, CratePart.MAIN);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide && state.getValue(PART) == CratePart.MAIN) {
            BlockPos second = pos.relative(state.getValue(FACING).getClockWise());
            level.setBlock(second, state.setValue(PART, CratePart.SECONDARY), Block.UPDATE_ALL);
            if (placer instanceof ServerPlayer serverPlayer
                    && level.getBlockEntity(pos) instanceof ElasticMarketCrateBlockEntity crate) {
                crate.bindOwner(serverPlayer.getUUID(), serverPlayer.getGameProfile().getName());
            }
        }
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide && level.getBlockEntity(mainPos(state, pos)) instanceof ElasticMarketCrateBlockEntity crate
                && crate.getOwnerUuid() != null && !crate.isOwnedBy(player.getUUID())) {
            // Visitors may trade at a crate but never dismantle somebody else's crate.
            return state;
        }
        removePartner(level, pos, state);
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    public float getDestroyProgress(BlockState state, Player player, BlockGetter level, BlockPos pos) {
        if (level.getBlockEntity(mainPos(state, pos)) instanceof ElasticMarketCrateBlockEntity crate
                && crate.getOwnerUuid() != null && !crate.isOwnedBy(player.getUUID())) {
            return 0.0F;
        }
        return super.getDestroyProgress(state, player, level, pos);
    }

    @Override
    public PushReaction getPistonPushReaction(BlockState state) {
        return PushReaction.BLOCK;
    }

    private static BlockPos mainPos(BlockState state, BlockPos pos) {
        return state.getValue(PART) == CratePart.MAIN ? pos
                : pos.relative(partnerDirection(state.getValue(FACING), CratePart.SECONDARY));
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved) {
        if (!state.is(newState.getBlock())) {
            if (!level.isClientSide && state.getValue(PART) == CratePart.MAIN) {
                MarketService.onCrateRemoved(level, pos);
            }
            removePartner(level, pos, state);
        }
        super.onRemove(state, level, pos, newState, moved);
    }

    private void removePartner(Level level, BlockPos pos, BlockState state) {
        if (level.isClientSide || REMOVING_PARTNER.contains(pos)) return;
        BlockPos partner = pos.relative(partnerDirection(state.getValue(FACING), state.getValue(PART)));
        BlockState other = level.getBlockState(partner);
        if (other.is(this) && other.getValue(PART) != state.getValue(PART)) {
            REMOVING_PARTNER.add(pos);
            REMOVING_PARTNER.add(partner);
            try {
                level.setBlock(partner, Blocks.AIR.defaultBlockState(), Block.UPDATE_SUPPRESS_DROPS | Block.UPDATE_ALL);
            } finally {
                REMOVING_PARTNER.remove(pos);
                REMOVING_PARTNER.remove(partner);
            }
        }
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.isClientSide) return InteractionResult.SUCCESS;
        if (!(player instanceof ServerPlayer serverPlayer)) return InteractionResult.PASS;
        BlockPos main = mainPos(state, pos);
        if (!(level.getBlockEntity(main) instanceof ElasticMarketCrateBlockEntity crate)) return InteractionResult.PASS;
        if (crate.getOwnerUuid() == null) {
            // Crates placed before ownership existed are bound to the first player who opens them.
            crate.bindOwner(serverPlayer.getUUID(), serverPlayer.getGameProfile().getName());
        } else if (crate.isOwnedBy(serverPlayer.getUUID())) {
            crate.bindOwner(serverPlayer.getUUID(), serverPlayer.getGameProfile().getName());
        }
        // The crate no longer has a popup of its own: send the market snapshot flagged to open
        // Module Shop, which lands directly on this addon's "Elastic Demand" page.
        MarketService.openShop(serverPlayer, main);
        return InteractionResult.CONSUME;
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        boolean main = state.getValue(PART) == CratePart.MAIN;
        Direction partner = state.getValue(FACING).getClockWise();
        double minX = 1, maxX = 15, minZ = 1, maxZ = 15;
        if (partner.getAxis() == Direction.Axis.X) {
            boolean positive = partner.getStepX() > 0;
            minX = (main == positive) ? 1 : 0;
            maxX = (main == positive) ? 16 : 15;
        } else {
            boolean positive = partner.getStepZ() > 0;
            minZ = (main == positive) ? 1 : 0;
            maxZ = (main == positive) ? 16 : 15;
        }
        return Block.box(minX, 0, minZ, maxX, 14, maxZ);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, PART);
    }

    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return state.getValue(PART) == CratePart.MAIN ? new ElasticMarketCrateBlockEntity(pos, state) : null;
    }
}
