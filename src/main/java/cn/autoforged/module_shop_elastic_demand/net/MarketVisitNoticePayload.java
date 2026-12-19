package cn.autoforged.module_shop_elastic_demand.net;

import cn.autoforged.module_shop_elastic_demand.ElasticDemandMod;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Answer to "Visit" when the administrator selected coordinate-only navigation. The player is
 * never moved by the server; the client shows where the target crate is.
 */
public record MarketVisitNoticePayload(boolean ok, String ownerName, String itemId, String dimension,
                                       long packedPos, String errorKey) implements CustomPacketPayload {
    public static final Type<MarketVisitNoticePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(ElasticDemandMod.MOD_ID, "market_visit_notice"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MarketVisitNoticePayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, MarketVisitNoticePayload::ok,
            ByteBufCodecs.stringUtf8(128), MarketVisitNoticePayload::ownerName,
            ByteBufCodecs.stringUtf8(256), MarketVisitNoticePayload::itemId,
            ByteBufCodecs.stringUtf8(256), MarketVisitNoticePayload::dimension,
            ByteBufCodecs.VAR_LONG, MarketVisitNoticePayload::packedPos,
            ByteBufCodecs.stringUtf8(256), MarketVisitNoticePayload::errorKey,
            MarketVisitNoticePayload::new);

    public BlockPos pos() {
        return BlockPos.of(packedPos);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
