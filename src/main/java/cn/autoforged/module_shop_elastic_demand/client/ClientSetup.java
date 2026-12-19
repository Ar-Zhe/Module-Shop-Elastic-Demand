package cn.autoforged.module_shop_elastic_demand.client;

import cn.autoforged.module_shop.api.client.ShopModules;
import cn.autoforged.module_shop.api.client.AdminExtensions;
import cn.autoforged.module_shop_elastic_demand.ElasticDemandMod;
import cn.autoforged.module_shop_elastic_demand.block.ModBlockEntities;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

@EventBusSubscriber(modid = ElasticDemandMod.MOD_ID, value = Dist.CLIENT)
public final class ClientSetup {
    private ClientSetup() {
    }

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            ShopModules.registerPage(ElasticDemandMod.MOD_ID,
                    () -> Component.translatable("shop.module_shop_elastic_demand.entry"),
                    ElasticDemandPage::new, MarketFallbackScreen::new);
            AdminExtensions.registerAdminPage("elastic_demand_tiers",
                    () -> Component.translatable("ui.module_shop_elastic_demand.settings_module"),
                    ElasticDemandSettingsPage::new);
        });
    }

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModBlockEntities.ELASTIC_MARKET_CRATE.get(),
                context -> new ElasticMarketCrateRenderer());
    }

    @EventBusSubscriber(modid = ElasticDemandMod.MOD_ID, value = Dist.CLIENT)
    public static final class GameEvents {
        private GameEvents() {
        }

        @SubscribeEvent
        public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
            ClientMarketState.reset();
            ClientMarketConfig.reset();
            ClientTradeFeedback.reset();
            ClientVisitNotice.reset();
        }
    }
}
