package cn.autoforged.module_shop_elastic_demand.client;

import cn.autoforged.module_shop_elastic_demand.SeedCatalog;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

public final class ClientMarketState {
    public record Row(String itemId, String name, String description, long minPrice, long maxPrice,
                      long price, int stock, int stockCap, int owned, int playerCap,
                      String volatility, boolean tradeable, String icon,
                      long initialPrice, long avgCost, long holdingCost, List<Long> history,
                      int demandRemaining, int demandCap, long yourPrice,
                      int purchaseRemaining, int purchaseCap, int tier) {
    }

    public record PlayerQuote(String playerId, String name, long price, int stock, int stockCap,
                              int demandRemaining, int demandCap, boolean online, boolean canVisit,
                              BlockPos cratePos) {
    }

    public record PlayersResult(String itemId, boolean ok, String error, long ownPrice, long avgCost,
                                int owned, List<PlayerQuote> players) {
    }

    public record Focus(String itemId, boolean sell) {
    }

    private static volatile List<Row> rows = List.of();
    private static volatile String currency = "星币";
    private static volatile long balance;
    private static volatile String message = "";
    private static volatile boolean lastSuccess = true;
    private static volatile long messageUntil;
    private static volatile String marketOwnerId = "";
    private static volatile String marketOwnerName = "";
    private static volatile boolean ownMarket = true;
    private static volatile boolean visitorCanBuy = false;
    private static volatile long marketDay;
    private static volatile int purchaseDailyGrant;
    private static volatile int purchaseRemainingTotal;
    private static volatile int purchaseCapTotal;
    private static volatile BlockPos marketPos = BlockPos.ZERO;
    private static volatile BlockPos pendingPos;
    private static volatile PlayersResult players;
    private static volatile Focus pendingFocus;

    private ClientMarketState() {
    }

