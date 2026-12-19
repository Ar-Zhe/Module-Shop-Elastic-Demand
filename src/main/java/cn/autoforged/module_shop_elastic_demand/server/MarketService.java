package cn.autoforged.module_shop_elastic_demand.server;

import cn.autoforged.module_shop.api.ApiResult;
import cn.autoforged.module_shop.api.ModuleShopApi;
import cn.autoforged.module_shop_elastic_demand.ElasticDemandConfig;
import cn.autoforged.module_shop_elastic_demand.SeedCatalog;
import cn.autoforged.module_shop_elastic_demand.block.ElasticMarketCrateBlock;
import cn.autoforged.module_shop_elastic_demand.block.ElasticMarketCrateBlockEntity;
import cn.autoforged.module_shop_elastic_demand.net.MarketActionPayload;
import cn.autoforged.module_shop_elastic_demand.net.MarketConfigPayload;
import cn.autoforged.module_shop_elastic_demand.net.MarketConfigResultPayload;
import cn.autoforged.module_shop_elastic_demand.net.MarketNetwork;
import cn.autoforged.module_shop_elastic_demand.net.MarketPlayersPayload;
import cn.autoforged.module_shop_elastic_demand.net.MarketSnapshotPayload;
import cn.autoforged.module_shop_elastic_demand.net.MarketTradeResultPayload;
import cn.autoforged.module_shop_elastic_demand.net.MarketVisitPayload;
import cn.autoforged.module_shop_elastic_demand.net.MarketVisitNoticePayload;
import com.mojang.authlib.GameProfile;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.Vec3;

/** All market validation and settlement runs on the logical server thread. */
public final class MarketService {
    private static final String PREFIX = "ui.module_shop_elastic_demand.";
    /** The crate position each online player is currently looking at; ZERO means their own market. */
    private static final Map<UUID, BlockPos> VIEWS = new ConcurrentHashMap<>();

    private MarketService() {
    }

    private record MarketContext(UUID owner, String ownerName, BlockPos pos, boolean own, boolean visitorCanBuy) {
    }

    private record Resolution(MarketContext context, String error) {
        static Resolution ok(MarketContext context) {
            return new Resolution(context, null);
        }

        static Resolution error(String key) {
            return new Resolution(null, PREFIX + key);
        }
    }

    public static void resetViews() {
        VIEWS.clear();
    }

    /** Settings-page endpoint. Reading and writing the tier policy both require server operator rights. */
    public static void handleConfig(ServerPlayer player, MarketConfigPayload payload) {
        if (!player.hasPermissions(2)) {
            MarketNetwork.sendConfig(player, new MarketConfigResultPayload(false, "需要服务器管理员权限。", ""));
            return;
        }
        String action = payload.action() == null ? "" : payload.action();
        if ("get".equals(action)) {
            MarketNetwork.sendConfig(player, new MarketConfigResultPayload(true, "", ElasticCatalog.tierConfigJson()));
            return;
        }
        if (!"save".equals(action)) {
            MarketNetwork.sendConfig(player, new MarketConfigResultPayload(false, "未知的配置操作。", ""));
            return;
        }
        try {
            String stored = ElasticCatalog.applyTierConfig(payload.json());
            if (MarketTiers.consumePricingChanged()) {
                MinecraftServer server = player.server;
                ElasticMarketSavedData data = ElasticMarketSavedData.get(server);
                long today = ElasticMarketSavedData.dayOf(server);
                List<MarketDefinition> definitions = ElasticCatalog.all();
                data.reconcile(definitions, today);
                data.rebasePrices(definitions, today);
                publishToAll(server, "");
            }
            MarketNetwork.sendConfig(player, new MarketConfigResultPayload(true, "", stored));
        } catch (IllegalArgumentException invalid) {
            MarketNetwork.sendConfig(player, new MarketConfigResultPayload(false, "配置无效：" + invalid.getMessage(), ""));
        } catch (IOException | RuntimeException error) {
            MarketNetwork.sendConfig(player, new MarketConfigResultPayload(false, "保存配置失败：" + error.getMessage(), ""));
        }
    }

    /** Called when a crate is placed or bound to its owner. */
    public static void onCrateBound(ServerLevel level, BlockPos mainPos, UUID owner, String ownerName) {
        if (level == null || level.isClientSide || mainPos == null || owner == null) return;
        ElasticMarketSavedData data = ElasticMarketSavedData.get(level.getServer());
        data.setCrateLocation(owner, level.dimension().location(), mainPos, ownerName);
    }

