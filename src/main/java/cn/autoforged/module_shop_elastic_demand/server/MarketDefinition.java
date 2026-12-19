package cn.autoforged.module_shop_elastic_demand.server;

import net.minecraft.resources.ResourceLocation;

public record MarketDefinition(ResourceLocation id, String name, String description,
                               long minPrice, long maxPrice, long initialPrice,
                               int startingStock, int stockCap, int playerStackCap, String volatilityTier,
                               int tier) {
    public boolean priceConfigured() {
        return minPrice > 0 && maxPrice >= minPrice;
    }

    public long safeInitialPrice() {
        if (!priceConfigured()) return 0L;
        return Math.max(minPrice, Math.min(maxPrice,
                initialPrice > 0 ? initialPrice : minPrice + (maxPrice - minPrice) / 2));
    }
}
