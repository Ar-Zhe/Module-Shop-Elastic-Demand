package cn.autoforged.module_shop_elastic_demand.client;

import cn.autoforged.module_shop_elastic_demand.net.MarketTradeResultPayload;

/** Latest authoritative buy/sell outcome, shown as a centered dialog when it arrives. */
public final class ClientTradeFeedback {
    public record Result(boolean success, boolean sell, String reason, String itemId, int quantity, long total) {
    }

    private static volatile Result result;
    private static volatile long version;

    private ClientTradeFeedback() {
    }

    public static void accept(MarketTradeResultPayload payload) {
        boolean sell = "sell".equals(payload.action());
        result = new Result(payload.success(), sell, payload.reason() == null ? "" : payload.reason(),
                payload.itemId() == null ? "" : payload.itemId(), Math.max(0, payload.quantity()), payload.total());
        version++;
    }

    public static Result result() {
        return result;
    }

    public static long version() {
        return version;
    }

    public static void reset() {
        result = null;
        version++;
    }
}