    public static void onCrateRemoved(net.minecraft.world.level.Level level, BlockPos mainPos) {
        if (!(level instanceof ServerLevel serverLevel)) return;
        ElasticMarketSavedData.get(serverLevel.getServer())
                .clearCrateLocation(serverLevel.dimension().location(), mainPos);
    }

    public static void onLogin(ServerPlayer player) {
        ElasticMarketSavedData data = ElasticMarketSavedData.get(player.server);
        long today = ElasticMarketSavedData.dayOf(player.server);
        List<MarketDefinition> definitions = prepare(player.server, today, data);
        ElasticMarketSavedData.get(player.server).ensureMarket(player.getUUID(), definitions, today);
        data.rememberPlayerName(player.getUUID(), player.getGameProfile().getName());
        VIEWS.put(player.getUUID(), BlockPos.ZERO);
        sendResolved(player, selfContext(player), data, definitions, today, false, true, "");
    }

    public static void handle(ServerPlayer player, MarketActionPayload payload) {
        MinecraftServer server = player.server;
        ElasticMarketSavedData data = ElasticMarketSavedData.get(server);
        long today = ElasticMarketSavedData.dayOf(server);
        List<MarketDefinition> definitions = prepare(server, today, data);
        data.ensureMarket(player.getUUID(), definitions, today);

        if ("compare".equals(payload.action())) {
            sendComparison(player, payload.itemId(), data, definitions, today);
            return;
        }

        if ("sync".equals(payload.action())) {
            Resolution resolution = resolve(player, payload.cratePos(), data, definitions, today);
            if (resolution.context() == null) {
                VIEWS.put(player.getUUID(), BlockPos.ZERO);
                sendResolved(player, selfContext(player), data, definitions, today, false, false, message(resolution.error()));
                return;
            }
            MarketContext context = resolution.context();
            VIEWS.put(player.getUUID(), context.pos());
            sendResolved(player, context, data, definitions, today, false, true, "");
            return;
        }

        Resolution resolution = resolve(player, payload.cratePos(), data, definitions, today);
        if (resolution.context() == null) {
            VIEWS.put(player.getUUID(), BlockPos.ZERO);
            sendResolved(player, selfContext(player), data, definitions, today, false, false, message(resolution.error()));
            sendTradeFailure(player, payload.action(), payload.itemId(), payload.quantity(), resolution.error());
            return;
        }
        MarketContext context = resolution.context();
        VIEWS.put(player.getUUID(), context.pos());
        if ("buy".equals(payload.action())) {
            buy(player, payload, data, definitions, today, context);
            return;
        }
        if ("sell".equals(payload.action())) {
            sell(player, payload, data, definitions, today, context);
            return;
        }
        sendFail(player, context, data, definitions, today, payload, "invalid_action");
    }

    private static List<MarketDefinition> prepare(MinecraftServer server, long today, ElasticMarketSavedData data) {
        List<MarketDefinition> definitions = ElasticCatalog.all();
        data.reconcile(definitions, today);
        return definitions;
    }

    private static MarketContext selfContext(ServerPlayer player) {
        boolean visitorBuy = ElasticDemandConfig.INSTANCE.allowVisitorBuy.get();
        return new MarketContext(player.getUUID(), player.getGameProfile().getName(), BlockPos.ZERO, true, visitorBuy);
    }

    private static double tradeRange() {
        try {
            return ElasticDemandConfig.INSTANCE.tradeRange.get();
        } catch (RuntimeException | LinkageError ignored) {
            return 6.0;
        }
    }

    private static boolean visitorBuyAllowed() {
        try {
            return ElasticDemandConfig.INSTANCE.allowVisitorBuy.get();
        } catch (RuntimeException | LinkageError ignored) {
            return false;
        }
    }

