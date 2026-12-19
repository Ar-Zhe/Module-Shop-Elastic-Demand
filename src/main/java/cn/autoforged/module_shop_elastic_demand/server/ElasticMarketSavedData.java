package cn.autoforged.module_shop_elastic_demand.server;

import cn.autoforged.module_shop_elastic_demand.ElasticDemandConfig;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * Per-player elastic markets. Prices, stock, demand and history belong to the owner of a market;
 * holdings and their cost basis always belong to the player who traded.
 */
public final class ElasticMarketSavedData extends SavedData {
    private static final String FILE_ID = "module_shop_elastic_demand_market";
    private static final int HISTORY_MAX = 12;
    private static final int MAX_CATCHUP_DAYS = 30;

    private static final double BIAS_MIN = 0.82;
    private static final double BIAS_MAX = 1.18;

    private static final long TAG_BIAS = 0xB1A5L;
    private static final long TAG_INITIAL = 0x494E4954L;
    private static final long TAG_NOISE = 0x4E4F495345L;
    private static final long TAG_NUDGE = 0xD1B7L;

    private long salt;
    private boolean saltReady;
    private final Map<UUID, PlayerMarket> markets = new HashMap<>();
    private final Map<UUID, Map<String, Integer>> playerHoldings = new HashMap<>();
    private final Map<UUID, Map<String, Long>> holdingCosts = new HashMap<>();
    /** Last known main-half position of each player's protocol crate; used only for guided visits. */
    private final Map<UUID, CrateLocation> crateLocations = new HashMap<>();
    private final Map<UUID, String> playerNames = new HashMap<>();

    public record CrateLocation(ResourceLocation dimension, BlockPos pos, String ownerName) {
        public CrateLocation {
            pos = pos.immutable();
            ownerName = ownerName == null ? "" : ownerName;
        }
    }

    private ElasticMarketSavedData() {
    }

