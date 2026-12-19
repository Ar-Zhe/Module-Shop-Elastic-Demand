package cn.autoforged.module_shop_elastic_demand.net;

import cn.autoforged.module_shop_elastic_demand.ElasticDemandMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Authoritative result of one buy/sell attempt. {@code action} is buy or sell; failures carry
 * a language key in {@code reason}, successes leave it empty.
 */
public record MarketTradeResultPayload(boolean success, String action, String reason, String itemId,
                                       int quantity, long total) implements CustomPacketPayload {
    public static final Type<MarketTradeResultPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(ElasticDemandMod.MOD_ID, "market_trade_result"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MarketTradeResultPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, MarketTradeResultPayload::success,
            ByteBufCodecs.stringUtf8(8), MarketTradeResultPayload::action,
            ByteBufCodecs.stringUtf8(256), MarketTradeResultPayload::reason,
            ByteBufCodecs.stringUtf8(256), MarketTradeResultPayload::itemId,
            ByteBufCodecs.VAR_INT, MarketTradeResultPayload::quantity,
            ByteBufCodecs.VAR_LONG, MarketTradeResultPayload::total,
            MarketTradeResultPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
