package cn.autoforged.module_shop_elastic_demand.net;

import cn.autoforged.module_shop_elastic_demand.ElasticDemandMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Administrator request for the tier policy: action "get" or "save" with a JSON document. */
public record MarketConfigPayload(String action, String json) implements CustomPacketPayload {
    public static final Type<MarketConfigPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(ElasticDemandMod.MOD_ID, "market_config"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MarketConfigPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.stringUtf8(16), MarketConfigPayload::action,
            ByteBufCodecs.stringUtf8(131072), MarketConfigPayload::json,
            MarketConfigPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
