package cn.autoforged.module_shop_elastic_demand.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-editable policy for elastic-demand goods. The three grades drive prices and fluctuation
 * bounds; every purchased item shares one personal allowance, refilled once per game day.
 */
public final class MarketTiers {
    public static final int COUNT = 3;
    public static final long MAX_PRICE = 1_000_000_000_000L;
    public static final int DEFAULT_DAILY_GRANT = 230;
    public static final int DEFAULT_PURCHASE_CAP = 460;
    private static final Logger LOGGER = LoggerFactory.getLogger("module_shop_elastic_demand/tiers");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public record Tier(int tier, long startPrice, int floorPercent, int ceilPercent) {
        public long minPrice() {
            long floor = Math.round(startPrice * (100.0 - floorPercent) / 100.0);
            return Math.max(1L, floor);
        }

        public long maxPrice() {
            long ceil = Math.round(startPrice * (100.0 + ceilPercent) / 100.0);
            return Math.max(startPrice, ceil);
        }

        public String volatilityId() {
            return tier <= 1 ? "moderate" : tier == 2 ? "high" : "extreme";
        }
    }

    /** Personal allowance shared by all goods. */
    public record Purchase(int dailyGrant, int cap) {
    }

    /** What the "Visit" button in the price comparison does for ordinary players. */
    public enum VisitMode {
        TELEPORT("teleport"),
        COORDINATES("coordinates");

        private final String id;

        VisitMode(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }

        public static VisitMode fromId(String id) {
            for (VisitMode mode : values()) {
                if (mode.id.equals(id)) return mode;
            }
            throw new IllegalArgumentException("前往方式必须是 teleport 或 coordinates");
        }
    }

    public record Policy(List<Tier> tiers, Purchase purchase, VisitMode visitMode) {
    }

    private static volatile List<Tier> tiers = defaults();
    private static volatile Purchase purchase = defaultPurchase();
    private static volatile VisitMode visitMode = VisitMode.TELEPORT;
    private static volatile Path configFile;

    private MarketTiers() {
    }

    public static List<Tier> defaults() {
        return List.of(
                new Tier(1, 110L, 20, 20),
                new Tier(2, 180L, 35, 40),
                new Tier(3, 220L, 35, 35));
    }

    public static Purchase defaultPurchase() {
        return new Purchase(DEFAULT_DAILY_GRANT, DEFAULT_PURCHASE_CAP);
    }

    public static List<Tier> all() {
        return tiers;
    }

    public static Tier get(int tier) {
        int index = Math.max(1, Math.min(COUNT, tier)) - 1;
        return tiers.get(index);
    }

    public static Purchase purchase() {
        return purchase;
    }

    public static VisitMode visitMode() {
        return visitMode;
    }

    public static synchronized void loadOrCreate(Path directory) {
        try {
            Files.createDirectories(directory);
            Path file = directory.resolve("tiers.json");
            configFile = file;
            if (Files.notExists(file)) {
                Files.writeString(file, pretty(defaults(), defaultPurchase(), VisitMode.TELEPORT), StandardCharsets.UTF_8);
                tiers = defaults();
                purchase = defaultPurchase();
                visitMode = VisitMode.TELEPORT;
                LOGGER.info("Created default tier policy at {}", file);
                return;
            }
            try {
                Policy policy = parsePolicy(Files.readString(file, StandardCharsets.UTF_8));
                tiers = policy.tiers();
                purchase = policy.purchase();
                visitMode = policy.visitMode();
            } catch (RuntimeException invalid) {
                LOGGER.warn("Invalid tier policy {}: {}; using defaults", file, invalid.getMessage());
                tiers = defaults();
                purchase = defaultPurchase();
                visitMode = VisitMode.TELEPORT;
            }
        } catch (IOException error) {
            LOGGER.error("Could not load tier policy from {}", directory, error);
            tiers = defaults();
            purchase = defaultPurchase();
            visitMode = VisitMode.TELEPORT;
        }
    }

    /** Validates, persists and activates a new policy sent by an administrator. */
    public static synchronized String apply(String rawJson) throws IOException {
        Policy parsed = parsePolicy(rawJson);
        List<Tier> oldTiers = tiers;
        Purchase oldPurchase = purchase;
        Path file = configFile;
        if (file == null) throw new IOException("服务器尚未载入档位配置目录");
        Files.createDirectories(file.getParent());
        Files.writeString(file, pretty(parsed.tiers(), parsed.purchase(), parsed.visitMode()), StandardCharsets.UTF_8);
        pricingChanged = !oldTiers.equals(parsed.tiers()) || !oldPurchase.equals(parsed.purchase());
        tiers = parsed.tiers();
        purchase = parsed.purchase();
        visitMode = parsed.visitMode();
        return toJsonString();
    }

    private static boolean pricingChanged;

    /** True when the last {@link #apply} altered prices or the purchase allowance. */
    public static boolean consumePricingChanged() {
        boolean changed = pricingChanged;
        pricingChanged = false;
        return changed;
    }

    public static synchronized String toJsonString() {
        return pretty(tiers, purchase, visitMode);
    }

    /** Canonical pretty JSON used by the settings page before saving. */
    public static String serialize(List<Tier> source, Purchase quota, VisitMode mode) {
        return pretty(source, quota, mode);
    }

