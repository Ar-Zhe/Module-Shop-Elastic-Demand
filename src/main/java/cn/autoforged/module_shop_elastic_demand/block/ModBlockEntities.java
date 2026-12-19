package cn.autoforged.module_shop_elastic_demand.block;

import cn.autoforged.module_shop_elastic_demand.ElasticDemandMod;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModBlockEntities {
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITY_TYPES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, ElasticDemandMod.MOD_ID);

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ElasticMarketCrateBlockEntity>>
            ELASTIC_MARKET_CRATE = BLOCK_ENTITY_TYPES.register("elastic_market_crate",
            () -> BlockEntityType.Builder.of(ElasticMarketCrateBlockEntity::new,
                    ModBlocks.ELASTIC_MARKET_CRATE.get()).build(null));

    private ModBlockEntities() {
    }

    public static void register(IEventBus bus) {
        BLOCK_ENTITY_TYPES.register(bus);
    }
}
