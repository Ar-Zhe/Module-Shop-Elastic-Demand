package cn.autoforged.module_shop_elastic_demand.server;

import cn.autoforged.module_shop_elastic_demand.ElasticDemandMod;
import cn.autoforged.module_shop_elastic_demand.SeedCatalog;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Reads the server-editable catalog; item names, IDs and textures are bundled from the wiki index. */
public final class ElasticCatalog {
    private static final Logger LOGGER = LoggerFactory.getLogger("module_shop_elastic_demand/catalog");
    private static volatile List<MarketDefinition> definitions = List.of();
    private static volatile Path configFile;

    private ElasticCatalog() {
    }

    public static synchronized void loadOrCreate(Path file) {
        configFile = file;
        try {
            Files.createDirectories(file.getParent());
            MarketTiers.loadOrCreate(file.getParent());
            if (Files.notExists(file)) {
                try (InputStream input = ElasticCatalog.class.getResourceAsStream("/elastic_demand_items.json")) {
                    if (input == null) throw new IOException("Bundled catalog resource missing");
                    Files.copy(input, file);
                }
                LOGGER.info("Created server item catalog at {}", file);
            }
            JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonArray items = root.getAsJsonArray("items");
            Map<String, MarketDefinition> loaded = new LinkedHashMap<>();
            int skipped = 0;
            for (JsonElement element : items) {
                try {
                    JsonObject json = element.getAsJsonObject();
                    String rawId = json.get("item_id").getAsString().trim();
                    ResourceLocation id = rawId.contains(":") ? ResourceLocation.tryParse(rawId)
                            : ResourceLocation.fromNamespaceAndPath(ElasticDemandMod.MOD_ID, rawId);
                    if (id == null) throw new IllegalArgumentException("Invalid item_id: " + rawId);
                    String fallbackName = SeedCatalog.find(id.getPath()) != null
                            ? SeedCatalog.find(id.getPath()).name()
                            : id.getPath();
                    String name = string(json, "name", fallbackName);
                    String description = string(json, "description",
                            SeedCatalog.find(id.getPath()) == null ? "" : SeedCatalog.find(id.getPath()).description());
                    long legacyInitial = number(json, "initial_price", 0L);
                    int starting = integer(json, "starting_stock", 64);
                    int cap = integer(json, "stock_cap", 256);
                    int playerCap = integer(json, "player_cap", 999);
                    int tier = integer(json, "tier", defaultTier(legacyInitial));
                    if (tier < 1 || tier > MarketTiers.COUNT) {
                        throw new IllegalArgumentException("tier must be 1, 2 or 3 for " + id);
                    }
                    if (starting < 0 || cap < 1 || starting > cap || playerCap < 1 || playerCap > 1_000_000) {
                        throw new IllegalArgumentException("Invalid range or stock limits for " + id);
                    }
                    MarketTiers.Tier policy = MarketTiers.get(tier);
                    MarketDefinition definition = new MarketDefinition(id, name, description,
                            policy.minPrice(), policy.maxPrice(), policy.startPrice(), starting, cap, playerCap,
                            policy.volatilityId(), tier);
                    if (loaded.putIfAbsent(id.toString(), definition) != null) {
                        throw new IllegalArgumentException("Duplicate item_id: " + id);
                    }
                } catch (RuntimeException error) {
                    skipped++;
                    LOGGER.warn("Skipping invalid elastic-demand catalog entry: {}", error.getMessage());
                }
            }
            definitions = List.copyOf(loaded.values());
            LOGGER.info("Loaded {} elastic-demand goods ({} invalid entries skipped)", definitions.size(), skipped);
        } catch (IOException | RuntimeException error) {
            LOGGER.error("Could not load elastic-demand item catalog {}", file, error);
            definitions = List.of();
        }
    }

    public static synchronized boolean reload() {
        if (configFile == null) return false;
        loadOrCreate(configFile);
        return !definitions.isEmpty();
    }

    /** Applies a policy sent from the in-game settings page, persists it and rebuilds definitions. */
    public static synchronized String applyTierConfig(String rawJson) throws IOException {
        if (configFile == null) throw new IOException("商品目录尚未加载");
        String stored = MarketTiers.apply(rawJson);
        loadOrCreate(configFile);
        return stored;
    }

    public static String tierConfigJson() {
        return MarketTiers.toJsonString();
    }

    /** Old item files have no explicit tier; derive it from their starting price. */
    private static int defaultTier(long initialPrice) {
        if (initialPrice <= 0L) return 1;
        if (initialPrice <= 125L) return 1;
        if (initialPrice <= 180L) return 2;
        return 3;
    }

    public static List<MarketDefinition> all() {
        return definitions;
    }

    public static MarketDefinition find(String itemId) {
        if (itemId == null) return null;
        for (MarketDefinition definition : definitions) {
            if (definition.id().toString().equals(itemId)) return definition;
        }
        return null;
    }

    private static String string(JsonObject json, String key, String fallback) {
        return json.has(key) && !json.get(key).isJsonNull() ? json.get(key).getAsString() : fallback;
    }

    private static long number(JsonObject json, String key, long fallback) {
        return json.has(key) && !json.get(key).isJsonNull() ? json.get(key).getAsLong() : fallback;
    }

    private static int integer(JsonObject json, String key, int fallback) {
        return json.has(key) && !json.get(key).isJsonNull() ? json.get(key).getAsInt() : fallback;
    }
}
