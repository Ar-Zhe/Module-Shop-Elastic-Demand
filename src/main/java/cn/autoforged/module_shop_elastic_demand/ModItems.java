package cn.autoforged.module_shop_elastic_demand;

import net.minecraft.world.item.Item;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Only the physical protocol crate is an item; market goods live in the server-side virtual inventory. */
public final class ModItems {
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ElasticDemandMod.MOD_ID);

    private ModItems() {
    }
}
