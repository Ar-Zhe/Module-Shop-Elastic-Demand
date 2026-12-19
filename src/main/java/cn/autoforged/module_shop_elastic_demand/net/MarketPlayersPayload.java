package cn.autoforged.module_shop_elastic_demand.net;

import cn.autoforged.module_shop_elastic_demand.ElasticDemandMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Server answer to "查看玩家价格": every other personal market's quote for one cargo item. */
public record MarketPlayersPayload(String itemId, String json) implements CustomPacketPayload {
    public static final Type<MarketPlayersPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(ElasticDemandMod.MOD_ID, "market_players"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MarketPlayersPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.stringUtf8(256), MarketPlayersPayload::itemId,
            ByteBufCodecs.stringUtf8(131072), MarketPlayersPayload::json,
            MarketPlayersPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