    /** Resolves the market addressed by a request. ZERO is always the viewer's own personal market. */
    private static Resolution resolve(ServerPlayer viewer, BlockPos requested, ElasticMarketSavedData data,
                                      List<MarketDefinition> definitions, long today) {
        if (requested == null || requested.equals(BlockPos.ZERO)) {
            return Resolution.ok(selfContext(viewer));
        }
        BlockPos pos = requested.immutable();
        BlockState state = viewer.serverLevel().getBlockState(pos);
        if (!(state.getBlock() instanceof ElasticMarketCrateBlock)) return Resolution.error("market_unavailable");
        if (state.getValue(ElasticMarketCrateBlock.PART) == ElasticMarketCrateBlock.CratePart.SECONDARY) {
            pos = pos.relative(ElasticMarketCrateBlock.partnerDirection(state.getValue(ElasticMarketCrateBlock.FACING),
                    ElasticMarketCrateBlock.CratePart.SECONDARY));
            state = viewer.serverLevel().getBlockState(pos);
            if (!(state.getBlock() instanceof ElasticMarketCrateBlock)
                    || state.getValue(ElasticMarketCrateBlock.PART) != ElasticMarketCrateBlock.CratePart.MAIN) {
                return Resolution.error("market_unavailable");
            }
        }
        if (!(viewer.serverLevel().getBlockEntity(pos) instanceof ElasticMarketCrateBlockEntity crate)) {
            return Resolution.error("market_unavailable");
        }
        UUID owner = crate.getOwnerUuid();
        if (owner == null) return Resolution.error("market_unavailable");
        String rawOwnerName = crate.getOwnerName();
        data.ensureMarket(owner, definitions, today);
        // Existing crates become discoverable as soon as anyone opens them once after this update.
        data.setCrateLocation(owner, viewer.serverLevel().dimension().location(), pos, rawOwnerName);
        double range = tradeRange();
        if (viewer.distanceToSqr(Vec3.atCenterOf(pos)) > range * range) return Resolution.error("too_far");
        String ownerName = rawOwnerName;
        if (ownerName == null || ownerName.isBlank()) ownerName = owner.toString().substring(0, 8);
        boolean own = owner.equals(viewer.getUUID());
        return Resolution.ok(new MarketContext(owner, ownerName, pos, own, own || visitorBuyAllowed()));
    }

    private static void buy(ServerPlayer player, MarketActionPayload payload, ElasticMarketSavedData data,
                            List<MarketDefinition> definitions, long today, MarketContext context) {
        if (!context.own() && !context.visitorCanBuy()) {
            sendFail(player, context, data, definitions, today, payload, "visitor_buy_forbidden");
            return;
        }
        MarketDefinition definition = ElasticCatalog.find(payload.itemId());
        if (!validTrade(player, context, definition, payload, data, definitions, today)) return;
        int amount = payload.quantity();
        long price = data.price(context.owner(), definition);
        if (!definition.priceConfigured() || price <= 0L) {
            sendFail(player, context, data, definitions, today, payload, "price_unconfigured");
            return;
        }
        if (payload.expectedPrice() != price) {
            sendFail(player, context, data, definitions, today, payload, "price_changed");
            return;
        }
        if (!data.canTake(context.owner(), definition, amount)) {
            sendFail(player, context, data, definitions, today, payload, "stock_short");
            return;
        }
        if (!data.canAddHolding(player.getUUID(), definition, amount)) {
            sendFail(player, context, data, definitions, today, payload, "holding_full");
            return;
        }
        if (!data.canConsumePurchase(player.getUUID(), amount)) {
            sendFail(player, context, data, definitions, today, payload, "purchase_exhausted");
            return;
        }
        long total;
        try {
            total = Math.multiplyExact(price, amount);
        } catch (ArithmeticException overflow) {
            sendFail(player, context, data, definitions, today, payload, "amount_overflow");
            return;
        }
        ApiResult<Long> charged = ModuleShopApi.economy().take(player.getUUID(), total,
                "弹性需求物资购买：" + definition.name());
        if (!charged.isOk()) {
            sendFail(player, context, data, definitions, today, payload, "not_enough_money");
            return;
        }
        data.addHolding(player.getUUID(), definition, amount, total);
        data.takeStock(context.owner(), definition, amount);
        data.consumePurchase(player.getUUID(), amount);
        publishAfterTrade(player, context, data, definitions, today, payload, "bought", definition.name(), amount, total);
    }

