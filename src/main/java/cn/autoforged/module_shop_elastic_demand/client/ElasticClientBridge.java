package cn.autoforged.module_shop_elastic_demand.client;

import cn.autoforged.module_shop.client.screen.Nav;
import cn.autoforged.module_shop.client.screen.ShopScreen;
import cn.autoforged.module_shop_elastic_demand.ElasticDemandMod;
import cn.autoforged.module_shop_elastic_demand.net.MarketPlayersPayload;
import cn.autoforged.module_shop_elastic_demand.net.MarketConfigResultPayload;
import cn.autoforged.module_shop_elastic_demand.net.MarketSnapshotPayload;
import cn.autoforged.module_shop_elastic_demand.net.MarketTradeResultPayload;
import cn.autoforged.module_shop_elastic_demand.net.MarketVisitNoticePayload;
import net.minecraft.client.Minecraft;

public final class ElasticClientBridge {
    private ElasticClientBridge() {
    }

    public static void onSnapshot(MarketSnapshotPayload payload) {
        ClientMarketState.accept(payload.json(), payload.success(), payload.message(), payload.cratePos());
        Minecraft minecraft = Minecraft.getInstance();
        if (payload.openScreen() && minecraft.screen == null) {
            ClientMarketState.setPendingPos(payload.cratePos());
            // Module Shop's ShopScreen(String tab) preselects the addon page registered under our mod id.
            Nav.open(new ShopScreen(ElasticDemandMod.MOD_ID));
        }
    }

    public static void onPlayers(MarketPlayersPayload payload) {
        ClientMarketState.acceptPlayers(payload.itemId(), payload.json());
    }

    public static void onConfig(MarketConfigResultPayload payload) {
        ClientMarketConfig.accept(payload.ok(), payload.message(), payload.json());
    }

    public static void onTradeResult(MarketTradeResultPayload payload) {
        ClientTradeFeedback.accept(payload);
    }

    public static void onVisitNotice(MarketVisitNoticePayload payload) {
        ClientVisitNotice.accept(payload);
    }
}