    public static ElasticMarketSavedData get(MinecraftServer server) {
        ElasticMarketSavedData data = server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(ElasticMarketSavedData::new, ElasticMarketSavedData::load), FILE_ID);
        data.ensureSalt(server.overworld().getSeed());
        return data;
    }

    private void ensureSalt(long worldSeed) {
        if (!saltReady) {
            salt = worldSeed;
            saltReady = true;
            setDirty();
        }
    }

    public static long dayOf(MinecraftServer server) {
        return Math.floorDiv(server.overworld().getDayTime(), 24000L);
    }

    // ------------------------------------------------------------------ persistence

    private static ElasticMarketSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        ElasticMarketSavedData data = new ElasticMarketSavedData();
        if (tag.contains("salt")) {
            data.salt = tag.getLong("salt");
            data.saltReady = true;
        }
        CompoundTag marketsTag = tag.getCompound("markets");
        for (String rawOwner : marketsTag.getAllKeys()) {
            UUID owner;
            try {
                owner = UUID.fromString(rawOwner);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            CompoundTag marketTag = marketsTag.getCompound(rawOwner);
            PlayerMarket market = new PlayerMarket(owner);
            market.lastDay = marketTag.getLong("lastDay");
            CompoundTag itemsTag = marketTag.getCompound("items");
            for (String itemId : itemsTag.getAllKeys()) {
                CompoundTag stateTag = itemsTag.getCompound(itemId);
                ItemState state = new ItemState();
                state.price = stateTag.getLong("price");
                state.stock = stateTag.getInt("stock");
                state.demandRemaining = stateTag.getInt("demandRemaining");
                state.soldToday = stateTag.getInt("soldToday");
                long[] history = stateTag.getLongArray("history");
                int from = Math.max(0, history.length - HISTORY_MAX);
                for (int i = from; i < history.length; i++) {
                    if (history[i] > 0L) state.history.add(history[i]);
                }
                market.items.put(itemId, state);
            }
            // Older builds stored one allowance per item. Those counters are discarded; the new
            // shared allowance starts full at the current cap.
            if (marketTag.contains("purchase_remaining")) {
                market.purchaseRemaining = Math.max(0, marketTag.getInt("purchase_remaining"));
            }
            data.markets.put(owner, market);
        }
        CompoundTag holdingsTag = tag.getCompound("playerHoldings");
        for (String rawOwner : holdingsTag.getAllKeys()) {
            UUID owner;
            try {
                owner = UUID.fromString(rawOwner);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            CompoundTag items = holdingsTag.getCompound(rawOwner);
            Map<String, Integer> counts = new HashMap<>();
            for (String itemId : items.getAllKeys()) {
                int count = items.getInt(itemId);
                if (count > 0) counts.put(itemId, count);
            }
            if (!counts.isEmpty()) data.playerHoldings.put(owner, counts);
        }
        CompoundTag costsTag = tag.getCompound("holdingCosts");
        for (String rawOwner : costsTag.getAllKeys()) {
            UUID owner;
            try {
                owner = UUID.fromString(rawOwner);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            CompoundTag items = costsTag.getCompound(rawOwner);
            Map<String, Long> costs = new HashMap<>();
            for (String itemId : items.getAllKeys()) {
                long cost = items.getLong(itemId);
                if (cost > 0L) costs.put(itemId, cost);
            }
            if (!costs.isEmpty()) data.holdingCosts.put(owner, costs);
        }
        CompoundTag cratesTag = tag.getCompound("crates");
        for (String rawOwner : cratesTag.getAllKeys()) {
            UUID owner;
            try {
                owner = UUID.fromString(rawOwner);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            CompoundTag crateTag = cratesTag.getCompound(rawOwner);
            ResourceLocation dimension = ResourceLocation.tryParse(crateTag.getString("dimension"));
            if (dimension == null || !crateTag.contains("pos")) continue;
            data.crateLocations.put(owner, new CrateLocation(dimension, BlockPos.of(crateTag.getLong("pos")),
                    crateTag.getString("name")));
        }
        CompoundTag namesTag = tag.getCompound("playerNames");
        for (String rawOwner : namesTag.getAllKeys()) {
            try {
                UUID owner = UUID.fromString(rawOwner);
                String name = namesTag.getString(rawOwner);
                if (!name.isBlank()) data.playerNames.put(owner, name);
            } catch (IllegalArgumentException ignored) {
                // Skip malformed ids.
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        if (saltReady) tag.putLong("salt", salt);
        CompoundTag marketsTag = new CompoundTag();
        for (Map.Entry<UUID, PlayerMarket> entry : markets.entrySet()) {
            PlayerMarket market = entry.getValue();
            CompoundTag marketTag = new CompoundTag();
            marketTag.putLong("lastDay", market.lastDay);
            CompoundTag itemsTag = new CompoundTag();
            for (Map.Entry<String, ItemState> stateEntry : market.items.entrySet()) {
                ItemState state = stateEntry.getValue();
                CompoundTag stateTag = new CompoundTag();
                stateTag.putLong("price", state.price);
                stateTag.putInt("stock", state.stock);
                stateTag.putInt("demandRemaining", state.demandRemaining);
                stateTag.putInt("soldToday", state.soldToday);
                long[] history = new long[state.history.size()];
                for (int i = 0; i < history.length; i++) history[i] = state.history.get(i);
                stateTag.putLongArray("history", history);
                itemsTag.put(stateEntry.getKey(), stateTag);
            }
            marketTag.put("items", itemsTag);
            marketTag.putInt("purchase_remaining", Math.max(0, market.purchaseRemaining));
            marketsTag.put(entry.getKey().toString(), marketTag);
        }
        tag.put("markets", marketsTag);

        CompoundTag holdingsTag = new CompoundTag();
        for (Map.Entry<UUID, Map<String, Integer>> entry : playerHoldings.entrySet()) {
            CompoundTag items = new CompoundTag();
            for (Map.Entry<String, Integer> item : entry.getValue().entrySet()) {
                if (item.getValue() != null && item.getValue() > 0) items.putInt(item.getKey(), item.getValue());
            }
            if (!items.isEmpty()) holdingsTag.put(entry.getKey().toString(), items);
        }
        tag.put("playerHoldings", holdingsTag);

        CompoundTag costsTag = new CompoundTag();
        for (Map.Entry<UUID, Map<String, Long>> entry : holdingCosts.entrySet()) {
            CompoundTag items = new CompoundTag();
            for (Map.Entry<String, Long> item : entry.getValue().entrySet()) {
                if (item.getValue() != null && item.getValue() > 0L) items.putLong(item.getKey(), item.getValue());
            }
            if (!items.isEmpty()) costsTag.put(entry.getKey().toString(), items);
        }
        tag.put("holdingCosts", costsTag);

        CompoundTag cratesTag = new CompoundTag();
        for (Map.Entry<UUID, CrateLocation> entry : crateLocations.entrySet()) {
            CrateLocation location = entry.getValue();
            CompoundTag crateTag = new CompoundTag();
            crateTag.putString("dimension", location.dimension().toString());
            crateTag.putLong("pos", location.pos().asLong());
            crateTag.putString("name", location.ownerName());
            cratesTag.put(entry.getKey().toString(), crateTag);
        }
        tag.put("crates", cratesTag);

        CompoundTag namesTag = new CompoundTag();
        for (Map.Entry<UUID, String> entry : playerNames.entrySet()) {
            if (entry.getValue() != null && !entry.getValue().isBlank()) {
                namesTag.putString(entry.getKey().toString(), entry.getValue());
            }
        }
        tag.put("playerNames", namesTag);
        return tag;
    }

    // ------------------------------------------------------------------ player directory / crates

    public void rememberPlayerName(UUID playerId, String name) {
        if (playerId == null || name == null || name.isBlank()) return;
        if (!name.equals(playerNames.put(playerId, name))) setDirty();
    }

    public String knownPlayerName(UUID playerId) {
        String name = playerNames.get(playerId);
        return name == null ? "" : name;
    }

    public void setCrateLocation(UUID owner, ResourceLocation dimension, BlockPos pos, String ownerName) {
        if (owner == null || dimension == null || pos == null) return;
        String cleanName = ownerName == null ? "" : ownerName;
        CrateLocation next = new CrateLocation(dimension, pos, cleanName);
        if (!next.equals(crateLocations.put(owner, next))) setDirty();
        rememberPlayerName(owner, cleanName);
    }

    public CrateLocation crateLocation(UUID owner) {
        return crateLocations.get(owner);
    }

    public Map<UUID, CrateLocation> crateLocations() {
        return Map.copyOf(crateLocations);
    }

    public void clearCrateLocation(ResourceLocation dimension, BlockPos pos) {
        if (dimension == null || pos == null) return;
        boolean changed = crateLocations.values().removeIf(location ->
                location.dimension().equals(dimension) && location.pos().equals(pos));
        if (changed) setDirty();
    }

    public java.util.Set<UUID> marketOwners() {
        return java.util.Set.copyOf(markets.keySet());
    }

    // ------------------------------------------------------------------ configurations

    private static long clamp(long value, long min, long max) {
        return Math.max(min, Math.min(max, value));
    }

    public static int demandCap() {
        try {
            return Math.max(0, ElasticDemandConfig.INSTANCE.dailyDemandQuota.get());
        } catch (RuntimeException | LinkageError ignored) {
            return 128;
        }
    }

    private static double stockRecovery() {
        try {
            return Math.max(0.0, Math.min(1.0, ElasticDemandConfig.INSTANCE.dailyStockRecovery.get()));
        } catch (RuntimeException | LinkageError ignored) {
            return 0.25;
        }
    }

    private static double stepFor(String tier) {
        try {
            if ("extreme".equals(tier)) return ElasticDemandConfig.INSTANCE.extremeStep.get();
            if ("high".equals(tier)) return ElasticDemandConfig.INSTANCE.highStep.get();
            return ElasticDemandConfig.INSTANCE.moderateStep.get();
        } catch (RuntimeException | LinkageError ignored) {
            if ("extreme".equals(tier)) return 0.10;
            if ("high".equals(tier)) return 0.055;
            return 0.025;
        }
    }

    private static double stockPressureFactor() {
        try {
            return ElasticDemandConfig.INSTANCE.stockPressure.get();
        } catch (RuntimeException | LinkageError ignored) {
            return 0.06;
        }
    }

    private static double meanReversionFactor() {
        try {
            return ElasticDemandConfig.INSTANCE.meanReversion.get();
        } catch (RuntimeException | LinkageError ignored) {
            return 0.18;
        }
    }

    private static double soldPressureFactor() {
        try {
            return ElasticDemandConfig.INSTANCE.soldPressure.get();
        } catch (RuntimeException | LinkageError ignored) {
            return 0.04;
        }
    }

    // ------------------------------------------------------------------ deterministic personal pricing

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private double sample(UUID owner, String itemId, long a, long b) {
        long h = mix64(salt ^ 0x9E3779B97F4A7C15L);
        h = mix64(h ^ owner.getMostSignificantBits());
        h = mix64(h ^ owner.getLeastSignificantBits());
        h = mix64(h ^ ((long) itemId.hashCode() & 0xFFFFFFFFL) ^ (a * 0x9E3779B97F4A7C15L));
        h = mix64(h ^ (b * 0xBF58476D1CE4E5B9L));
        return (h >>> 11) * 0x1.0p-53;
    }

    /** The owner's fixed personal reference price ("建议价格线"). */
    public long personalAnchor(UUID owner, MarketDefinition definition) {
        if (!definition.priceConfigured()) return 0L;
        double bias = BIAS_MIN + (BIAS_MAX - BIAS_MIN) * sample(owner, definition.id().toString(), TAG_BIAS, 0x51L);
        long raw = Math.round((double) definition.safeInitialPrice() * bias);
        return clamp(raw, definition.minPrice(), definition.maxPrice());
    }

    private long initialPrice(UUID owner, MarketDefinition definition, long day) {
        if (!definition.priceConfigured()) return 0L;
        long anchor = personalAnchor(owner, definition);
        double span = (double) (definition.maxPrice() - definition.minPrice());
        double noise = (sample(owner, definition.id().toString(), day, TAG_INITIAL) * 2.0 - 1.0)
                * stepFor(definition.volatilityTier()) * span;
        return clamp(Math.round((double) anchor + noise), definition.minPrice(), definition.maxPrice());
    }

    private static void rememberPrice(ItemState state, long oldPrice) {
        if (oldPrice <= 0L) return;
        if (!state.history.isEmpty() && state.history.get(state.history.size() - 1) == oldPrice) return;
        state.history.add(oldPrice);
        while (state.history.size() > HISTORY_MAX) state.history.remove(0);
    }

    private ItemState newState(UUID owner, MarketDefinition definition, long day) {
        ItemState state = new ItemState();
        state.price = initialPrice(owner, definition, day);
        state.stock = definition.startingStock();
        state.demandRemaining = definition.priceConfigured() ? demandCap() : 0;
        state.soldToday = 0;
        return state;
    }

    // ------------------------------------------------------------------ daily rolling

    private boolean rollDay(PlayerMarket market, long day, List<MarketDefinition> definitions) {
        boolean changed = false;
        UUID owner = market.owner;
        int cap = demandCap();
        double recovery = stockRecovery();
        double pressureFactor = stockPressureFactor();
        double reversionFactor = meanReversionFactor();
        double soldFactor = soldPressureFactor();
        if (addDailyPurchase(market)) changed = true;
        for (MarketDefinition definition : definitions) {
            String key = definition.id().toString();
            ItemState state = market.items.get(key);
            if (state == null) {
                market.items.put(key, newState(owner, definition, day));
                changed = true;
                continue;
            }
            if (!definition.priceConfigured()) {
                if (state.price != 0L) {
                    rememberPrice(state, state.price);
                    state.price = 0L;
                    changed = true;
                }
                if (state.soldToday != 0 || state.demandRemaining != 0) {
                    state.soldToday = 0;
                    state.demandRemaining = 0;
                    changed = true;
                }
                continue;
            }
            long oldPrice = state.price;
            if (oldPrice <= 0L) {
                oldPrice = initialPrice(owner, definition, day - 1L);
            } else {
                oldPrice = clamp(oldPrice, definition.minPrice(), definition.maxPrice());
            }
            long anchor = personalAnchor(owner, definition);
            double span = (double) (definition.maxPrice() - definition.minPrice());
            double noise = (sample(owner, key, day, TAG_NOISE) * 2.0 - 1.0)
                    * stepFor(definition.volatilityTier()) * span;
            double stockRatio = definition.stockCap() <= 0 ? 0.5 : state.stock / (double) definition.stockCap();
            double pressure = (0.5 - stockRatio) * pressureFactor * span;
            double soldRatio = cap <= 0 ? 0.0 : Math.min(1.0, Math.max(0, state.soldToday) / (double) cap);
            double soldPush = -soldRatio * soldFactor * span;
            double reversion = (double) (anchor - oldPrice) * reversionFactor;
            long next = clamp(Math.round((double) oldPrice + noise + pressure + soldPush + reversion),
                    definition.minPrice(), definition.maxPrice());
            if (next == oldPrice && definition.maxPrice() > definition.minPrice()) {
                int direction = sample(owner, key, day, TAG_NUDGE) < 0.5 ? -1 : 1;
                next = clamp(oldPrice + direction, definition.minPrice(), definition.maxPrice());
                if (next == oldPrice) next = clamp(oldPrice - direction, definition.minPrice(), definition.maxPrice());
            }
            if (next != oldPrice) {
                rememberPrice(state, oldPrice);
                state.price = next;
                changed = true;
            }
            if (state.soldToday != 0) {
                state.soldToday = 0;
                changed = true;
            }
            if (state.demandRemaining != cap) {
                state.demandRemaining = cap;
                changed = true;
            }
            long recovered = state.stock + Math.round((definition.startingStock() - state.stock) * recovery);
            int newStock = (int) clamp(recovered, 0, definition.stockCap());
            if (newStock != state.stock) {
                state.stock = newStock;
                changed = true;
            }
        }
        return changed;
    }

    private boolean rollMarket(PlayerMarket market, List<MarketDefinition> definitions, long today) {
        if (market.lastDay == today) return false;
        boolean changed = false;
        if (market.lastDay > today) {
            market.lastDay = today;
            return true;
        }
        long gap = today - market.lastDay;
        if (gap > MAX_CATCHUP_DAYS) {
            int cap = demandCap();
            for (MarketDefinition definition : definitions) {
                String key = definition.id().toString();
                if (!definition.priceConfigured()) {
                    ItemState state = market.items.get(key);
                    if (state == null) {
                        market.items.put(key, newState(market.owner, definition, today));
                    } else if (state.price != 0L || !state.history.isEmpty() || state.soldToday != 0 || state.demandRemaining != 0) {
                        state.price = 0L;
                        state.history.clear();
                        state.soldToday = 0;
                        state.demandRemaining = 0;
                    }
                    changed = true;
                    continue;
                }
                ItemState fresh = newState(market.owner, definition, today);
                fresh.demandRemaining = Math.max(cap, 0);
                market.items.put(key, fresh);
                changed = true;
            }
            market.purchaseRemaining = MarketTiers.purchase().cap();
            market.lastDay = today;
            return true;
        }
        for (long day = market.lastDay + 1L; day <= today; day++) {
            changed |= rollDay(market, day, definitions);
        }
        market.lastDay = today;
        return changed || true;
    }

    private boolean reconcileItems(PlayerMarket market, List<MarketDefinition> definitions) {
        boolean changed = false;
        int cap = demandCap();
        int purchaseCap = MarketTiers.purchase().cap();
        int allowed = (int) clamp(market.purchaseRemaining, 0, purchaseCap);
        if (allowed != market.purchaseRemaining) {
            market.purchaseRemaining = allowed;
            changed = true;
        }
        for (MarketDefinition definition : definitions) {
            String key = definition.id().toString();
            ItemState state = market.items.get(key);
            if (state == null) {
                market.items.put(key, newState(market.owner, definition, market.lastDay));
                changed = true;
                continue;
            }
            if (!definition.priceConfigured()) {
                if (state.price != 0L) {
                    rememberPrice(state, state.price);
                    state.price = 0L;
                    changed = true;
                }
                if (state.soldToday != 0) {
                    state.soldToday = 0;
                    changed = true;
                }
                if (state.demandRemaining != 0) {
                    state.demandRemaining = 0;
                    changed = true;
                }
                continue;
            }
            long oldPrice = state.price;
            long price = clamp(oldPrice, definition.minPrice(), definition.maxPrice());
            if (price <= 0L) price = initialPrice(market.owner, definition, market.lastDay);
            if (price != oldPrice) {
                if (oldPrice > 0L) rememberPrice(state, oldPrice);
                else state.history.clear();
                state.price = price;
                changed = true;
            }
            int stock = (int) clamp(state.stock, 0, definition.stockCap());
            if (stock != state.stock) {
                state.stock = stock;
                changed = true;
            }
            int remaining = Math.max(0, Math.min(cap, state.demandRemaining));
            if (remaining != state.demandRemaining) {
                state.demandRemaining = remaining;
                changed = true;
            }
            if (state.soldToday < 0) {
                state.soldToday = 0;
                changed = true;
            }
        }
        return changed;
    }

    private static List<MarketDefinition> copyDefinitions(Iterable<MarketDefinition> definitions) {
        List<MarketDefinition> list = new ArrayList<>();
        for (MarketDefinition definition : definitions) {
            if (definition != null) list.add(definition);
        }
        return list;
    }

    /** Creates or brings the owner's market up to date, including offline catch-up. */
    public void ensureMarket(UUID owner, Iterable<MarketDefinition> definitions, long today) {
        List<MarketDefinition> list = copyDefinitions(definitions);
        boolean changed = false;
        PlayerMarket market = markets.get(owner);
        if (market == null) {
            market = new PlayerMarket(owner);
            market.lastDay = today;
            market.purchaseRemaining = MarketTiers.purchase().cap();
            for (MarketDefinition definition : list) {
                market.items.put(definition.id().toString(), newState(owner, definition, today));
            }
            markets.put(owner, market);
            changed = true;
        } else {
            changed |= rollMarket(market, list, today);
            changed |= reconcileItems(market, list);
        }
        changed |= reconcileHoldings(list);
        if (changed) setDirty();
    }

    public void reconcile(Iterable<MarketDefinition> definitions, long today) {
        List<MarketDefinition> list = copyDefinitions(definitions);
        boolean changed = false;
        for (PlayerMarket market : markets.values()) {
            changed |= rollMarket(market, list, today);
            changed |= reconcileItems(market, list);
        }
        changed |= reconcileHoldings(list);
        if (changed) setDirty();
    }

    /**
     * Called as the world clock advances. Rolls every existing personal market once per new day.
     * @return true when at least one market crossed into a new day.
     */
    public boolean advanceToDay(Iterable<MarketDefinition> definitions, long today) {
        List<MarketDefinition> list = copyDefinitions(definitions);
        boolean rolled = false;
        boolean changed = false;
        for (PlayerMarket market : markets.values()) {
            if (market.lastDay < today) {
                rolled = true;
                changed |= rollMarket(market, list, today);
            } else if (market.lastDay > today) {
                market.lastDay = today;
                changed = true;
            }
        }
        if (changed) setDirty();
        return rolled;
    }

    /**
     * Rebuilds today's quotes after an administrator changes the tier policy, keeping history and
     * holdings while clamping stock, demand allowance and the shared purchase allowance.
     */
    public void rebasePrices(Iterable<MarketDefinition> definitions, long today) {
        List<MarketDefinition> list = copyDefinitions(definitions);
        boolean changed = false;
        int demandLimit = demandCap();
        int purchaseCap = MarketTiers.purchase().cap();
        for (PlayerMarket market : markets.values()) {
            changed |= rollMarket(market, list, today);
            int allowance = (int) clamp(market.purchaseRemaining, 0, purchaseCap);
            if (allowance != market.purchaseRemaining) {
                market.purchaseRemaining = allowance;
                changed = true;
            }
            for (MarketDefinition definition : list) {
                String key = definition.id().toString();
                ItemState state = market.items.get(key);
                if (state == null) continue;
                if (!definition.priceConfigured()) {
                    if (state.price != 0L) {
                        rememberPrice(state, state.price);
                        state.price = 0L;
                        changed = true;
                    }
                    if (state.soldToday != 0 || state.demandRemaining != 0) {
                        state.soldToday = 0;
                        state.demandRemaining = 0;
                        changed = true;
                    }
                    continue;
                }
                long newPrice = initialPrice(market.owner, definition, Math.max(today, market.lastDay));
                if (state.price != newPrice) {
                    if (state.price > 0L) rememberPrice(state, state.price);
                    state.price = newPrice;
                    changed = true;
                }
                int stock = (int) clamp(state.stock, 0, definition.stockCap());
                if (stock != state.stock) {
                    state.stock = stock;
                    changed = true;
                }
                if (state.soldToday != 0 || state.demandRemaining != demandLimit) {
                    state.soldToday = 0;
                    state.demandRemaining = demandLimit;
                    changed = true;
                }
            }
        }
        if (changed) setDirty();
    }

    // ------------------------------------------------------------------ market reads

    private ItemState state(UUID owner, MarketDefinition definition) {
        PlayerMarket market = markets.get(owner);
        return market == null ? null : market.items.get(definition.id().toString());
    }

    public long price(UUID owner, MarketDefinition definition) {
        ItemState state = state(owner, definition);
        return state == null ? 0L : state.price;
    }

    public int stock(UUID owner, MarketDefinition definition) {
        ItemState state = state(owner, definition);
        return state == null ? 0 : state.stock;
    }

    public int demandRemaining(UUID owner, MarketDefinition definition) {
        ItemState state = state(owner, definition);
        return state == null ? 0 : Math.max(0, state.demandRemaining);
    }

    public int soldToday(UUID owner, MarketDefinition definition) {
        ItemState state = state(owner, definition);
        return state == null ? 0 : Math.max(0, state.soldToday);
    }

    public List<Long> history(UUID owner, MarketDefinition definition) {
        ItemState state = state(owner, definition);
        return state == null ? List.of() : List.copyOf(state.history);
    }

    public boolean canTake(UUID owner, MarketDefinition definition, int amount) {
        return amount > 0 && stock(owner, definition) >= amount;
    }

    public boolean canAdd(UUID owner, MarketDefinition definition, int amount) {
        if (amount <= 0) return false;
        ItemState state = state(owner, definition);
        if (state == null) return false;
        return state.stock <= definition.stockCap() - amount;
    }

    public boolean canFulfillDemand(UUID owner, MarketDefinition definition, int amount) {
        return amount > 0 && demandRemaining(owner, definition) >= amount;
    }

    private void mutate(UUID owner, MarketDefinition definition) {
        ensurePresent(owner, definition);
        setDirty();
    }

    private ItemState ensurePresent(UUID owner, MarketDefinition definition) {
        PlayerMarket market = markets.computeIfAbsent(owner, PlayerMarket::new);
        return market.items.computeIfAbsent(definition.id().toString(), key -> newState(owner, definition, market.lastDay));
    }

    /** Removes stock when somebody buys from this market. */
    public void takeStock(UUID owner, MarketDefinition definition, int amount) {
        ItemState state = ensurePresent(owner, definition);
        state.stock = (int) clamp(state.stock - amount, 0, definition.stockCap());
        setDirty();
    }

    /** Adds stock without touching demand; used when restoring or administrating a market. */
    public void addStock(UUID owner, MarketDefinition definition, int amount) {
        ItemState state = ensurePresent(owner, definition);
        state.stock = (int) clamp((long) state.stock + amount, 0, definition.stockCap());
        setDirty();
    }

    /** Records a purchase from visitors or the owner: stock grows, demand and price pressure are consumed. */
    public void recordSale(UUID owner, MarketDefinition definition, int amount) {
        ItemState state = ensurePresent(owner, definition);
        state.stock = (int) clamp((long) state.stock + amount, 0, definition.stockCap());
        state.demandRemaining = Math.max(0, state.demandRemaining - amount);
        state.soldToday = (int) Math.min(1_000_000_000L, (long) state.soldToday + amount);
        setDirty();
    }

    // ------------------------------------------------------------------ shared daily purchase allowance

    /** Adds the daily refill once for the player, regardless of how many goods exist. */
    private boolean addDailyPurchase(PlayerMarket market) {
        MarketTiers.Purchase quota = MarketTiers.purchase();
        int cap = Math.max(0, quota.cap());
        int next = (int) clamp((long) market.purchaseRemaining + Math.max(0, quota.dailyGrant()), 0, cap);
        if (next == market.purchaseRemaining) return false;
        market.purchaseRemaining = next;
        return true;
    }

    /** How many units of any goods the player may still buy under the shared allowance. */
    public int purchaseRemaining(UUID playerId) {
        int cap = MarketTiers.purchase().cap();
        PlayerMarket market = markets.get(playerId);
        if (market == null) return cap;
        return (int) clamp(market.purchaseRemaining, 0, cap);
    }

    public boolean canConsumePurchase(UUID playerId, int amount) {
        return amount > 0 && purchaseRemaining(playerId) >= amount;
    }

    public void consumePurchase(UUID playerId, int amount) {
        if (amount <= 0) return;
        PlayerMarket market = markets.get(playerId);
        if (market == null) return;
        int remaining = Math.max(0, purchaseRemaining(playerId) - amount);
        if (remaining != market.purchaseRemaining) {
            market.purchaseRemaining = remaining;
            setDirty();
        }
    }

    // ------------------------------------------------------------------ holdings (always the trader's own)

    public int holding(UUID playerId, MarketDefinition definition) {
        Map<String, Integer> holdings = playerHoldings.get(playerId);
        if (holdings == null) return 0;
        Integer value = holdings.get(definition.id().toString());
        return value == null ? 0 : Math.max(0, value);
    }

    public boolean canTakeHolding(UUID playerId, MarketDefinition definition, int amount) {
        return amount > 0 && holding(playerId, definition) >= amount;
    }

    public boolean canAddHolding(UUID playerId, MarketDefinition definition, int amount) {
        if (amount <= 0) return false;
        return holding(playerId, definition) <= definition.playerStackCap() - amount;
    }

    private static long saturatingAdd(long left, long right) {
        if (right > 0L && left > Long.MAX_VALUE - right) return Long.MAX_VALUE;
        if (right < 0L && left < Long.MIN_VALUE - right) return Long.MIN_VALUE;
        return left + right;
    }

    private static long saturatingMultiply(int count, long unitPrice) {
        if (count <= 0 || unitPrice <= 0L) return 0L;
        if (unitPrice > Long.MAX_VALUE / count) return Long.MAX_VALUE;
        return unitPrice * count;
    }

    /** Cost basis of the current holding; old saves without recorded costs fall back to the reference price. */
    public long costBasis(UUID playerId, MarketDefinition definition) {
        int count = holding(playerId, definition);
        if (count <= 0) return 0L;
        Map<String, Long> costs = holdingCosts.get(playerId);
        if (costs != null) {
            Long recorded = costs.get(definition.id().toString());
            if (recorded != null && recorded > 0L) return recorded;
        }
        return saturatingMultiply(count, definition.safeInitialPrice());
    }

    public long averageCost(UUID playerId, MarketDefinition definition) {
        int count = holding(playerId, definition);
        if (count <= 0) return 0L;
        return Math.round(costBasis(playerId, definition) / (double) count);
    }

    public void addHolding(UUID playerId, MarketDefinition definition, int amount, long cost) {
        if (amount <= 0) return;
        String key = definition.id().toString();
        Map<String, Integer> holdings = playerHoldings.computeIfAbsent(playerId, ignored -> new HashMap<>());
        Map<String, Long> costs = holdingCosts.computeIfAbsent(playerId, ignored -> new HashMap<>());
        int existing = holdings.getOrDefault(key, 0);
        long previousCost = costs.getOrDefault(key, 0L);
        if (existing > 0 && previousCost <= 0L) {
            previousCost = saturatingMultiply(existing, definition.safeInitialPrice());
        }
        holdings.put(key, existing + amount);
        costs.put(key, saturatingAdd(previousCost, Math.max(0L, cost)));
        setDirty();
    }

    public void takeHolding(UUID playerId, MarketDefinition definition, int amount) {
        if (amount <= 0) return;
        String key = definition.id().toString();
        Map<String, Integer> holdings = playerHoldings.get(playerId);
        if (holdings == null) return;
        int existing = holdings.getOrDefault(key, 0);
        if (existing <= 0) return;
        int remaining = existing - amount;
        Map<String, Long> costs = holdingCosts.get(playerId);
        if (remaining <= 0) {
            holdings.remove(key);
            if (holdings.isEmpty()) playerHoldings.remove(playerId);
            if (costs != null) {
                costs.remove(key);
                if (costs.isEmpty()) holdingCosts.remove(playerId);
            }
        } else {
            long oldCost = costBasis(playerId, definition);
            long newCost = Math.max(0L, Math.round((double) oldCost * (double) remaining / (double) existing));
            holdings.put(key, remaining);
            if (costs == null) costs = holdingCosts.computeIfAbsent(playerId, ignored -> new HashMap<>());
            costs.put(key, newCost);
        }
        setDirty();
    }

    private boolean reconcileHoldings(List<MarketDefinition> definitions) {
        boolean changed = false;
        Iterator<Map.Entry<UUID, Map<String, Integer>>> playerIterator = playerHoldings.entrySet().iterator();
        while (playerIterator.hasNext()) {
            Map.Entry<UUID, Map<String, Integer>> playerEntry = playerIterator.next();
            UUID playerId = playerEntry.getKey();
            Map<String, Integer> holdings = playerEntry.getValue();
            Map<String, Long> costs = holdingCosts.get(playerId);
            Iterator<Map.Entry<String, Integer>> iterator = holdings.entrySet().iterator();
            while (iterator.hasNext()) {
                Map.Entry<String, Integer> entry = iterator.next();
                MarketDefinition definition = null;
                for (MarketDefinition candidate : definitions) {
                    if (candidate.id().toString().equals(entry.getKey())) {
                        definition = candidate;
                        break;
                    }
                }
                if (definition == null) continue;
                int count = entry.getValue() == null ? 0 : entry.getValue();
                if (count <= 0) {
                    iterator.remove();
                    if (costs != null) costs.remove(entry.getKey());
                    changed = true;
                    continue;
                }
                int cap = definition.playerStackCap();
                if (count > cap) {
                    long oldCost = costBasis(playerId, definition);
                    long newCost = cap <= 0 ? 0L : Math.round((double) oldCost * (double) cap / (double) count);
                    if (cap <= 0) {
                        iterator.remove();
                        if (costs != null) costs.remove(entry.getKey());
                    } else {
                        entry.setValue(cap);
                        if (costs != null) costs.put(entry.getKey(), newCost);
                    }
                    changed = true;
                }
            }
            if (holdings.isEmpty()) {
                playerIterator.remove();
                holdingCosts.remove(playerId);
            } else if (costs != null && costs.isEmpty()) {
                holdingCosts.remove(playerId);
            }
        }
        return changed;
    }

    // ------------------------------------------------------------------ data classes

    private static final class PlayerMarket {
        final UUID owner;
        long lastDay;
        final Map<String, ItemState> items = new HashMap<>();
        int purchaseRemaining = MarketTiers.purchase().cap();

        PlayerMarket(UUID owner) {
            this.owner = owner;
        }
    }

    private static final class ItemState {
        long price;
        int stock;
        int demandRemaining;
        int soldToday;
        final List<Long> history = new ArrayList<>();
    }
}