    private static String pretty(List<Tier> source, Purchase quota, VisitMode mode) {
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", 3);
        JsonArray array = new JsonArray();
        for (Tier tier : source) {
            JsonObject json = new JsonObject();
            json.addProperty("tier", tier.tier());
            json.addProperty("start_price", tier.startPrice());
            json.addProperty("floor_percent", tier.floorPercent());
            json.addProperty("ceil_percent", tier.ceilPercent());
            array.add(json);
        }
        root.add("tiers", array);
        JsonObject quotaJson = new JsonObject();
        quotaJson.addProperty("daily_grant", quota.dailyGrant());
        quotaJson.addProperty("cap", quota.cap());
        root.add("purchase", quotaJson);
        root.addProperty("visit_mode", mode.id());
        return GSON.toJson(root);
    }

    public static List<Tier> parse(String rawJson) {
        return parsePolicy(rawJson).tiers();
    }

    /**
     * Schema v1 had per-grade allowances; those are ignored on load (the shared allowance starts
     * at its defaults). Schema v2 must carry the complete shared purchase policy.
     */
    public static Policy parsePolicy(String rawJson) {
        JsonObject root;
        try {
            root = JsonParser.parseString(rawJson).getAsJsonObject();
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("配置不是有效的 JSON 对象");
        }
        if (!root.has("tiers") || !root.get("tiers").isJsonArray()) {
            throw new IllegalArgumentException("缺少 tiers 数组");
        }
        JsonArray array = root.getAsJsonArray("tiers");
        List<Tier> result = new ArrayList<>();
        boolean[] seen = new boolean[COUNT + 1];
        for (JsonElement element : array) {
            if (!element.isJsonObject()) throw new IllegalArgumentException("档位条目必须是对象");
            JsonObject json = element.getAsJsonObject();
            int index = strictInt(json, "tier", "档位编号");
            if (index < 1 || index > COUNT) throw new IllegalArgumentException("档位编号必须在 1 到 3 之间");
            if (seen[index]) throw new IllegalArgumentException("档位 " + index + " 重复");
            seen[index] = true;
            long start = strictLong(json, "start_price", "第 " + index + " 档起步价");
            if (start < 1L || start > MAX_PRICE) throw new IllegalArgumentException("第 " + index + " 档起步价必须在 1 到 " + MAX_PRICE + " 之间");
            int floor = strictInt(json, "floor_percent", "第 " + index + " 档跌幅");
            if (floor < 0 || floor > 90) throw new IllegalArgumentException("第 " + index + " 档最大跌幅必须在 0% 到 90% 之间");
            int ceil = strictInt(json, "ceil_percent", "第 " + index + " 档涨幅");
            if (ceil < 0 || ceil > 500) throw new IllegalArgumentException("第 " + index + " 档最大涨幅必须在 0% 到 500% 之间");
            result.add(new Tier(index, start, floor, ceil));
        }
        if (result.size() != COUNT) throw new IllegalArgumentException("必须完整配置 3 个档位");
        result.sort((left, right) -> Integer.compare(left.tier(), right.tier()));
        long version = root.has("schema_version") ? strictLong(root, "schema_version", "配置版本") : 1L;
        Purchase quota = defaultPurchase();
        if (root.has("purchase")) {
            if (!root.get("purchase").isJsonObject()) throw new IllegalArgumentException("总体购买额度必须是对象");
            JsonObject json = root.getAsJsonObject("purchase");
            int grant = strictInt(json, "daily_grant", "每日补充次数");
            if (grant < 0 || grant > 1_000_000) throw new IllegalArgumentException("每日补充次数必须在 0 到 1000000 之间");
            int cap = strictInt(json, "cap", "购买次数上限");
            if (cap < 1 || cap > 1_000_000) throw new IllegalArgumentException("购买次数上限必须在 1 到 1000000 之间");
            quota = new Purchase(grant, cap);
        } else if (version >= 2L) {
            throw new IllegalArgumentException("缺少总体购买额度配置");
        } else if (version < 1L) {
            throw new IllegalArgumentException("不支持的配置版本");
        }
        VisitMode mode = VisitMode.TELEPORT;
        if (root.has("visit_mode")) {
            if (!root.get("visit_mode").isJsonPrimitive() || !root.getAsJsonPrimitive("visit_mode").isString()) {
                throw new IllegalArgumentException("前往方式必须是 teleport 或 coordinates");
            }
            mode = VisitMode.fromId(root.get("visit_mode").getAsString());
        }
        return new Policy(List.copyOf(result), quota, mode);
    }

    private static int strictInt(JsonObject json, String key, String label) {
        long value = strictLong(json, key, label);
        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) throw new IllegalArgumentException(label + "数值过大");
        return (int) value;
    }

    private static long strictLong(JsonObject json, String key, String label) {
        if (!json.has(key) || json.get(key).isJsonNull()) throw new IllegalArgumentException("缺少" + label);
        try {
            String text = json.get(key).getAsString().trim();
            if (!text.matches("-?\\d{1,18}")) throw new NumberFormatException();
            return Long.parseLong(text);
        } catch (RuntimeException error) {
            throw new IllegalArgumentException(label + "必须是整数");
        }
    }
}
