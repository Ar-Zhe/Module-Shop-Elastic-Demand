package cn.autoforged.module_shop_elastic_demand.net;

import cn.autoforged.module_shop_elastic_demand.client.ElasticClientBridge;
import cn.autoforged.module_shop_elastic_demand.server.MarketService;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

public final class MarketNetwork {
    private MarketNetwork() {
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1");
        registrar.playToServer(MarketActionPayload.TYPE, MarketActionPayload.CODEC, MarketNetwork::handleAction);
        registrar.playToClient(MarketSnapshotPayload.TYPE, MarketSnapshotPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> ElasticClientBridge.onSnapshot(payload)));
        registrar.playToClient(MarketPlayersPayload.TYPE, MarketPlayersPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> ElasticClientBridge.onPlayers(payload)));
        registrar.playToServer(MarketVisitPayload.TYPE, MarketVisitPayload.CODEC, MarketNetwork::handleVisit);
        registrar.playToServer(MarketConfigPayload.TYPE, MarketConfigPayload.CODEC, MarketNetwork::handleConfig);
        registrar.playToClient(MarketConfigResultPayload.TYPE, MarketConfigResultPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> ElasticClientBridge.onConfig(payload)));
        registrar.playToClient(MarketTradeResultPayload.TYPE, MarketTradeResultPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> ElasticClientBridge.onTradeResult(payload)));
        registrar.playToClient(MarketVisitNoticePayload.TYPE, MarketVisitNoticePayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> ElasticClientBridge.onVisitNotice(payload)));
    }

    private static void handleAction(MarketActionPayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) return;
        context.enqueueWork(() -> MarketService.handle(player, payload));
    }

    private static void handleVisit(MarketVisitPayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) return;
        context.enqueueWork(() -> MarketService.handleVisit(player, payload));
    }

    private static void handleConfig(MarketConfigPayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) return;
        context.enqueueWork(() -> MarketService.handleConfig(player, payload));
    }

    public static void sendTo(ServerPlayer player, MarketSnapshotPayload payload) {
        PacketDistributor.sendToPlayer(player, payload);
    }

    public static void sendToAll(MarketSnapshotPayload payload) {
        PacketDistributor.sendToAllPlayers(payload);
    }

    public static void sendPlayers(ServerPlayer player, MarketPlayersPayload payload) {
        PacketDistributor.sendToPlayer(player, payload);
    }

    public static void sendConfig(ServerPlayer player, MarketConfigResultPayload payload) {
        PacketDistributor.sendToPlayer(player, payload);
    }

    public static void sendTradeResult(ServerPlayer player, MarketTradeResultPayload payload) {
        PacketDistributor.sendToPlayer(player, payload);
    }

    public static void sendVisitNotice(ServerPlayer player, MarketVisitNoticePayload payload) {
        PacketDistributor.sendToPlayer(player, payload);
    }
}
