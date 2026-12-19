package cn.autoforged.module_shop_elastic_demand.client;

import cn.autoforged.module_shop_elastic_demand.net.MarketVisitNoticePayload;
import net.minecraft.core.BlockPos;

/** Result of pressing "Visit" while the server is in coordinate-only navigation mode. */
public final class ClientVisitNotice {
    public record Notice(boolean ok, String ownerName, String itemId, String dimension, BlockPos pos, String errorKey) {
    }

    private static volatile Notice notice;
    private static volatile long version;

    private ClientVisitNotice() {
    }

    public static void accept(MarketVisitNoticePayload payload) {
        notice = new Notice(payload.ok(), payload.ownerName() == null ? "" : payload.ownerName(),
                payload.itemId() == null ? "" : payload.itemId(), payload.dimension() == null ? "" : payload.dimension(),
                payload.pos(), payload.errorKey() == null ? "" : payload.errorKey());
        version++;
    }

    public static Notice notice() {
        return notice;
    }

    public static long version() {
        return version;
    }

    public static void reset() {
        notice = null;
        version++;
    }
}