    private static void sell(ServerPlayer player, MarketActionPayload payload, ElasticMarketSavedData data,
                             List<MarketDefinition> definitions, long today, MarketContext context) {
        MarketDefinition definition = ElasticCatalog.find(payload.itemId());
        if (!validTrade(player, context, definition, payload, data, definitions, today)) return;
        int amount = payload.quantity();
        long price = data.price(context.owner(), definition);
        if (!definition.priceConfigured() || price <= 0L) {
            sendFail(player, context, data, definitions, today, payload, "price_unconfigured");
            return;
        }
        if (payload.expectedPrice() != price) {
            sendFail(player, context, data, definitions, today, payload, "price_changed");
            return;
        }
        if (!data.canTakeHolding(player.getUUID(), definition, amount)) {
            sendFail(player, context, data, definitions, today, payload, "not_enough_items");
            return;
        }
        if (!data.canAdd(context.owner(), definition, amount)) {
            sendFail(player, context, data, definitions, today, payload, "stock_full");
            return;
        }
        if (!data.canFulfillDemand(context.owner(), definition, amount)) {
            sendFail(player, context, data, definitions, today, payload, "demand_exhausted");
            return;
        }
        long total;
        try {
            total = Math.multiplyExact(price, amount);
        } catch (ArithmeticException overflow) {
            sendFail(player, context, data, definitions, today, payload, "amount_overflow");
            return;
        }
        ApiResult<Long> paid = ModuleShopApi.economy().add(player.getUUID(), total,
                "弹性需求物资出售：" + definition.name());
        if (!paid.isOk()) {
            sendFail(player, context, data, definitions, today, payload, "payment_failed");
            return;
        }
        data.takeHolding(player.getUUID(), definition, amount);
        data.recordSale(context.owner(), definition, amount);
        publishAfterTrade(player, context, data, definitions, today, payload, "sold", definition.name(), amount, total);
    }

