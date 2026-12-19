package cn.autoforged.module_shop_elastic_demand.block;

import cn.autoforged.module_shop_elastic_demand.server.MarketService;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Main-half block entity of the protocol crate; remembers who placed the crate and owns its market. */
public final class ElasticMarketCrateBlockEntity extends BlockEntity {
    private static final String TAG_OWNER = "Owner";
    private static final String TAG_OWNER_NAME = "OwnerName";

    @Nullable
    private UUID ownerUuid;
    private String ownerName = "";

    public ElasticMarketCrateBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.ELASTIC_MARKET_CRATE.get(), pos, state);
    }

    @Nullable
    public UUID getOwnerUuid() {
        return ownerUuid;
    }

    public String getOwnerName() {
        return ownerName;
    }

    public boolean isOwnedBy(UUID playerId) {
        return ownerUuid != null && ownerUuid.equals(playerId);
    }

    /** Binds the crate to its first owner, or refreshes the cached display name of the existing owner. */
    public void bindOwner(UUID playerId, String playerName) {
        String cleanName = playerName == null ? "" : playerName;
        ownerUuid = playerId;
        ownerName = cleanName;
        setChanged();
        if (level instanceof ServerLevel serverLevel) {
            // Keep a server-side directory entry so other players can travel to this crate from the price list.
            MarketService.onCrateBound(serverLevel, worldPosition, playerId, cleanName);
            syncOwner(serverLevel);
            // During placement the client may not have received the block and its block entity yet.
            // Re-send on the following tick so the avatar is visible immediately, without a relog.
            int dueTick = serverLevel.getServer().getTickCount() + 1;
            serverLevel.getServer().tell(new TickTask(dueTick, () -> {
                if (this.level == serverLevel && !this.isRemoved()) {
                    syncOwner(serverLevel);
                }
            }));
        }
    }

    /** Pushes the ownership tag to every client so the hologram renderer has an owner on the client side. */
    private void syncOwner(ServerLevel serverLevel) {
        BlockState state = getBlockState();
        serverLevel.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_ALL);
        ClientboundBlockEntityDataPacket packet = ClientboundBlockEntityDataPacket.create(this);
        for (ServerPlayer player : serverLevel.players()) {
            player.connection.send(packet);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (ownerUuid != null) {
            tag.putUUID(TAG_OWNER, ownerUuid);
            tag.putString(TAG_OWNER_NAME, ownerName);
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        ownerUuid = tag.hasUUID(TAG_OWNER) ? tag.getUUID(TAG_OWNER) : null;
        ownerName = tag.getString(TAG_OWNER_NAME);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return this.saveWithoutMetadata(registries);
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
