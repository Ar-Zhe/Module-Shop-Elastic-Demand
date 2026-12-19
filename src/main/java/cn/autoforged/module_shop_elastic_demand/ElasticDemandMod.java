package cn.autoforged.module_shop_elastic_demand;

import cn.autoforged.module_shop_elastic_demand.block.ModBlocks;
import cn.autoforged.module_shop_elastic_demand.block.ModBlockEntities;
import cn.autoforged.module_shop_elastic_demand.net.MarketNetwork;
import cn.autoforged.module_shop_elastic_demand.server.MarketEvents;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;

@Mod(ElasticDemandMod.MOD_ID)
public final class ElasticDemandMod {
    public static final String MOD_ID = "module_shop_elastic_demand";

    public ElasticDemandMod(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.COMMON, ElasticDemandConfig.SPEC);
        ModItems.ITEMS.register(modBus);
        ModBlocks.register(modBus);
        ModBlockEntities.register(modBus);
        ModCreativeTabs.register(modBus);
        modBus.addListener(MarketNetwork::register);

        NeoForge.EVENT_BUS.addListener(MarketEvents::onServerStarted);
        NeoForge.EVENT_BUS.addListener(MarketEvents::onServerTick);
        NeoForge.EVENT_BUS.addListener(MarketEvents::onLogin);
        NeoForge.EVENT_BUS.addListener(MarketEvents::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(MarketEvents::onBlockBreak);
    }
}
