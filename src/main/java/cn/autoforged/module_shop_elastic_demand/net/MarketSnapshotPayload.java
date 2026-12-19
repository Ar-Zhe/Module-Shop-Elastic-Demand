package cn.autoforged.module_shop_elastic_demand.net;

import cn.autoforged.module_shop_elastic_demand.ElasticDemandMod;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Server-authoritative prices and stock shared with every connected player. */
public record MarketSnapshotPayload(boolean openScreen, boolean success, String message,
                                    BlockPos cratePos, String json) implements CustomPacketPayload {
    public static final Type<MarketSnapshotPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(ElasticDemandMod.MOD_ID, "market_snapshot"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MarketSnapshotPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, MarketSnapshotPayload::openScreen,
            ByteBufCodecs.BOOL, MarketSnapshotPayload::success,
            ByteBufCodecs.stringUtf8(256), MarketSnapshotPayload::message,
            BlockPos.STREAM_CODEC, MarketSnapshotPayload::cratePos,
            ByteBufCodecs.stringUtf8(131072), MarketSnapshotPayload::json,
            MarketSnapshotPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
