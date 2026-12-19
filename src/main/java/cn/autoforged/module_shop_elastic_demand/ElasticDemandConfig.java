package cn.autoforged.module_shop_elastic_demand;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class ElasticDemandConfig {
    public static final ModConfigSpec SPEC;
    public static final ElasticDemandConfig INSTANCE;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        INSTANCE = new ElasticDemandConfig(builder);
        SPEC = builder.build();
    }

    public final ModConfigSpec.IntValue priceUpdateTicks;
    public final ModConfigSpec.IntValue maxTradeQuantity;
    public final ModConfigSpec.DoubleValue moderateStep;
    public final ModConfigSpec.DoubleValue highStep;
    public final ModConfigSpec.DoubleValue extremeStep;
    public final ModConfigSpec.DoubleValue stockPressure;
    public final ModConfigSpec.DoubleValue meanReversion;
    public final ModConfigSpec.IntValue dailyDemandQuota;
    public final ModConfigSpec.DoubleValue dailyStockRecovery;
    public final ModConfigSpec.DoubleValue soldPressure;
    public final ModConfigSpec.DoubleValue tradeRange;
    public final ModConfigSpec.BooleanValue allowVisitorBuy;

    private ElasticDemandConfig(ModConfigSpec.Builder builder) {
        builder.push("market");
        priceUpdateTicks = builder.comment("保留的兼容配置项；个人行情现在按主世界游戏日（每 24000 刻）切换时刷新。")
                .defineInRange("priceUpdateTicks", 24000, 20, 72000);
        maxTradeQuantity = builder.comment("单次购买或出售的数量上限；虚拟持仓总上限由 elastic_demand_items.json 中每项的 player_cap 决定。")
                .defineInRange("maxTradeQuantity", 64, 1, 4096);
        dailyDemandQuota = builder.comment("每个玩家个人行情中每种货组的每日收购额度（件）；0 表示当日不收。")
                .defineInRange("dailyDemandQuota", 128, 0, 1000000);
        dailyStockRecovery = builder.comment("每日开盘前库存向 starting_stock 软恢复的比例。")
                .defineInRange("dailyStockRecovery", 0.25, 0.0, 1.0);
        tradeRange = builder.comment("打开或交易他人协议箱时允许的最大距离（格）。")
                .defineInRange("tradeRange", 6.0, 1.5, 32.0);
        allowVisitorBuy = builder.comment("是否允许访客按箱主的今日价格从他人行情购买；默认关闭，访客只能出售。")
                .define("allowVisitorBuy", false);
        builder.pop();

        builder.push("priceMovement");
        moderateStep = builder.comment("“适中波动”每次更新的随机变化幅度，占物资价格区间的比例。")
                .defineInRange("moderateStep", 0.025, 0.0, 0.5);
        highStep = builder.comment("“较大波动”每次更新的随机变化幅度，占物资价格区间的比例。")
                .defineInRange("highStep", 0.055, 0.0, 0.5);
        extremeStep = builder.comment("“极大波动”每次更新的随机变化幅度，占物资价格区间的比例。")
                .defineInRange("extremeStep", 0.10, 0.0, 0.5);
        stockPressure = builder.comment("库存高于或低于上限一半时产生的供需推力，占价格区间的比例。")
                .defineInRange("stockPressure", 0.06, 0.0, 0.5);
        meanReversion = builder.comment("每次更新时价格向该货组 initial_price 回归的比例；防止随机波动长期偏向单边。")
                .defineInRange("meanReversion", 0.18, 0.0, 1.0);
        soldPressure = builder.comment("昨日被收购数量占每日额度越多、次日价格向下的压力，占价格区间的比例。")
                .defineInRange("soldPressure", 0.04, 0.0, 0.5);
        builder.pop();
    }

    private ElasticDemandConfig() {
        throw new AssertionError();
    }
}