    public static void accept(String json, boolean success, String encodedMessage, BlockPos cratePos) {
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            List<Row> parsed = new ArrayList<>();
            for (JsonElement element : root.getAsJsonArray("items")) {
                JsonObject row = element.getAsJsonObject();
                long minPrice = number(row, "min_price");
                long maxPrice = number(row, "max_price");
                long price = number(row, "price");
                int owned = (int) number(row, "owned");
                long initialPrice = row.has("initial_price") ? number(row, "initial_price")
                        : (minPrice > 0 ? minPrice + (maxPrice - minPrice) / 2 : 0L);
                long holdingCost = row.has("holding_cost") ? number(row, "holding_cost")
                        : (owned > 0 ? saturatingMultiply(initialPrice, owned) : 0L);
                long avgCost = row.has("avg_cost") ? number(row, "avg_cost")
                        : (holdingCost > 0 && owned > 0 ? Math.round(holdingCost / (double) owned) : initialPrice);
                List<Long> history = new ArrayList<>();
                if (row.has("history") && row.get("history").isJsonArray()) {
                    for (JsonElement past : row.getAsJsonArray("history")) {
                        try {
                            long value = past.getAsLong();
                            if (value > 0L) history.add(value);
                        } catch (RuntimeException ignored) {
                            // Skip malformed history entries.
                        }
                    }
                }
                int demandRemaining = (int) number(row, "demand_remaining");
                int demandCap = (int) number(row, "demand_cap");
                long yourPrice = row.has("your_price") ? number(row, "your_price") : price;
                int purchaseCap = (int) number(row, "purchase_cap");
                int purchaseRemaining = purchaseCap > 0
                        ? (int) Math.max(0L, Math.min(purchaseCap, number(row, "purchase_remaining")))
                        : Integer.MAX_VALUE / 4;
                int tier = (int) number(row, "tier");
                parsed.add(new Row(row.get("item_id").getAsString(), row.get("name").getAsString(),
                        value(row, "description", ""), minPrice, maxPrice,
                        price, (int) number(row, "stock"), (int) number(row, "stock_cap"),
                        owned, (int) number(row, "player_cap"),
                        value(row, "volatility", "moderate"),
                        row.has("tradeable") && row.get("tradeable").getAsBoolean(), value(row, "icon", ""),
                        initialPrice, avgCost, holdingCost, List.copyOf(history),
                        demandRemaining, demandCap, yourPrice, purchaseRemaining, purchaseCap, tier));
            }
            rows = List.copyOf(parsed);
            currency = value(root, "currency", "星币");
            balance = number(root, "balance");
            marketOwnerId = value(root, "market_owner", "");
            marketOwnerName = value(root, "market_owner_name", "");
            ownMarket = !root.has("own_market") || root.get("own_market").getAsBoolean();
            visitorCanBuy = root.has("visitor_can_buy") && root.get("visitor_can_buy").getAsBoolean();
            marketDay = number(root, "day");
            purchaseDailyGrant = (int) number(root, "purchase_daily_grant");
            purchaseCapTotal = (int) number(root, "purchase_cap");
            purchaseRemainingTotal = purchaseCapTotal > 0
                    ? (int) Math.max(0L, Math.min(purchaseCapTotal, number(root, "purchase_remaining")))
                    : 0;
            marketPos = cratePos == null ? BlockPos.ZERO : cratePos.immutable();
            if (root.has("focus_item") && !root.get("focus_item").isJsonNull()) {
                String focusItem = root.get("focus_item").getAsString();
                if (!focusItem.isBlank()) {
                    pendingFocus = new Focus(focusItem, "sell".equals(value(root, "focus_mode", "")));
                }
            }
        } catch (RuntimeException error) {
            message = Component.translatable("ui.module_shop_elastic_demand.data_error").getString();
            lastSuccess = false;
            messageUntil = System.currentTimeMillis() + 5000L;
            return;
        }
        lastSuccess = success;
        message = decodeMessage(encodedMessage);
        messageUntil = message.isEmpty() ? 0L : System.currentTimeMillis() + 5000L;
    }

    public static List<Row> rows() { return rows; }
    public static String currency() { return currency; }
    public static long balance() { return balance; }
    public static String message() { return System.currentTimeMillis() <= messageUntil ? message : ""; }
    public static boolean lastSuccess() { return lastSuccess; }
    public static String marketOwnerId() { return marketOwnerId; }
    public static String marketOwnerName() { return marketOwnerName; }
    public static boolean ownMarket() { return ownMarket; }
    public static boolean visitorCanBuy() { return visitorCanBuy; }
    public static long marketDay() { return marketDay; }
    public static int purchaseDailyGrant() { return purchaseDailyGrant; }
    public static int purchaseRemaining() { return purchaseRemainingTotal; }
    public static int purchaseCap() { return purchaseCapTotal; }
    public static BlockPos marketPos() { return marketPos; }
    public static boolean canBuyHere() { return ownMarket || visitorCanBuy; }

    /** Set by the bridge just before Module Shop opens; consumed once by the addon page's init sync. */
    public static void setPendingPos(BlockPos pos) {
        pendingPos = pos == null ? null : pos.immutable();
    }

    public static BlockPos consumePendingPos() {
        BlockPos pending = pendingPos;
        pendingPos = null;
        return pending == null ? BlockPos.ZERO : pending;
    }

    public static PlayersResult players() {
        return players;
    }

    public static void clearPlayers() {
        players = null;
    }

    /** Result of the "查看玩家价格" request. */
    public static void acceptPlayers(String itemId, String json) {
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            boolean ok = root.has("ok") && root.get("ok").getAsBoolean();
            if (!ok) {
                players = new PlayersResult(itemId, false, value(root, "error", ""), 0L, 0L, 0, List.of());
                return;
            }
            List<PlayerQuote> parsed = new ArrayList<>();
            if (root.has("players") && root.get("players").isJsonArray()) {
                for (JsonElement element : root.getAsJsonArray("players")) {
                    JsonObject quote = element.getAsJsonObject();
                    BlockPos cratePos = null;
                    if (quote.has("crate_pos") && quote.get("crate_pos").isJsonArray()) {
                        com.google.gson.JsonArray pos = quote.getAsJsonArray("crate_pos");
                        if (pos.size() >= 3) {
                            cratePos = new BlockPos(pos.get(0).getAsInt(), pos.get(1).getAsInt(), pos.get(2).getAsInt());
                        }
                    }
                    parsed.add(new PlayerQuote(value(quote, "player_id", ""), value(quote, "name", "?"),
                            number(quote, "price"), (int) number(quote, "stock"), (int) number(quote, "stock_cap"),
                            (int) number(quote, "demand_remaining"), (int) number(quote, "demand_cap"),
                            quote.has("online") && quote.get("online").getAsBoolean(),
                            cratePos != null && quote.has("can_visit") && quote.get("can_visit").getAsBoolean(),
                            cratePos));
                }
            }
            players = new PlayersResult(itemId, true, "", number(root, "own_price"), number(root, "avg_cost"),
                    (int) number(root, "owned"), List.copyOf(parsed));
        } catch (RuntimeException error) {
            players = new PlayersResult(itemId, false, "ui.module_shop_elastic_demand.data_error", 0L, 0L, 0, List.of());
        }
    }

    public static Focus consumeFocus() {
        Focus focus = pendingFocus;
        pendingFocus = null;
        return focus;
    }

    public static void clearFocus() {
        pendingFocus = null;
    }

    /** Default catalog names follow the client's language; server-edited names remain authoritative. */
    public static String displayName(Row row) {
        net.minecraft.resources.ResourceLocation id = net.minecraft.resources.ResourceLocation.tryParse(row.itemId());
        SeedCatalog.Seed seed = id == null ? null : SeedCatalog.find(id.getPath());
        if (seed == null || !row.name().equals(seed.name())) return row.name();
        String key = "item." + id.getNamespace() + "." + id.getPath();
        String translated = Component.translatable(key).getString();
        return translated.equals(key) ? row.name() : translated;
    }

    public static void reset() {
        rows = List.of();
        balance = 0L;
        message = "";
        lastSuccess = true;
        messageUntil = 0L;
        marketOwnerId = "";
        marketOwnerName = "";
        ownMarket = true;
        visitorCanBuy = false;
        marketDay = 0L;
        purchaseDailyGrant = 0;
        purchaseRemainingTotal = 0;
        purchaseCapTotal = 0;
        marketPos = BlockPos.ZERO;
        pendingPos = null;
        players = null;
        pendingFocus = null;
    }

    private static String decodeMessage(String json) {
        if (json == null || json.isBlank()) return "";
        try {
            JsonObject object = JsonParser.parseString(json).getAsJsonObject();
            String key = value(object, "key", "");
            if (key.isEmpty()) return json;
            List<Object> args = new ArrayList<>();
            if (object.has("args")) for (JsonElement item : object.getAsJsonArray("args")) args.add(item.getAsString());
            return Component.translatable(key, args.toArray()).getString();
        } catch (RuntimeException ignored) {
            return json;
        }
    }

    private static String value(JsonObject object, String key, String fallback) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : fallback;
    }

    private static long number(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsLong() : 0L;
    }

    private static long saturatingMultiply(long price, int count) {
        try {
            return Math.multiplyExact(Math.max(0L, price), (long) count);
        } catch (ArithmeticException overflow) {
            return Long.MAX_VALUE;
        }
    }
}
