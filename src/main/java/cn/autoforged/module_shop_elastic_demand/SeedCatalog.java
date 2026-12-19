package cn.autoforged.module_shop_elastic_demand;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Bundled names and item IDs sourced from the Endfield Wiki elastic-goods index. */
public final class SeedCatalog {
    public record Seed(String itemId, String name, String description, String iconResource,
                       String iconSource, String volatilityTier) {
    }

    private static final List<Seed> SEEDS = load();
    private static final Map<String, Seed> BY_ID = index(SEEDS);

    private SeedCatalog() {
    }

    public static List<Seed> all() {
        return SEEDS;
    }

    public static Seed find(String itemId) {
        return BY_ID.get(itemId);
    }

    private static List<Seed> load() {
        try (InputStream input = SeedCatalog.class.getResourceAsStream("/elastic_demand_items.json")) {
            if (input == null) {
                throw new IllegalStateException("Missing /elastic_demand_items.json");
            }
            JsonObject root = JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
            List<Seed> seeds = new ArrayList<>();
            for (JsonElement element : root.getAsJsonArray("items")) {
                JsonObject item = element.getAsJsonObject();
                String id = item.get("item_id").getAsString();
                seeds.add(new Seed(id, item.get("name").getAsString(),
                        item.has("description") ? item.get("description").getAsString() : "",
                        item.has("icon_resource") ? item.get("icon_resource").getAsString() : "",
                        item.has("icon_source") ? item.get("icon_source").getAsString() : "",
                        item.has("volatility_tier") ? item.get("volatility_tier").getAsString() : "moderate"));
            }
            return List.copyOf(seeds);
        } catch (Exception exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    private static Map<String, Seed> index(List<Seed> seeds) {
        Map<String, Seed> result = new LinkedHashMap<>();
        for (Seed seed : seeds) {
            result.put(seed.itemId(), seed);
        }
        return Map.copyOf(result);
    }
}
