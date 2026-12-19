package cn.autoforged.module_shop_elastic_demand.net;

import cn.autoforged.module_shop_elastic_demand.ElasticDemandMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Answer for the settings page: validation result plus the authoritative stored policy JSON. */
public record MarketConfigResultPayload(boolean ok, String message, String json) implements CustomPacketPayload {
    public static final Type<MarketConfigResultPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(ElasticDemandMod.MOD_ID, "market_config_result"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MarketConfigResultPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, MarketConfigResultPayload::ok,
            ByteBufCodecs.stringUtf8(512), MarketConfigResultPayload::message,
            ByteBufCodecs.stringUtf8(131072), MarketConfigResultPayload::json,
            MarketConfigResultPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