    private static boolean validTrade(ServerPlayer player, MarketContext context, MarketDefinition definition,
                                      MarketActionPayload payload, ElasticMarketSavedData data,
                                      List<MarketDefinition> definitions, long today) {
        if (definition == null) {
            sendFail(player, context, data, definitions, today, payload, "unknown_item");
            return false;
        }
        int amount = payload.quantity();
        if (!definition.priceConfigured() || amount < 1 || amount > ElasticDemandConfig.INSTANCE.maxTradeQuantity.get()) {
            sendFail(player, context, data, definitions, today, payload,
                    !definition.priceConfigured() ? "price_unconfigured" : "invalid_quantity");
            return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ player price comparison / visits

    /** Answers the purchase sheet's "查看玩家价格" request with every other personal market's quote. */
    private static void sendComparison(ServerPlayer viewer, String itemId, ElasticMarketSavedData data,
                                       List<MarketDefinition> definitions, long today) {
        String requested = itemId == null ? "" : itemId;
        MarketDefinition definition = ElasticCatalog.find(requested);
        JsonObject root = new JsonObject();
        if (definition == null) {
            root.addProperty("ok", false);
            root.addProperty("error", PREFIX + "unknown_item");
            root.addProperty("item_id", requested);
            MarketNetwork.sendPlayers(viewer, new MarketPlayersPayload(requested, root.toString()));
            return;
        }
        UUID viewerId = viewer.getUUID();
        data.ensureMarket(viewerId, definitions, today);
        root.addProperty("ok", true);
        root.addProperty("item_id", definition.id().toString());
        root.addProperty("day", today);
        root.addProperty("own_price", data.price(viewerId, definition));
        root.addProperty("avg_cost", data.averageCost(viewerId, definition));
        root.addProperty("owned", data.holding(viewerId, definition));
        int demandCap = ElasticMarketSavedData.demandCap();
        List<JsonObject> others = new ArrayList<>();
        for (UUID owner : data.marketOwners()) {
            if (owner.equals(viewerId)) continue;
            long price = data.price(owner, definition);
            if (price <= 0L) continue;
            JsonObject quote = new JsonObject();
            quote.addProperty("player_id", owner.toString());
            quote.addProperty("name", resolvePlayerName(viewer.server, owner, data));
            quote.addProperty("price", price);
            quote.addProperty("stock", data.stock(owner, definition));
            quote.addProperty("stock_cap", definition.stockCap());
            quote.addProperty("demand_remaining", data.demandRemaining(owner, definition));
            quote.addProperty("demand_cap", demandCap);
            quote.addProperty("online", viewer.server.getPlayerList().getPlayer(owner) != null);
            ElasticMarketSavedData.CrateLocation location = data.crateLocation(owner);
            quote.addProperty("can_visit", location != null);
            if (location != null) {
                JsonArray pos = new JsonArray();
                pos.add(location.pos().getX());
                pos.add(location.pos().getY());
                pos.add(location.pos().getZ());
                quote.add("crate_pos", pos);
            }
            others.add(quote);
        }
        // Highest bid first: the best place to sell is what a trader wants to see at the top.
        others.sort(Comparator.comparingLong((JsonObject quote) -> quote.get("price").getAsLong()).reversed()
                .thenComparing(quote -> quote.get("name").getAsString(), String.CASE_INSENSITIVE_ORDER));
        JsonArray players = new JsonArray();
        for (JsonObject quote : others) players.add(quote);
        root.add("players", players);
        MarketNetwork.sendPlayers(viewer, new MarketPlayersPayload(definition.id().toString(), root.toString()));
    }

    private static String resolvePlayerName(MinecraftServer server, UUID playerId, ElasticMarketSavedData data) {
        ServerPlayer online = server.getPlayerList().getPlayer(playerId);
        if (online != null) {
            String name = online.getGameProfile().getName();
            data.rememberPlayerName(playerId, name);
            return name;
        }
        String known = data.knownPlayerName(playerId);
        if (!known.isBlank()) return known;
        if (server.getProfileCache() != null) {
            String cached = server.getProfileCache().get(playerId).map(GameProfile::getName).orElse("");
            if (!cached.isBlank()) {
                data.rememberPlayerName(playerId, cached);
                return cached;
            }
        }
        return playerId.toString().substring(0, 8);
    }

    /**
     * Handles "Visit" from the price comparison. Depending on the administrator's policy this
     * either walks the visitor to the front of the crate and opens the sell sheet, or only tells
     * the visitor where the owner's primary crate is without moving them.
     */
    public static void handleVisit(ServerPlayer player, MarketVisitPayload payload) {
        MinecraftServer server = player.server;
        ElasticMarketSavedData data = ElasticMarketSavedData.get(server);
        long today = ElasticMarketSavedData.dayOf(server);
        List<MarketDefinition> definitions = prepare(server, today, data);
        data.ensureMarket(player.getUUID(), definitions, today);
        data.rememberPlayerName(player.getUUID(), player.getGameProfile().getName());
        boolean coordinates = MarketTiers.visitMode() == MarketTiers.VisitMode.COORDINATES;
        String requestedItem = payload.itemId() == null ? "" : payload.itemId();
        String targetName = "";
        UUID target;
        try {
            target = UUID.fromString(payload.targetPlayerId());
        } catch (IllegalArgumentException | NullPointerException badId) {
            failVisit(player, data, definitions, today, coordinates, targetName, requestedItem, "market_unavailable");
            return;
        }
        targetName = resolvePlayerName(server, target, data);
        if (target.equals(player.getUUID())) {
            failVisit(player, data, definitions, today, coordinates, targetName, requestedItem, "invalid_action");
            return;
        }
        MarketDefinition definition = ElasticCatalog.find(payload.itemId());
        if (definition == null) {
            failVisit(player, data, definitions, today, coordinates, targetName, requestedItem, "unknown_item");
            return;
        }
        ElasticMarketSavedData.CrateLocation location = data.crateLocation(target);
        if (location == null) {
            failVisit(player, data, definitions, today, coordinates, targetName, requestedItem, "market_unavailable");
            return;
        }
        ServerLevel targetLevel = server.getLevel(ResourceKey.create(Registries.DIMENSION, location.dimension()));
        if (targetLevel == null) {
            failVisit(player, data, definitions, today, coordinates, targetName, requestedItem, "market_unavailable");
            return;
        }
        BlockPos pos = location.pos();
        targetLevel.getChunkAt(pos);
        BlockState state = targetLevel.getBlockState(pos);
        if (!(state.getBlock() instanceof ElasticMarketCrateBlock)
                || state.getValue(ElasticMarketCrateBlock.PART) != ElasticMarketCrateBlock.CratePart.MAIN) {
            data.clearCrateLocation(location.dimension(), pos);
            failVisit(player, data, definitions, today, coordinates, targetName, requestedItem, "market_unavailable");
            return;
        }
        if (!(targetLevel.getBlockEntity(pos) instanceof ElasticMarketCrateBlockEntity crate) || !crate.isOwnedBy(target)) {
            data.clearCrateLocation(location.dimension(), pos);
            failVisit(player, data, definitions, today, coordinates, targetName, requestedItem, "market_unavailable");
            return;
        }
        data.ensureMarket(target, definitions, today);
        long price = data.price(target, definition);
        if (!definition.priceConfigured() || price <= 0L) {
            failVisit(player, data, definitions, today, coordinates, targetName, requestedItem, "price_unconfigured");
            return;
        }
        if (payload.expectedPrice() != price) {
            failVisit(player, data, definitions, today, coordinates, targetName, requestedItem, "price_changed");
            return;
        }
        String ownerName = crate.getOwnerName();
        if (ownerName == null || ownerName.isBlank()) ownerName = targetName;
        if (coordinates) {
            MarketNetwork.sendVisitNotice(player, new MarketVisitNoticePayload(true, ownerName,
                    definition.id().toString(), targetLevel.dimension().location().toString(), pos.asLong(), ""));
            ResourceLocation dimensionId = targetLevel.dimension().location();
            Component dimensionName = Component.literal(dimensionId.toString());
            if ("minecraft".equals(dimensionId.getNamespace())) {
                String dimensionKey = switch (dimensionId.getPath()) {
                    case "overworld" -> "dimension_overworld";
                    case "the_nether" -> "dimension_the_nether";
                    case "the_end" -> "dimension_the_end";
                    default -> null;
                };
                if (dimensionKey != null) dimensionName = Component.translatable(PREFIX + dimensionKey);
            }
            // System messages go only to this player's own chat, never to other players on the server.
            player.sendSystemMessage(Component.translatable(PREFIX + "visit_chat_coords", ownerName,
                    dimensionName, pos.getX(), pos.getY(), pos.getZ()));
            return;
        }
        Vec3 destination = findVisitSpot(targetLevel, pos, state);
        if (destination == null) {
            failCurrent(player, data, definitions, today, "no_safe_spot");
            return;
        }
        player.teleportTo(targetLevel, destination.x, destination.y, destination.z,
                player.getYRot(), player.getXRot());
        player.setDeltaMovement(Vec3.ZERO);
        player.fallDistance = 0.0F;
        onCrateBound(targetLevel, pos, target, crate.getOwnerName());
        MarketContext context = new MarketContext(target, ownerName, pos, false, visitorBuyAllowed());
        VIEWS.put(player.getUUID(), pos);
        sendResolved(player, context, data, definitions, today, true, true, "",
                definition.id().toString(), true);
    }

    private static void failVisit(ServerPlayer player, ElasticMarketSavedData data,
                                  List<MarketDefinition> definitions, long today, boolean coordinates,
                                  String ownerName, String itemId, String key) {
        if (coordinates) {
            MarketNetwork.sendVisitNotice(player, new MarketVisitNoticePayload(false, ownerName, itemId, "", 0L, key));
        } else {
            failCurrent(player, data, definitions, today, key);
        }
    }

    private static void failCurrent(ServerPlayer player, ElasticMarketSavedData data,
                                    List<MarketDefinition> definitions, long today, String key) {
        Resolution resolution = resolve(player, VIEWS.getOrDefault(player.getUUID(), BlockPos.ZERO),
                data, definitions, today);
        MarketContext context = resolution.context();
        if (context == null) {
            VIEWS.put(player.getUUID(), BlockPos.ZERO);
            context = selfContext(player);
        }
        sendResolved(player, context, data, definitions, today, false, false, message(PREFIX + key));
    }

    /**
     * Only the two cells directly in front of the two-block crate are acceptable. When both
     * are clear, stand on the seam between them so the visitor is centred on the crate front;
     * otherwise use whichever front cell is safe. Never land at the side, behind, or on top.
     */
    private static Vec3 findVisitSpot(ServerLevel level, BlockPos main, BlockState state) {
        Direction facing = state.getValue(ElasticMarketCrateBlock.FACING);
        BlockPos secondary = main.relative(ElasticMarketCrateBlock.partnerDirection(facing,
                ElasticMarketCrateBlock.CratePart.MAIN));
        BlockPos mainFront = main.relative(facing);
        BlockPos secondFront = secondary.relative(facing);
        boolean hasSecond = level.getBlockState(secondary).getBlock() instanceof ElasticMarketCrateBlock
                && level.getBlockState(secondary).getValue(ElasticMarketCrateBlock.PART)
                == ElasticMarketCrateBlock.CratePart.SECONDARY;
        boolean mainSafe = standable(level, mainFront);
        boolean secondSafe = hasSecond && standable(level, secondFront);
        if (mainSafe && secondSafe && mainFront.getY() == secondFront.getY()) {
            Direction partner = ElasticMarketCrateBlock.partnerDirection(facing, ElasticMarketCrateBlock.CratePart.MAIN);
            return new Vec3(main.getX() + 0.5 + partner.getStepX() * 0.5 + facing.getStepX(),
                    mainFront.getY(), main.getZ() + 0.5 + partner.getStepZ() * 0.5 + facing.getStepZ());
        }
        if (mainSafe) return new Vec3(mainFront.getX() + 0.5, mainFront.getY(), mainFront.getZ() + 0.5);
        if (secondSafe) return new Vec3(secondFront.getX() + 0.5, secondFront.getY(), secondFront.getZ() + 0.5);
        return null;
    }

    private static boolean passable(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.getCollisionShape(level, pos).isEmpty();
    }

    private static boolean standable(ServerLevel level, BlockPos feet) {
        if (!passable(level, feet) || !passable(level, feet.above())) return false;
        if (!level.getFluidState(feet).isEmpty() || !level.getFluidState(feet.above()).isEmpty()) return false;
        BlockPos below = feet.below();
        return !level.getBlockState(below).getCollisionShape(level, below).isEmpty();
    }

    private static void publishAfterTrade(ServerPlayer player, MarketContext context, ElasticMarketSavedData data,
                                          List<MarketDefinition> definitions, long today, MarketActionPayload request,
                                          String key,
                                          String name, int amount, long total) {
        String text = message(PREFIX + key, amount, name, total, ModuleShopApi.economy().currencyName());
        publishPrepared(player.server, data, definitions, today, "");
        sendResolved(player, context, data, definitions, today, false, true, text);
        MarketNetwork.sendTradeResult(player, new MarketTradeResultPayload(true, "sold".equals(key) ? "sell" : "buy",
                "", request.itemId() == null ? "" : request.itemId(), amount, total));
    }

    private static void sendFail(ServerPlayer player, MarketContext context, ElasticMarketSavedData data,
                                 List<MarketDefinition> definitions, long today, MarketActionPayload request,
                                 String key) {
        sendResolved(player, context, data, definitions, today, false, false, message(PREFIX + key));
        sendTradeFailure(player, request.action(), request.itemId(), request.quantity(), key);
    }

    private static void sendTradeFailure(ServerPlayer player, String action, String itemId, int quantity, String key) {
        if (!"buy".equals(action) && !"sell".equals(action)) return;
        MarketNetwork.sendTradeResult(player, new MarketTradeResultPayload(false, action, key == null ? "" : key,
                itemId == null ? "" : itemId, Math.max(0, quantity), 0L));
    }

    private static void sendResolved(ServerPlayer player, MarketContext context, ElasticMarketSavedData data,
                                     List<MarketDefinition> definitions, long today, boolean openScreen,
                                     boolean success, String message) {
        sendResolved(player, context, data, definitions, today, openScreen, success, message, "", false);
    }

    private static void sendResolved(ServerPlayer player, MarketContext context, ElasticMarketSavedData data,
                                     List<MarketDefinition> definitions, long today, boolean openScreen,
                                     boolean success, String message, String focusItem, boolean focusSell) {
        data.ensureMarket(player.getUUID(), definitions, today);
        MarketNetwork.sendTo(player, new MarketSnapshotPayload(openScreen, success, message == null ? "" : message,
                context.pos(), toJson(player.server, player, context, data, definitions, today, focusItem, focusSell)));
    }

    /** Opens Module Shop on the client, landing on this addon's page with the crate's market context. */
    public static void openShop(ServerPlayer player, BlockPos cratePos) {
        MinecraftServer server = player.server;
        ElasticMarketSavedData data = ElasticMarketSavedData.get(server);
        long today = ElasticMarketSavedData.dayOf(server);
        List<MarketDefinition> definitions = prepare(server, today, data);
        data.ensureMarket(player.getUUID(), definitions, today);
        Resolution resolution = resolve(player, cratePos, data, definitions, today);
        if (resolution.context() == null) {
            VIEWS.put(player.getUUID(), BlockPos.ZERO);
            sendResolved(player, selfContext(player), data, definitions, today, false, false, message(resolution.error()));
            return;
        }
        MarketContext context = resolution.context();
        VIEWS.put(player.getUUID(), context.pos());
        sendResolved(player, context, data, definitions, today, true, true, "");
    }

    public static void sendSnapshot(ServerPlayer player, boolean openScreen, boolean success, String message, BlockPos pos) {
        MinecraftServer server = player.server;
        ElasticMarketSavedData data = ElasticMarketSavedData.get(server);
        long today = ElasticMarketSavedData.dayOf(server);
        List<MarketDefinition> definitions = prepare(server, today, data);
        data.ensureMarket(player.getUUID(), definitions, today);
        Resolution resolution = resolve(player, pos, data, definitions, today);
        if (resolution.context() == null) {
            sendResolved(player, selfContext(player), data, definitions, today, false, false, message(resolution.error()));
            return;
        }
        sendResolved(player, resolution.context(), data, definitions, today, openScreen, success, message);
    }

    public static void publishToAll(MinecraftServer server, String message) {
        ElasticMarketSavedData data = ElasticMarketSavedData.get(server);
        long today = ElasticMarketSavedData.dayOf(server);
        List<MarketDefinition> definitions = prepare(server, today, data);
        publishPrepared(server, data, definitions, today, message);
    }

    private static void publishPrepared(MinecraftServer server, ElasticMarketSavedData data,
                                        List<MarketDefinition> definitions, long today, String message) {
        String notice = message == null ? "" : message;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            data.ensureMarket(player.getUUID(), definitions, today);
            BlockPos view = VIEWS.getOrDefault(player.getUUID(), BlockPos.ZERO);
            Resolution resolution = resolve(player, view, data, definitions, today);
            if (resolution.context() == null) {
                VIEWS.put(player.getUUID(), BlockPos.ZERO);
                sendResolved(player, selfContext(player), data, definitions, today, false, true, notice);
            } else {
                sendResolved(player, resolution.context(), data, definitions, today, false, true, notice);
            }
        }
    }

    private static String toJson(MinecraftServer server, ServerPlayer viewer, MarketContext context,
                                 ElasticMarketSavedData data, List<MarketDefinition> definitions, long today,
                                 String focusItem, boolean focusSell) {
        data.ensureMarket(context.owner(), definitions, today);
        data.ensureMarket(viewer.getUUID(), definitions, today);
        UUID host = context.owner();
        JsonObject root = new JsonObject();
        JsonArray rows = new JsonArray();
        int demandCap = ElasticMarketSavedData.demandCap();
        MarketTiers.Purchase purchasePolicy = MarketTiers.purchase();
        int purchaseRemaining = data.purchaseRemaining(viewer.getUUID());
        for (MarketDefinition definition : definitions) {
            JsonObject row = new JsonObject();
            row.addProperty("item_id", definition.id().toString());
            row.addProperty("name", definition.name());
            row.addProperty("description", definition.description());
            // Pricing bounds stay server-side; players only receive today's actual quote.
            row.addProperty("price", data.price(host, definition));
            row.addProperty("initial_price", data.personalAnchor(host, definition));
            row.addProperty("avg_cost", data.averageCost(viewer.getUUID(), definition));
            row.addProperty("holding_cost", data.costBasis(viewer.getUUID(), definition));
            JsonArray history = new JsonArray();
            for (long past : data.history(host, definition)) history.add(past);
            row.add("history", history);
            row.addProperty("stock", data.stock(host, definition));
            row.addProperty("stock_cap", definition.stockCap());
            row.addProperty("demand_remaining", data.demandRemaining(host, definition));
            row.addProperty("demand_cap", demandCap);
            row.addProperty("purchase_remaining", purchaseRemaining);
            row.addProperty("purchase_cap", purchasePolicy.cap());
            row.addProperty("tier", definition.tier());
            row.addProperty("your_price", data.price(viewer.getUUID(), definition));
            row.addProperty("owned", data.holding(viewer.getUUID(), definition));
            row.addProperty("player_cap", definition.playerStackCap());
            row.addProperty("volatility", definition.volatilityTier());
            row.addProperty("tradeable", definition.priceConfigured());
            SeedCatalog.Seed seed = SeedCatalog.find(definition.id().getPath());
            row.addProperty("icon", seed == null ? "" : seed.iconResource());
            rows.add(row);
        }
        root.add("items", rows);
        root.addProperty("currency", ModuleShopApi.economy().currencyName());
        root.addProperty("balance", ModuleShopApi.economy().balance(viewer.getUUID()));
        root.addProperty("market_owner", host.toString());
        root.addProperty("market_owner_name", context.ownerName());
        root.addProperty("own_market", context.own());
        root.addProperty("visitor_can_buy", context.visitorCanBuy());
        root.addProperty("day", today);
        root.addProperty("demand_cap", demandCap);
        root.addProperty("purchase_remaining", purchaseRemaining);
        root.addProperty("purchase_cap", purchasePolicy.cap());
        root.addProperty("purchase_daily_grant", purchasePolicy.dailyGrant());
        if (focusItem != null && !focusItem.isBlank()) {
            root.addProperty("focus_item", focusItem);
            root.addProperty("focus_mode", focusSell ? "sell" : "buy");
        }
        return root.toString();
    }

    public static String message(String key, Object... args) {
        JsonObject payload = new JsonObject();
        payload.addProperty("key", key);
        JsonArray values = new JsonArray();
        for (Object arg : args) values.add(String.valueOf(arg));
        payload.add("args", values);
        return payload.toString();
    }
}
