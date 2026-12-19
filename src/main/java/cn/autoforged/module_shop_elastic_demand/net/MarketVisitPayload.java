package cn.autoforged.module_shop_elastic_demand.net;

import cn.autoforged.module_shop_elastic_demand.ElasticDemandMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Request to travel to another player's market crate. The server resolves the target's registered
 * crate itself; the price is only an optimistic check that the quote did not change since the list opened.
 */
public record MarketVisitPayload(String targetPlayerId, String itemId, long expectedPrice)
        implements CustomPacketPayload {
    public static final Type<MarketVisitPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(ElasticDemandMod.MOD_ID, "market_visit"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MarketVisitPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.stringUtf8(64), MarketVisitPayload::targetPlayerId,
            ByteBufCodecs.stringUtf8(256), MarketVisitPayload::itemId,
            ByteBufCodecs.VAR_LONG, MarketVisitPayload::expectedPrice,
            MarketVisitPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
