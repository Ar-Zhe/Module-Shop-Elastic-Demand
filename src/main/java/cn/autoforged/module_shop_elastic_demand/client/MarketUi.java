package cn.autoforged.module_shop_elastic_demand.client;

import cn.autoforged.module_shop_elastic_demand.ElasticDemandConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Renderer-agnostic calculations shared by the Skia page and the vanilla fallback panel. */
final class MarketUi {
    static final int MAX_BARS = 8;

    private MarketUi() {
    }

    /** Largest quantity the player may trade right now for this row and direction. */
    static long tradeLimit(ClientMarketState.Row row, boolean sell) {
        if (row == null || !row.tradeable()) return 0L;
        long limit = 64L;
        try {
            limit = ElasticDemandConfig.INSTANCE.maxTradeQuantity.get();
        } catch (Throwable ignored) {
            // Config may not be loaded yet on very early screens; fall back to the default cap.
        }
        long max;
        if (sell) {
            long byHolding = row.owned();
            long byStock = (long) row.stockCap() - row.stock();
            long byDemand = row.demandRemaining();
            max = Math.min(limit, Math.min(byHolding, Math.min(byStock, byDemand)));
        } else {
            long byStock = row.stock();
            long byCapacity = (long) row.playerCap() - row.owned();
            long byAllowance = row.purchaseCap() > 0 ? row.purchaseRemaining() : Long.MAX_VALUE;
            max = Math.min(limit, Math.min(byStock, Math.min(byCapacity, byAllowance)));
        }
        return Math.max(0L, Math.min(Integer.MAX_VALUE, max));
    }

    static int clampQty(int quantity, int max) {
        if (max <= 0) return 0;
        return Math.max(1, Math.min(max, quantity));
    }

    /** Percentage change of {@code price} relative to the {@code basis}. */
    static double pct(long price, long basis) {
        if (basis <= 0L) return 0.0;
        return (price - basis) * 100.0 / basis;
    }

    /** Direction of the trend: +1 up (red), -1 down (green), 0 flat. */
    static int direction(long price, long basis) {
        return Long.compare(price, basis);
    }

    static int trendColor(long price, long basis) {
        long diff = price - basis;
        if (diff > 0L) return MarketTheme.up();
        if (diff < 0L) return MarketTheme.down();
        return MarketTheme.flat();
    }

    static String number(long value) {
        return Long.toString(value);
    }

    static String fmtSigned(long value) {
        return value > 0L ? "+" + value : Long.toString(value);
    }

    static String fmtPct(double pct) {
        return String.format(Locale.ROOT, "%+.1f%%", pct);
    }

    /** Percentage without sign, e.g. {@code 167.8%}; the triangle carries the direction. */
    static String fmtAbsPct(double pct) {
        return String.format(Locale.ROOT, "%.1f%%", Math.abs(pct));
    }

    static long change(long price, long basis) {
        long diff = price - basis;
        if (((price ^ basis) & (price ^ diff)) < 0L) return price < basis ? Long.MIN_VALUE : Long.MAX_VALUE;
        return diff;
    }

    static long total(long price, long quantity) {
        try {
            return Math.multiplyExact(Math.max(0L, price), Math.max(0L, quantity));
        } catch (ArithmeticException overflow) {
            return Long.MAX_VALUE;
        }
    }

    /** History (most recent last) followed by the current price, trimmed to the bars we can draw. */
    static long[] chartValues(ClientMarketState.Row row) {
        List<Long> values = new ArrayList<>();
        List<Long> history = row.history();
        int from = Math.max(0, history.size() - (MAX_BARS - 1));
        for (int i = from; i < history.size(); i++) {
            Long past = history.get(i);
            if (past != null && past > 0L) values.add(past);
        }
        if (row.price() > 0L) values.add(row.price());
        long[] result = new long[values.size()];
        for (int i = 0; i < result.length; i++) result[i] = values.get(i);
        return result;
    }
}
