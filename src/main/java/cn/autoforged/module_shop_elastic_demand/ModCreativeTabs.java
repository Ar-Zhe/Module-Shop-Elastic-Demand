package cn.autoforged.module_shop_elastic_demand;

import cn.autoforged.module_shop_elastic_demand.block.ModBlocks;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomModelData;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Creative inventory category for the physical crate only. */
public final class ModCreativeTabs {
    private static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ElasticDemandMod.MOD_ID);

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> MAIN = TABS.register("main",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.module_shop_elastic_demand"))
                    .icon(() -> {
                        ItemStack icon = ModBlocks.ELASTIC_MARKET_CRATE_ITEM.get().getDefaultInstance();
                        icon.set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(1));
                        return icon;
                    })
                    .displayItems((parameters, output) -> output.accept(ModBlocks.ELASTIC_MARKET_CRATE_ITEM.get()))
                    .build());

    private ModCreativeTabs() {
    }

    public static void register(IEventBus modBus) {
        TABS.register(modBus);
    }
}
