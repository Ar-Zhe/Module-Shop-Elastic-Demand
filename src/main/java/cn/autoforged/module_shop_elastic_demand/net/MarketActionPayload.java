package cn.autoforged.module_shop_elastic_demand.net;

import cn.autoforged.module_shop_elastic_demand.ElasticDemandMod;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Client requests only; the server rechecks prices, stock, inventory and balance. */
public record MarketActionPayload(String action, String itemId, int quantity, long expectedPrice,
                                  BlockPos cratePos) implements CustomPacketPayload {
    public static final Type<MarketActionPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(ElasticDemandMod.MOD_ID, "market_action"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MarketActionPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.stringUtf8(16), MarketActionPayload::action,
            ByteBufCodecs.stringUtf8(256), MarketActionPayload::itemId,
            ByteBufCodecs.VAR_INT, MarketActionPayload::quantity,
            ByteBufCodecs.VAR_LONG, MarketActionPayload::expectedPrice,
            BlockPos.STREAM_CODEC, MarketActionPayload::cratePos,
            MarketActionPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
