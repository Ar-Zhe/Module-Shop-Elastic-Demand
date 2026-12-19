package cn.autoforged.module_shop_elastic_demand.block;

import cn.autoforged.module_shop_elastic_demand.ElasticDemandMod;
import cn.autoforged.module_shop_elastic_demand.ModItems;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModBlocks {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(ElasticDemandMod.MOD_ID);

    public static final DeferredBlock<ElasticMarketCrateBlock> ELASTIC_MARKET_CRATE = BLOCKS.register(
            "elastic_market_crate", () -> new ElasticMarketCrateBlock(BlockBehaviour.Properties.of()
                    .strength(4.0F).sound(SoundType.METAL).noOcclusion()));
    public static final DeferredItem<BlockItem> ELASTIC_MARKET_CRATE_ITEM = ModItems.ITEMS.register(
            "elastic_market_crate", () -> new BlockItem(ELASTIC_MARKET_CRATE.get(),
                    new net.minecraft.world.item.Item.Properties().stacksTo(1)));

    private ModBlocks() {
    }

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
    }
}
