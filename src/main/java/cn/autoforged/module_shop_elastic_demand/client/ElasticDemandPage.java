package cn.autoforged.module_shop_elastic_demand.client;

import cn.autoforged.module_shop.api.client.AddonFrame;
import cn.autoforged.module_shop.api.client.AddonPage;
import cn.autoforged.module_shop.api.client.AddonPageHost;
import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop.client.ui.render.Draw;
import cn.autoforged.module_shop.client.ui.render.ItemOverlay;
import cn.autoforged.module_shop.client.ui.render.SkiaFrame;
import cn.autoforged.module_shop.client.ui.render.Text;
import cn.autoforged.module_shop_elastic_demand.net.MarketActionPayload;
import cn.autoforged.module_shop_elastic_demand.net.MarketVisitPayload;
import io.github.humbleui.skija.Canvas;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/**
 * Module Shop's embedded AddonPage. Light catalog layout: owned holdings on top (cost basis and
 * return against today's price), the whole market below (today's price against the suggested
 * initial price). Cards open a buy/sell detail sheet that stays inside this page's own canvas.
 */
public final class ElasticDemandPage implements AddonPage {
    private enum Mode { BUY, SELL }

    private record Hit(float x, float y, float w, float h, String itemId, boolean sell) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private record CompareHit(float x, float y, float w, float h, ClientMarketState.PlayerQuote quote) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private static final float BANNER_H = 34f;
    private static final float TOOLBAR_H = 16f;
    private static final float FOOTER_H = 13f;
    private static final float PAD_X = 8f;
    private static final float GAP_X = 6f;
    private static final float GAP_Y = 6f;
    private static final float MIN_CARD_W = 84f;
    private static final float SECTION_HEADER = 16f;
    private static final float SECTION_GAP = 8f;

    private final List<Hit> hits = new ArrayList<>();
    private float scroll;
    private float maxScroll;
    private float tabX, tabY, tabW, tabH;

    private String detailId;
    private Mode mode = Mode.BUY;
    private int quantity = 1;
    private boolean draggingSlider;

    private float closeCx, closeCy;
    private float segBuyX, segSellX, segY, segW, segH;
    private float minusCx, minusCy, plusCx, plusCy, circleR;
    private float confirmX, confirmY, confirmW, confirmH;
    private float trackX, trackW, trackMax;
    private float barCenterY;
    private float detailPx, detailPy, detailPw, detailPh;
    private String infoId;
    private float infoBtnCx, infoBtnCy, infoBtnR;

    private boolean compareOpen;
    private boolean compareLoading;
    private String compareItemId;
    private float comparePx, comparePy, comparePw, comparePh;
    private float compareCloseCx, compareCloseCy;
    private float compareScroll, compareMaxScroll;
    private final List<CompareHit> compareHits = new ArrayList<>();
    private float compareBtnX, compareBtnY, compareBtnW, compareBtnH;

    private boolean tradePopupOpen;
    private long seenTradeVersion;
    private float tradeOkX, tradeOkY, tradeOkW, tradeOkH;
    private boolean visitNoticeOpen;
    private long seenVisitVersion;
    private float visitOkX, visitOkY, visitOkW, visitOkH;
    private float visitCloseCx, visitCloseCy;

    @Override
    public void init(AddonPageHost host) {
        // A crate-opened page carries the crate position set by the bridge; a page opened from
        // the shop sidebar falls back to the viewer's own personal market.
        resetCompare();
        ClientMarketState.clearPlayers();
        ClientMarketState.clearFocus();
        tradePopupOpen = false;
        visitNoticeOpen = false;
        seenTradeVersion = ClientTradeFeedback.version();
        seenVisitVersion = ClientVisitNotice.version();
        PacketDistributor.sendToServer(new MarketActionPayload("sync", "", 0, 0L, ClientMarketState.consumePendingPos()));
    }

    // ------------------------------------------------------------------ main page

    @Override
    public void render(Canvas canvas, AddonFrame frame) {
        float x = frame.x(), y = frame.y(), w = frame.w(), h = frame.h();
        float mx = frame.mouseX(), my = frame.mouseY();
        hits.clear();
        compareHits.clear();
        List<ClientMarketState.Row> rows = ClientMarketState.rows();
        if (ClientTradeFeedback.version() != seenTradeVersion) {
            seenTradeVersion = ClientTradeFeedback.version();
            if (ClientTradeFeedback.result() != null) {
                tradePopupOpen = true;
                visitNoticeOpen = false;
                infoId = null;
                draggingSlider = false;
            }
        }
        if (ClientVisitNotice.version() != seenVisitVersion) {
            seenVisitVersion = ClientVisitNotice.version();
            if (ClientVisitNotice.notice() != null) {
                visitNoticeOpen = true;
                tradePopupOpen = false;
                infoId = null;
                draggingSlider = false;
            }
        }
        if (!rows.isEmpty()) {
            ClientMarketState.Focus focus = ClientMarketState.consumeFocus();
            if (focus != null && findRow(focus.itemId()) != null) {
                openDetail(focus.itemId(), focus.sell());
            }
        }
        ClientMarketState.Row detail = findRow(detailId);
        if (detail == null && detailId != null) {
            detailId = null;
            draggingSlider = false;
            resetCompare();
        }
        if (infoId != null && (detail == null || findRow(infoId) == null)) infoId = null;
        if (compareOpen) {
            if (compareItemId == null || findRow(compareItemId) == null) {
                resetCompare();
            } else {
                ClientMarketState.PlayersResult result = ClientMarketState.players();
                if (compareLoading && result != null && compareItemId.equals(result.itemId())) compareLoading = false;
            }
        }
        int savedFrame = canvas.save();
        Draw.clip(canvas, x, y, w, h);
        Draw.fill(canvas, x, y, w, h, 0f, MarketTheme.bg());
        drawBanner(canvas, x, y, w);
        drawToolbar(canvas, x, y, w, rows);
        drawFooter(canvas, x, y, w, h, rows);

        float vpTop = y + BANNER_H + TOOLBAR_H;
        float vpBottom = y + h - FOOTER_H;
        float vpH = Math.max(10f, vpBottom - vpTop);
        float contentW = w - PAD_X * 2f;
        int cols = Math.max(1, Math.min(6, (int) ((contentW + GAP_X) / (MIN_CARD_W + GAP_X))));
        float cardW = (contentW - GAP_X * (cols - 1)) / cols;
        float iconSz = Math.max(30f, Math.min(48f, cardW * 0.48f));
        float cardH = iconSz + 38f;

        List<ClientMarketState.Row> owned = new ArrayList<>();
        int ownedUnits = 0;
        for (ClientMarketState.Row row : rows) {
            if (row.owned() > 0) {
                owned.add(row);
                ownedUnits += row.owned();
            }
        }
        int ownedRowCount = (owned.size() + cols - 1) / cols;
        int marketRowCount = (rows.size() + cols - 1) / cols;
        float ownedBlock = SECTION_HEADER + (owned.isEmpty() ? 22f : ownedRowCount * (cardH + GAP_Y) - GAP_Y);
        float marketBlock = SECTION_HEADER + (rows.isEmpty() ? 22f : marketRowCount * (cardH + GAP_Y) - GAP_Y);
        float totalContent = ownedBlock + SECTION_GAP + marketBlock + 6f;
        maxScroll = Math.max(0f, totalContent - vpH);
        scroll = Math.max(0f, Math.min(scroll, maxScroll));

        ItemOverlay overlay = frame.host() != null ? frame.host().items() : null;
        // Item overlays are flushed by the host AFTER this Skija canvas, so any card icon queued
        // here would float above the darkening veil and the detail sheet. While a sheet or info
        // card is open only the sheet's own icon is queued (in drawDetail).
        ItemOverlay cardIcons = detail == null ? overlay : null;
        int savedClip = canvas.save();
        Draw.clip(canvas, x, vpTop, w, vpH);
        if (overlay != null) overlay.pushClip(x, vpTop, w, vpH);

        float cursorY = vpTop - scroll;
        drawSectionHeader(canvas, x + PAD_X, cursorY, contentW, tr("section_owned"),
                tr("section_owned_count", owned.size(), ownedUnits));
        cursorY += SECTION_HEADER;
        if (owned.isEmpty()) {
            boolean visitorRestricted = !ClientMarketState.ownMarket() && !ClientMarketState.canBuyHere();
            drawEmpty(canvas, x + PAD_X, cursorY, contentW, 18f,
                    visitorRestricted ? tr("empty_owned_visitor") : tr("empty_owned"));
            cursorY += 22f;
        } else {
            for (int i = 0; i < owned.size(); i++) {
                ClientMarketState.Row row = owned.get(i);
                float cx = x + PAD_X + (i % cols) * (cardW + GAP_X);
                float cy = cursorY + (i / cols) * (cardH + GAP_Y);
                boolean visible = cy + cardH > vpTop && cy < vpBottom;
                boolean hover = visible && my >= vpTop && my < vpBottom
                        && mx >= cx && mx < cx + cardW && my >= cy && my < cy + cardH;
                if (visible) drawCard(canvas, cardIcons, row, cx, cy, cardW, iconSz, cardH, true, hover);
                if (hover) hits.add(new Hit(cx, cy, cardW, cardH, row.itemId(), true));
            }
            cursorY += ownedRowCount * (cardH + GAP_Y) - GAP_Y;
        }
        cursorY += SECTION_GAP;
        drawSectionHeader(canvas, x + PAD_X, cursorY, contentW, tr("section_market"),
                tr("section_market_count", rows.size()));
        cursorY += SECTION_HEADER;
        if (rows.isEmpty()) {
            drawEmpty(canvas, x + PAD_X, cursorY, contentW, 18f, tr("empty_market"));
        } else {
            for (int i = 0; i < rows.size(); i++) {
                ClientMarketState.Row row = rows.get(i);
                float cx = x + PAD_X + (i % cols) * (cardW + GAP_X);
                float cy = cursorY + (i / cols) * (cardH + GAP_Y);
                boolean visible = cy + cardH > vpTop && cy < vpBottom;
                boolean hover = visible && my >= vpTop && my < vpBottom
                        && mx >= cx && mx < cx + cardW && my >= cy && my < cy + cardH;
                if (visible) drawCard(canvas, cardIcons, row, cx, cy, cardW, iconSz, cardH, false, hover);
                if (hover) hits.add(new Hit(cx, cy, cardW, cardH, row.itemId(), false));
            }
        }

        if (overlay != null) overlay.popClip();
        canvas.restoreToCount(savedClip);

        if (detail != null && compareOpen) {
            drawCompare(canvas, x, y, w, h, mx, my, detail);
        } else if (detail != null) {
            drawDetail(canvas, frame, detail, x, y, w, h, mx, my);
        }
        // Hovering cargo no longer opens anything: the info card is painted on the item-overlay
        // layer only while an info button click has set infoId, so it sits above the detail sheet.
        if (overlay != null && detail != null && !compareOpen && !tradePopupOpen && !visitNoticeOpen && infoId != null) {
            final ClientMarketState.Row info = findRow(infoId);
            if (info != null) {
                final int cardMouseX = Math.round(mx), cardMouseY = Math.round(my);
                overlay.addCustom(x, y, w, h, (graphics, font) -> {
                    CargoInfoCard.Rect rect = infoCardRect();
                    CargoInfoCard.render(graphics, font, info, rect, cardMouseX, cardMouseY);
                });
            }
        }
        if (tradePopupOpen && ClientTradeFeedback.result() != null) {
            drawTradePopup(canvas, x, y, w, h, mx, my, ClientTradeFeedback.result());
        } else if (visitNoticeOpen && ClientVisitNotice.notice() != null) {
            drawVisitNotice(canvas, x, y, w, h, mx, my, ClientVisitNotice.notice());
        }
        canvas.restoreToCount(savedFrame);
    }

    private void drawBanner(Canvas canvas, float x, float y, float w) {
        float bh = BANNER_H;
        Draw.gradientH(canvas, x, y, w, bh, 0f, MarketTheme.bannerFrom(), MarketTheme.bannerTo());
        Draw.fill(canvas, x + w * 0.58f, y, w * 0.09f, bh, 0f, 0x14FFFFFF);
        Draw.fill(canvas, x + w * 0.70f, y, w * 0.035f, bh, 0f, 0x22FFFFFF);
        Draw.fill(canvas, x + w * 0.76f, y, w * 0.16f, bh, 0f, 0x10FFFFFF);
        Draw.fill(canvas, x, y + bh - 1f, w, 1f, 0f, 0x22000000);

        String tabLabel = tr("tab");
        float tabHeight = 23f;
        float tabWidth = Math.min(w * 0.52f, Math.max(84f, Text.width(tabLabel, ShopTheme.bold(), 8.5f) + 32f));
        float tY = y + bh - tabHeight;
        float tX = x + 7f;
        Draw.fill(canvas, tX, tY, tabWidth, tabHeight, 5f, MarketTheme.card());
        Draw.fill(canvas, tX, tY + tabHeight - 6f, tabWidth, 6f, 0f, MarketTheme.card());
        float ix = tX + 6f, iy = tY + (tabHeight - 12f) / 2f;
        Draw.fill(canvas, ix, iy, 12f, 12f, 3f, MarketTheme.dark());
        Draw.fill(canvas, ix + 3.2f, iy + 3f, 2f, 6f, 0f, MarketTheme.accent2());
        Draw.fill(canvas, ix + 6.8f, iy + 3f, 2f, 6f, 0f, MarketTheme.onDark());
        Text.drawLine(canvas, tabLabel, ShopTheme.bold(), 8.5f, MarketTheme.text(), ix + 16f,
                tY + tabHeight / 2f - 0.2f, tabWidth - 22f, Text.Align.LEFT);
        this.tabX = tX;
        this.tabY = tY;
        this.tabW = tabWidth;
        this.tabH = tabHeight;

        String balance = tr("balance", ClientMarketState.balance(), ClientMarketState.currency());
        float bw = Text.width(balance, ShopTheme.bold(), 7f) + 18f;
        float pillH = 18f;
        float bx = x + w - 8f - bw;
        float by = y + (bh - pillH) / 2f;
        Draw.fill(canvas, bx, by, bw, pillH, 9f, 0xB3202B34);
        Text.drawLine(canvas, balance, ShopTheme.bold(), 7f, MarketTheme.onDark(), bx + 9f,
                by + pillH / 2f - 0.2f, bw - 14f, Text.Align.LEFT);
    }

    private void drawToolbar(Canvas canvas, float x, float y, float w, List<ClientMarketState.Row> rows) {
        float top = y + BANNER_H;
        float cy = top + 8.5f;
        boolean ownMarket = ClientMarketState.ownMarket();
        Draw.fill(canvas, x + PAD_X + 1f, cy - 3.5f, 7f, 7f, 1.5f, MarketTheme.accentDeep());
        int kinds = 0;
        long units = 0;
        for (ClientMarketState.Row row : rows) {
            if (row.owned() > 0) {
                kinds++;
                units += row.owned();
            }
        }
        String summary = kinds > 0 ? tr("summary_owned", kinds, units) : "";
        float summaryW = summary.isEmpty() ? 0f : Text.width(summary, ShopTheme.bold(), 6.4f);
        String ownerName = ClientMarketState.marketOwnerName();
        if (ownerName == null || ownerName.isBlank()) ownerName = "?";
        String title = ownMarket ? tr("toolbar_title") : tr("visitor_title", ownerName);
        float leftStart = x + PAD_X + 12f;
        float rightEnd = x + w - PAD_X - summaryW - (summary.isEmpty() ? 0f : 8f);
        int allowance = ClientMarketState.purchaseRemaining();
        int allowanceCap = ClientMarketState.purchaseCap();
        int dailyGrant = ClientMarketState.purchaseDailyGrant();
        boolean showAllowance = allowanceCap > 0;
        String allowanceText = allowance + "/" + allowanceCap;
        float quotaMinW = 24.5f + Text.width(allowanceText, ShopTheme.bold(), 6.4f);
        float titleRoom = rightEnd - leftStart;
        float titleMax = Math.max(24f, titleRoom - (showAllowance && titleRoom > quotaMinW + 48f ? quotaMinW + 8f : 0f));
        float titleW = Math.min(Text.width(title, ShopTheme.bold(), 7f), titleMax);
        Text.drawLine(canvas, title, ShopTheme.bold(), 7f, ownMarket ? MarketTheme.text() : MarketTheme.accentDeep(),
                leftStart, cy, titleMax, Text.Align.LEFT);
        if (showAllowance) {
            drawAllowance(canvas, leftStart + titleW + 9f, rightEnd, cy, allowance, allowanceCap, dailyGrant);
        }
        if (!summary.isEmpty()) {
            Text.drawLine(canvas, summary, ShopTheme.bold(), 6.4f, MarketTheme.accentDeep(),
                    x + w - PAD_X - summaryW - 1f, cy, summaryW + 2f, Text.Align.LEFT);
        }
        Draw.fill(canvas, x + PAD_X, top + TOOLBAR_H - 0.8f, w - PAD_X * 2f, 0.8f, 0f, MarketTheme.divider());
    }

    /**
     * Personal purchase allowance for ALL goods: remaining/cap, a yellow refill countdown and an
     * overflow warning when the next grant would be clipped by the cap. Unused text is the old
     * "updates every game day" caption that used to sit beside the market title.
     */
    private void drawAllowance(Canvas canvas, float startX, float limitX, float cy,
                               int remaining, int cap, int dailyGrant) {
        float cursor = startX;
        String count = remaining + "/" + cap;
        float countW = Text.width(count, ShopTheme.bold(), 6.4f);
        float chipW = 24.5f + countW;
        if (cursor + chipW > limitX + 0.5f) return;
        Draw.fill(canvas, cursor, cy - 6.5f, chipW, 13f, 6.5f, MarketTheme.dark());
        drawTicketGlyph(canvas, cursor + 7.5f, cy, MarketTheme.onDark());
        Text.drawLine(canvas, count, ShopTheme.bold(), 6.4f,
                remaining > 0 ? MarketTheme.onDark() : 0xFFFFB7AE, cursor + 17f, cy - 0.1f, countW + 2f, Text.Align.LEFT);
        cursor += chipW + 5f;

        if (dailyGrant > 0) {
            String refill = tr("purchase_refill_in", hoursUntilRefill()) + " +" + dailyGrant;
            float refillW = Text.width(refill, ShopTheme.bold(), 6.2f);
            float timerW = 22.8f + refillW;
            if (cursor + timerW <= limitX + 0.5f) {
                Draw.fill(canvas, cursor, cy - 6.5f, timerW, 13f, 6.5f, MarketTheme.yellow());
                drawClockGlyph(canvas, cursor + 9.6f, cy, MarketTheme.onYellow(), MarketTheme.yellow());
                Text.drawLine(canvas, refill, ShopTheme.bold(), 6.2f, MarketTheme.onYellow(),
                        cursor + 16f, cy - 0.1f, refillW + 2f, Text.Align.LEFT);
                cursor += timerW + 6f;
            }
        }

        boolean overflowing = dailyGrant > 0 && (long) remaining + dailyGrant > cap;
        if (overflowing) {
            String warning = tr("purchase_overflow_warning");
            float warningW = Text.width(warning, ShopTheme.bold(), 6.2f);
            if (cursor + 8.2f + warningW <= limitX + 0.5f) {
                drawWarningGlyph(canvas, cursor + 3.2f, cy, 0xFFD9792B);
                Text.drawLine(canvas, warning, ShopTheme.bold(), 6.2f, 0xFFC86520,
                        cursor + 8.2f, cy - 0.1f, warningW + 2f, Text.Align.LEFT);
            }
        }
    }

    private static long hoursUntilRefill() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) return 0L;
        long todayTicks = Math.floorMod(minecraft.level.getDayTime(), 24000L);
        long left = 24000L - todayTicks;
        return Math.max(1L, left / 1000L);
    }

    private static void drawTicketGlyph(Canvas canvas, float x, float cy, int color) {
        Draw.fill(canvas, x, cy - 3.1f, 7f, 6.2f, 1.5f, color);
        Draw.fill(canvas, x + 4.55f, cy - 1.05f, 1.25f, 2.1f, 0.5f, MarketTheme.dark());
        Draw.fill(canvas, x + 1.45f, cy - 1.55f, 1.9f, 0.9f, 0.45f, MarketTheme.dark());
        Draw.fill(canvas, x + 1.45f, cy + 0.55f, 1.9f, 0.9f, 0.45f, MarketTheme.dark());
    }

    private static void drawClockGlyph(Canvas canvas, float cx, float cy, int color, int background) {
        float r = 3.35f;
        Draw.fill(canvas, cx - r, cy - r, r * 2f, r * 2f, r, color);
        float inner = r - 0.95f;
        Draw.fill(canvas, cx - inner, cy - inner, inner * 2f, inner * 2f, inner, background);
        Draw.fill(canvas, cx - 0.46f, cy - 2.05f, 0.92f, 2.45f, 0.46f, color);
        Draw.fill(canvas, cx - 0.1f, cy - 0.46f, 1.95f, 0.92f, 0.46f, color);
    }

    private static void drawWarningGlyph(Canvas canvas, float cx, float cy, int color) {
        Draw.fill(canvas, cx - 0.5f, cy - 2.25f, 1f, 2.75f, 0.5f, color);
        Draw.fill(canvas, cx - 0.55f, cy + 1.2f, 1.1f, 1.1f, 0.55f, color);
    }

    private void drawFooter(Canvas canvas, float x, float y, float w, float h, List<ClientMarketState.Row> rows) {
        String status = ClientMarketState.message();
        String text;
        int color;
        if (!status.isEmpty()) {
            text = status;
            color = ClientMarketState.lastSuccess() ? MarketTheme.green() : MarketTheme.red();
        } else if (rows.isEmpty()) {
            text = tr("loading");
            color = MarketTheme.muted();
        } else {
            if (ClientMarketState.ownMarket()) {
                text = tr("footer_hint");
            } else {
                text = ClientMarketState.canBuyHere() ? tr("visitor_footer_hint_buy") : tr("visitor_footer_hint");
            }
            color = MarketTheme.muted();
        }
        Text.drawLine(canvas, text, ShopTheme.regular(), 6.4f, color, x + PAD_X + 1f, y + h - 7f,
                w - PAD_X * 2f - 2f, Text.Align.LEFT);
    }

    private void drawSectionHeader(Canvas canvas, float sx, float top, float width, String title, String summary) {
        float cy = top + 8f;
        Draw.fill(canvas, sx + 1f, cy - 3f, 6f, 6f, 1.2f, MarketTheme.dark());
        Draw.fill(canvas, sx + 2.6f, cy - 1.4f, 2.8f, 2.8f, 0.6f, MarketTheme.yellow());
        Text.drawLine(canvas, title, ShopTheme.bold(), 7.4f, MarketTheme.text(), sx + 11f, cy, width - 84f, Text.Align.LEFT);
        if (summary != null && !summary.isEmpty()) {
            float sw = Text.width(summary, ShopTheme.regular(), 6.2f);
            Text.drawLine(canvas, summary, ShopTheme.regular(), 6.2f, MarketTheme.muted(),
                    sx + width - sw - 1f, cy, sw + 2f, Text.Align.LEFT);
        }
    }

    private void drawEmpty(Canvas canvas, float ex, float ey, float ew, float eh, String message) {
        Draw.fill(canvas, ex, ey, ew, eh, 4f, 0xFFF8FAF8);
        Draw.stroke(canvas, ex, ey, ew, eh, 4f, 0.7f, MarketTheme.borderDim());
        float tw = Text.width(message, ShopTheme.regular(), 6.4f);
        Text.drawLine(canvas, message, ShopTheme.regular(), 6.4f, MarketTheme.muted(),
                ex + Math.max(2f, (ew - tw) / 2f), ey + eh / 2f, tw + 2f, Text.Align.LEFT);
    }

    private void drawCard(Canvas canvas, ItemOverlay overlay, ClientMarketState.Row row, float cx, float cy,
                          float cw, float iconSz, float cardH, boolean sellCard, boolean hover) {
        Draw.fill(canvas, cx, cy, cw, cardH, 4f, hover ? MarketTheme.cardHover() : MarketTheme.card());
        float ix = cx + (cw - iconSz) / 2f;
        float iy = cy + 4f;
        if (overlay != null) {
            final int bx = Math.round(ix), by = Math.round(iy), bs = Math.round(iconSz);
            final String icon = row.icon();
            overlay.addCustom(ix, iy, iconSz, iconSz,
                    (graphics, font) -> CargoIconRenderer.blit(graphics, icon, bx, by, bs));
        }
        // Owned cards compare the host's price with my cost basis. Market cards compare the host's
        // price with my own quote while visiting (so a positive spread means "sell here"), and with
        // the host's own suggested line in my own market.
        boolean visiting = !ClientMarketState.ownMarket();
        long marketBasis = visiting && row.yourPrice() > 0L ? row.yourPrice() : row.initialPrice();
        long basis = sellCard ? (row.avgCost() > 0 ? row.avgCost() : row.initialPrice()) : marketBasis;
        long price = row.price();
        boolean comparable = row.tradeable() && basis > 0 && price > 0;
        int dir = comparable ? MarketUi.direction(price, basis) : 0;
        int trendColor = comparable ? MarketUi.trendColor(price, basis) : MarketTheme.flat();
        float pillY = cy + iconSz;
        float pillH = 11f;
        String pctText = comparable ? MarketUi.fmtAbsPct(MarketUi.pct(price, basis)) : "—";
        float tri = dir == 0 ? 0f : 5.2f;
        float pctW = Text.width(pctText, ShopTheme.bold(), 6f);
        float badgeW = pctW + tri + 9f;
        if (sellCard) {
            String ownedText = tr("owned_pill", row.owned());
            float leftW = Text.width(ownedText, ShopTheme.bold(), 6f) + 9f;
            if (leftW + badgeW + 4f > cw) {
                leftW = Text.width(ownedText, ShopTheme.bold(), 6f) + 5f;
                badgeW = pctW + tri + 5f;
            }
            float leftX = cx + 3f;
            Draw.fill(canvas, leftX, pillY, leftW, pillH, 5.5f, MarketTheme.dark());
            Text.drawLine(canvas, ownedText, ShopTheme.bold(), 6f, MarketTheme.onDark(), leftX,
                    pillY + pillH / 2f - 0.2f, leftW, Text.Align.CENTER);
            float rightX = cx + cw - 3f - badgeW;
            Draw.fill(canvas, rightX, pillY, badgeW, pillH, 5.5f, MarketTheme.dark());
            drawBadgeContent(canvas, rightX, badgeW, pillY, pillH, tri, pctText, pctW, dir, trendColor);
        } else {
            float bx = cx + (cw - badgeW) / 2f;
            Draw.fill(canvas, bx, pillY, badgeW, pillH, 5.5f, MarketTheme.dark());
            drawBadgeContent(canvas, bx, badgeW, pillY, pillH, tri, pctText, pctW, dir, trendColor);
        }
        float priceCenterY = cy + iconSz + 18f;
        if (!row.tradeable()) {
            String pending = tr("no_price");
            float pw = Text.width(pending, ShopTheme.regular(), 6.4f);
            Text.drawLine(canvas, pending, ShopTheme.regular(), 6.4f, MarketTheme.muted(),
                    cx + Math.max(2f, (cw - pw) / 2f), priceCenterY, pw + 2f, Text.Align.LEFT);
        } else {
            long shown = sellCard ? (row.avgCost() > 0 ? row.avgCost() : row.initialPrice()) : price;
            if (shown <= 0L) shown = price;
            String priceText = MarketUi.number(shown);
            float tw = Text.width(priceText, ShopTheme.bold(), 8.6f);
            float coinD = 7.4f;
            float totalW = coinD + 3f + tw;
            float startX = cx + Math.max(2f, (cw - totalW) / 2f);
            drawCoin(canvas, startX + coinD / 2f, priceCenterY, coinD / 2f, MarketTheme.accentDeep(), MarketTheme.card());
            Text.drawLine(canvas, priceText, ShopTheme.bold(), 8.6f, 0xFF15202B, startX + coinD + 3f,
                    priceCenterY - 0.2f, tw + 2.5f, Text.Align.LEFT);
        }
        float nameH = 14f;
        float nameY = cy + cardH - nameH;
        int barColor = hover ? 0xFF2E3B45 : MarketTheme.nameBar();
        Draw.fill(canvas, cx, nameY, cw, nameH, 4f, barColor);
        Draw.fill(canvas, cx, nameY, cw, 4f, 0f, barColor);
        Text.drawLine(canvas, ClientMarketState.displayName(row), ShopTheme.bold(), 6.4f, MarketTheme.onDark(),
                cx + 3f, nameY + nameH / 2f - 0.2f, cw - 6f, Text.Align.CENTER);
        Draw.stroke(canvas, cx, cy, cw, cardH, 4f, hover ? 1.2f : 0.7f,
                hover ? MarketTheme.accentDeep() : MarketTheme.borderDim());
    }

    private void drawBadgeContent(Canvas canvas, float bx, float badgeW, float pillY, float pillH, float tri,
                                  String pctText, float pctW, int dir, int color) {
        float innerW = tri + pctW;
        float start = bx + Math.max(2f, (badgeW - innerW) / 2f);
        if (dir != 0) drawTriangle(canvas, start + tri / 2f, pillY + pillH / 2f, 2.7f, dir, color);
        Text.drawLine(canvas, pctText, ShopTheme.bold(), 6f, MarketTheme.onDark(), start + tri,
                pillY + pillH / 2f - 0.2f, pctW + 2f, Text.Align.LEFT);
    }

    // ------------------------------------------------------------------ detail sheet

    private void drawDetail(Canvas canvas, AddonFrame frame, ClientMarketState.Row row, float fx, float fy,
                            float fw, float fh, float mx, float my) {
        ItemOverlay overlay = frame.host() != null ? frame.host().items() : null;
        Draw.fill(canvas, fx, fy, fw, fh, 0f, MarketTheme.overlay());
        float pw = Math.max(220f, Math.min(fw - 14f, 360f));
        float ph = Math.max(150f, Math.min(fh - 10f, 220f));
        float px = fx + (fw - pw) / 2f;
        float py = fy + (fh - ph) / 2f;
        this.detailPx = px;
        this.detailPy = py;
        this.detailPw = pw;
        this.detailPh = ph;
        Draw.shadow(canvas, px, py + 1f, pw, ph, 6f, 10f, 3f, 0x66000000);
        Draw.fill(canvas, px, py, pw, ph, 6f, MarketTheme.detailBg());
        Draw.stroke(canvas, px, py, pw, ph, 6f, 1f, 0xFFFFFFFF);

        float pad = 9f;
        boolean sell = mode == Mode.SELL;
        boolean buyAllowed = ClientMarketState.canBuyHere();
        float headCy = py + 12.5f;
        Draw.fill(canvas, px + pad, headCy - 4.5f, 9f, 9f, 2f, MarketTheme.accentDeep());
        Draw.line(canvas, px + pad + 2.4f, headCy - 2f, px + pad + 2.4f, headCy + 2f, 1.1f, 0xFFFFFFFF);
        Draw.line(canvas, px + pad + 5.2f, headCy - 2f, px + pad + 5.2f, headCy + 2f, 1.1f, 0xFFFFFFFF);
        String title = sell ? tr("detail_sell") : tr("detail_buy");
        Text.drawLine(canvas, title, ShopTheme.bold(), 8.4f, MarketTheme.text(), px + pad + 13f, headCy,
                pw - pad * 2f - 34f, Text.Align.LEFT);
        closeCx = px + pw - 13f;
        closeCy = headCy;
        boolean closeHover = Math.abs(mx - closeCx) <= 7f && Math.abs(my - closeCy) <= 7f;
        if (closeHover) Draw.fill(canvas, closeCx - 7f, closeCy - 7f, 14f, 14f, 7f, 0x14000000);
        Draw.cross(canvas, closeCx, closeCy, 2.8f, 1.25f, closeHover ? MarketTheme.text() : MarketTheme.text2());
        float headBottom = py + 19f;
        Draw.fill(canvas, px + pad, headBottom, pw - pad * 2f, 1f, 0f, MarketTheme.divider());

        float barH = 23f;
        float barY = py + ph - 7f - barH;
        float barX = px + 7f;
        float barW = pw - 14f;
        float barRight = barX + barW;
        float bodyTop = headBottom + 5f;
        float bodyBottom = barY - 4f;
        float bodyH = bodyBottom - bodyTop;

        // left column
        float lw = Math.min(96f, pw * 0.34f);
        float lx = px + pad;
        float lcx = lx + lw / 2f;
        float circleD = Math.max(36f, Math.min(66f, Math.min(lw, bodyH - 30f)));
        float circleTop = bodyTop + 1f;
        float ccy = circleTop + circleD / 2f;
        Draw.fill(canvas, lcx - circleD / 2f, circleTop, circleD, circleD, circleD / 2f, MarketTheme.ring());
        Draw.stroke(canvas, lcx - circleD / 2f, circleTop, circleD, circleD, circleD / 2f, 0.8f, MarketTheme.ringStroke());
        float innerD = circleD - 8f;
        Draw.fill(canvas, lcx - innerD / 2f, ccy - innerD / 2f, innerD, innerD, innerD / 2f, MarketTheme.ringInner());
        float iconD = circleD - 12f;
        if (overlay != null) {
            final int ix0 = Math.round(lcx - iconD / 2f), iy0 = Math.round(ccy - iconD / 2f), isz = Math.round(iconD);
            final String icon = row.icon();
            overlay.addCustom(lcx - iconD / 2f, ccy - iconD / 2f, iconD, iconD,
                    (graphics, font) -> CargoIconRenderer.blit(graphics, icon, ix0, iy0, isz));
        }
        // Circular "i" button riding the upper-right of the icon ring.
        float btnR = Math.max(6f, circleD * 0.125f);
        this.infoBtnCx = lcx + circleD * 0.40f;
        this.infoBtnCy = ccy - circleD * 0.31f;
        this.infoBtnR = btnR;
        boolean infoHover = infoId == null && Math.hypot(mx - infoBtnCx, my - infoBtnCy) <= btnR + 2f;
        if (overlay != null) {
            final float bx = infoBtnCx, by = infoBtnCy, br = btnR;
            final boolean bh = infoHover;
            overlay.addCustom(bx - br - 2f, by - br - 2f, br * 2f + 4f, br * 2f + 4f,
                    (graphics, font) -> drawInfoButton(graphics, bx, by, br, bh));
        } else {
            int face = infoHover ? MarketTheme.accentSoft() : 0xFFFFFFFF;
            int rim = infoHover ? MarketTheme.accentDeep() : 0xFFC3D0C9;
            Draw.fill(canvas, infoBtnCx - btnR - 1.1f, infoBtnCy - btnR - 1.1f, (btnR + 1.1f) * 2f,
                    (btnR + 1.1f) * 2f, btnR + 1.1f, rim);
            Draw.fill(canvas, infoBtnCx - btnR, infoBtnCy - btnR, btnR * 2f, btnR * 2f, btnR, face);
            int glyph = infoHover ? MarketTheme.accentDeep() : 0xFF0E6E66;
            float dotR = Math.max(1.15f, btnR * 0.17f);
            Draw.fill(canvas, infoBtnCx - dotR, infoBtnCy - btnR * 0.46f - dotR, dotR * 2f, dotR * 2f, dotR, glyph);
            float stemW = Math.max(1.8f, btnR * 0.34f);
            Draw.fill(canvas, infoBtnCx - stemW / 2f, infoBtnCy - btnR * 0.08f, stemW, btnR * 0.80f, stemW / 2f, glyph);
        }
        float pillY = circleTop + circleD + 4f;
        drawPillCentered(canvas, lcx, pillY, tr("owned_pill", row.owned()), 6.2f);
        if (sell) {
            long avgShown = row.avgCost() > 0 ? row.avgCost() : row.initialPrice();
            drawPillCentered(canvas, lcx, pillY + 14f, tr("avg_cost_pill", MarketUi.number(avgShown)), 6.2f);
        } else {
            drawPillCentered(canvas, lcx, pillY + 14f, tr("stock_pill", row.stock(), row.stockCap()), 6.2f);
            // Purchase allowance: earned every day up to the tier cap, spent only by buying.
            if (row.purchaseCap() > 0 && pillY + 39f <= bodyBottom + 0.5f) {
                drawPillCentered(canvas, lcx, pillY + 28f, tr("purchase_pill", row.purchaseRemaining(), row.purchaseCap()), 6.2f);
            }
        }

        // right column
        float rx = px + pad + lw + 8f;
        float rw = px + pw - pad - rx;
        float ry = bodyTop;
        // The player-price button lives at the bottom-right of both the purchase and sale sheets.
        this.compareBtnW = 0f;
        this.compareBtnH = 0f;
        float cbW = Math.max(58f, Text.width(tr("compare_button"), ShopTheme.bold(), 6.4f) + 20f);
        float cbH = 15f;
        this.compareBtnX = rx + rw - cbW;
        this.compareBtnY = bodyBottom - cbH + 1f;
        this.compareBtnW = cbW;
        this.compareBtnH = cbH;
        float segTotal = 64f, segH = 12f;
        float segX = rx + rw - segTotal;
        float segYv = ry - 0.5f;
        float half = segTotal / 2f;
        this.segBuyX = segX;
        this.segSellX = segX + half;
        this.segY = segYv;
        this.segW = half;
        this.segH = segH;
        Draw.fill(canvas, segX, segYv, segTotal, segH, segH / 2f, MarketTheme.dark());
        float selX = sell ? segX + half : segX;
        Draw.fill(canvas, selX + 1f, segYv + 1f, half - 1.5f, segH - 2f, (segH - 2f) / 2f, MarketTheme.card());
        int buyModeColor = sell ? (buyAllowed ? 0xFFE8EEEC : 0xFF77828A) : MarketTheme.text();
        Text.drawLine(canvas, tr("mode_buy"), ShopTheme.bold(), 6.2f, buyModeColor,
                segX, segYv + segH / 2f - 0.2f, half, Text.Align.CENTER);
        Text.drawLine(canvas, tr("mode_sell"), ShopTheme.bold(), 6.2f, sell ? MarketTheme.text() : 0xFFE8EEEC,
                segX + half, segYv + segH / 2f - 0.2f, half, Text.Align.CENTER);

        String name = ClientMarketState.displayName(row);
        Text.drawLine(canvas, name, ShopTheme.bold(), 8.2f, MarketTheme.text(), rx, ry + 6f,
                rw - segTotal - 4f, Text.Align.LEFT);
        Text.drawLine(canvas, tr("subtitle_short"), ShopTheme.regular(), 6.2f, MarketTheme.muted(), rx, ry + 15.2f,
                rw - 2f, Text.Align.LEFT);

        String stockText = tr("stock_pill", row.stock(), row.stockCap());
        float sbW = Text.width(stockText, ShopTheme.bold(), 6.2f) + 10f;
        Draw.fill(canvas, rx, ry + 23f, sbW, 11f, 5.5f, MarketTheme.dark());
        Text.drawLine(canvas, stockText, ShopTheme.bold(), 6.2f, MarketTheme.onDark(), rx, ry + 28.3f, sbW, Text.Align.CENTER);
        String quotaText = tr("demand_pill", row.demandRemaining(), row.demandCap());
        float qbW = Text.width(quotaText, ShopTheme.bold(), 6.2f) + 10f;
        float qbX = rx + sbW + 4f;
        if (qbX + qbW <= px + pw - pad + 0.5f) {
            Draw.fill(canvas, qbX, ry + 23f, qbW, 11f, 5.5f,
                    row.demandRemaining() > 0 ? MarketTheme.accentDeep() : 0xFF5B6772);
            Text.drawLine(canvas, quotaText, ShopTheme.bold(), 6.2f, MarketTheme.onDark(), qbX, ry + 28.3f, qbW, Text.Align.CENTER);
        }

        Text.drawLine(canvas, tr("today_price", ClientMarketState.currency()), ShopTheme.regular(), 6.1f,
                MarketTheme.text2(), rx, ry + 40f, rw, Text.Align.LEFT);
        long price = row.price();
        boolean tradeable = row.tradeable() && price > 0L;
        float bigY = ry + 52f;
        if (tradeable) {
            Text.drawLine(canvas, MarketUi.number(price), ShopTheme.bold(), 12.2f, 0xFF13202C, rx, bigY, rw, Text.Align.LEFT);
        } else {
            Text.drawLine(canvas, tr("no_price"), ShopTheme.bold(), 8.2f, MarketTheme.muted(), rx, bigY, rw, Text.Align.LEFT);
        }
        boolean visiting = !ClientMarketState.ownMarket();
        boolean hasOwnQuote = visiting && row.yourPrice() > 0L;
        long basis;
        String compareLabel;
        if (sell) {
            basis = row.avgCost() > 0 ? row.avgCost() : row.initialPrice();
            compareLabel = tr("vs_cost");
        } else if (hasOwnQuote) {
            basis = row.yourPrice();
            compareLabel = tr("vs_your_price");
        } else {
            basis = row.initialPrice();
            compareLabel = tr("vs_initial");
        }
        drawTrendLine(canvas, rx, ry + 64f, rw, compareLabel, price, basis, tradeable);

        // The trend chart always reads against the same reference as the comparison line:
        // cost basis for goods taken out of the market, the suggested line for the market itself.
        String chartCaption;
        if (sell && row.avgCost() > 0L) {
            chartCaption = tr("chart_line_cost");
        } else if (!sell && hasOwnQuote) {
            chartCaption = tr("chart_line_your_price");
        } else {
            chartCaption = tr("chart_line_suggest");
        }
        Text.drawLine(canvas, tr("price_chart"), ShopTheme.regular(), 6.1f, MarketTheme.text2(), rx, ry + 73f,
                rw * 0.45f, Text.Align.LEFT);
        float chartTop = ry + 78f;
        float chartBottom = Math.min(bodyBottom - 13f, compareBtnY - 2f);
        drawChart(canvas, rx, chartTop, rw, chartBottom - chartTop, MarketUi.chartValues(row), basis, chartCaption,
                tradeable);

        float infoCy = compareBtnY + compareBtnH / 2f - 0.2f;
        float infoW = Math.max(20f, rw - compareBtnW - 7f);
        if (sell) {
            int owned = row.owned();
            long avg = row.avgCost() > 0 ? row.avgCost() : row.initialPrice();
            String label = tr("pnl_now") + " ";
            float labelW = Text.width(label, ShopTheme.regular(), 6.1f);
            Text.drawLine(canvas, label, ShopTheme.regular(), 6.1f, MarketTheme.text2(), rx, infoCy, labelW + 2f, Text.Align.LEFT);
            if (owned <= 0 || avg <= 0 || !tradeable) {
                Text.drawLine(canvas, tr("no_position"), ShopTheme.regular(), 6.1f, MarketTheme.muted(), rx + labelW,
                        infoCy, rw - labelW, Text.Align.LEFT);
            } else {
                long pnl = MarketUi.total(MarketUi.change(price, avg), owned);
                int color = price > avg ? MarketTheme.up() : price < avg ? MarketTheme.down() : MarketTheme.flat();
                String val = MarketUi.fmtSigned(pnl) + " (" + MarketUi.fmtPct(MarketUi.pct(price, avg)) + ")";
                Text.drawLine(canvas, val, ShopTheme.bold(), 6.1f, color, rx + labelW, infoCy, infoW - labelW, Text.Align.LEFT);
            }
        } else if (visiting && !buyAllowed) {
            Text.drawLine(canvas, tr("visitor_sell_only"), ShopTheme.regular(), 6.1f, MarketTheme.accentDeep(),
                    rx, infoCy, infoW, Text.Align.LEFT);
        } else if (hasOwnQuote) {
            String label = tr("your_today_price") + " ";
            float labelW = Text.width(label, ShopTheme.regular(), 6.1f);
            Text.drawLine(canvas, label, ShopTheme.regular(), 6.1f, MarketTheme.text2(), rx, infoCy, labelW + 2f, Text.Align.LEFT);
            String v = MarketUi.number(row.yourPrice());
            Text.drawLine(canvas, v, ShopTheme.bold(), 6.1f, MarketTheme.accentDeep(), rx + labelW, infoCy,
                    Math.max(6f, infoW - labelW), Text.Align.LEFT);
        } else {
            String label = tr("suggest_line") + " ";
            float labelW = Text.width(label, ShopTheme.regular(), 6.1f);
            Text.drawLine(canvas, label, ShopTheme.regular(), 6.1f, MarketTheme.text2(), rx, infoCy, labelW + 2f, Text.Align.LEFT);
            String v = MarketUi.number(row.initialPrice());
            float vW = Text.width(v, ShopTheme.bold(), 6.1f);
            Text.drawLine(canvas, v, ShopTheme.bold(), 6.1f, MarketTheme.accentDeep(), rx + labelW, infoCy,
                    Math.max(6f, infoW - labelW), Text.Align.LEFT);
            String tier = row.volatility() == null ? "moderate" : row.volatility();
            String rest = tr("vol_suffix", tr("volatility_" + tier));
            float restW = Text.width(rest, ShopTheme.regular(), 6.1f);
            if (labelW + vW + restW + 2f < infoW) {
                Text.drawLine(canvas, rest, ShopTheme.regular(), 6.1f, MarketTheme.muted(), rx + labelW + vW + 1f,
                        infoCy, restW + 2f, Text.Align.LEFT);
            }
        }

        boolean compareHover = inside(mx, my, compareBtnX, compareBtnY, compareBtnW, compareBtnH);
        Draw.fill(canvas, compareBtnX, compareBtnY, compareBtnW, compareBtnH, compareBtnH / 2f,
                compareHover ? MarketTheme.accentDeep() : MarketTheme.dark());
        Text.drawLine(canvas, tr("compare_button"), ShopTheme.bold(), 6.4f, MarketTheme.onDark(),
                compareBtnX, compareBtnY + compareBtnH / 2f - 0.2f, compareBtnW, Text.Align.CENTER);

        // bottom action bar
        Draw.fill(canvas, barX, barY, barW, barH, barH / 2f, MarketTheme.dark());
        float cy = barY + barH / 2f;
        this.barCenterY = cy;
        int maxQ = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, MarketUi.tradeLimit(row, sell)));
        int q = MarketUi.clampQty(quantity, maxQ);
        quantity = q;
        float xb = barX + 8f;
        String qtyLabel = sell ? tr("qty_sell") : tr("qty_buy");
        float wLabel = Text.width(qtyLabel, ShopTheme.regular(), 6.2f);
        Text.drawLine(canvas, qtyLabel, ShopTheme.regular(), 6.2f, 0xFFDDE4E4, xb, cy - 0.2f, wLabel + 2f, Text.Align.LEFT);
        xb += wLabel + 2.5f;
        String qtyStr = Integer.toString(q);
        float wQty = Text.width(qtyStr, ShopTheme.bold(), 7.6f);
        Text.drawLine(canvas, qtyStr, ShopTheme.bold(), 7.6f, MarketTheme.yellow(), xb, cy - 0.2f, wQty + 2.5f, Text.Align.LEFT);
        xb += wQty + 4f;
        float r = 6.2f;
        this.circleR = r;
        this.minusCx = xb + r;
        this.minusCy = cy;
        boolean controls = maxQ > 0;
        drawCircleButton(canvas, minusCx, cy, r, controls, true);

        float btnW = 46f, btnH = 17f;
        float btnX = barRight - 5f - btnW, btnY = cy - btnH / 2f;
        boolean canConfirm = controls && q >= 1 && tradeable;
        this.confirmX = btnX;
        this.confirmY = btnY;
        this.confirmW = btnW;
        this.confirmH = btnH;
        Draw.fill(canvas, btnX, btnY, btnW, btnH, btnH / 2f, canConfirm ? MarketTheme.yellow() : 0xFF5B6772);
        String btnLabel = sell ? tr("confirm_sell") : tr("confirm_buy");
        float lblW = Text.width(btnLabel, ShopTheme.bold(), 6.8f);
        float totalBtn = lblW + 3f + 7f;
        float btnTextX = btnX + (btnW - totalBtn) / 2f;
        int btnFg = canConfirm ? MarketTheme.onYellow() : 0xFFD0D6D8;
        Text.drawLine(canvas, btnLabel, ShopTheme.bold(), 6.8f, btnFg, btnTextX, cy - 0.2f, lblW + 2f, Text.Align.LEFT);
        drawCheck(canvas, btnTextX + lblW + 3f + 3.2f, cy, 2.9f, btnFg);

        long totalAmount = controls ? MarketUi.total(price, q) : 0L;
        String amtStr = Long.toString(totalAmount);
        float wAmt = Text.width(amtStr, ShopTheme.bold(), 7.6f);
        float amtX = btnX - 6f - wAmt;
        float coinR = 3.1f;
        float coinCx = amtX - 3f - coinR;
        drawCoin(canvas, coinCx, cy, coinR, MarketTheme.yellow(), MarketTheme.dark());
        Text.drawLine(canvas, amtStr, ShopTheme.bold(), 7.6f, MarketTheme.yellow(), amtX, cy - 0.2f, wAmt + 2.5f, Text.Align.LEFT);
        String totalLabel = barW < 236f ? tr("total_short") : (sell ? tr("total_gain") : tr("total_pay"));
        float wTotLabel = Text.width(totalLabel, ShopTheme.regular(), 5.9f);
        float labX = amtX - 3f - coinR * 2f - 2f - wTotLabel;
        Text.drawLine(canvas, totalLabel, ShopTheme.regular(), 5.9f, 0xFFC9D3D6, labX, cy - 0.2f, wTotLabel + 2f, Text.Align.LEFT);
        float dividerX = labX - 5f;
        Draw.fill(canvas, dividerX, barY + 6.5f, 0.8f, barH - 13f, 0f, 0x33FFFFFF);
        this.plusCx = dividerX - 6f - r;
        this.plusCy = cy;
        drawCircleButton(canvas, plusCx, cy, r, controls, false);
        String maxStr = controls ? Integer.toString(maxQ) : "0";
        float wMax = Text.width(maxStr, ShopTheme.regular(), 6.0f);
        float maxX = plusCx - r - 3.5f - wMax;
        Text.drawLine(canvas, maxStr, ShopTheme.regular(), 6.0f, 0xFFB8C4C8, maxX, cy - 0.2f, wMax + 2f, Text.Align.LEFT);
        float trackStart = minusCx + r + 4f;
        float trackEnd = maxX - 4.5f;
        float trackWidth = Math.max(8f, trackEnd - trackStart);
        this.trackX = trackStart;
        this.trackW = trackWidth;
        this.trackMax = maxQ;
        Draw.fill(canvas, trackStart, cy - 1.2f, trackWidth, 2.4f, 1.2f, controls ? MarketTheme.sliderTrack() : 0xFF3A4753);
        if (controls) {
            float frac = maxQ <= 1 ? 1f : (q - 1) / (float) (maxQ - 1);
            float knobCx = trackStart + trackWidth * frac;
            float fillW = Math.max(2.4f, knobCx - trackStart);
            Draw.fill(canvas, trackStart, cy - 1.2f, fillW, 2.4f, 1.2f, MarketTheme.accent2());
            Draw.fill(canvas, knobCx - 4.2f, cy - 4.2f, 8.4f, 8.4f, 4.2f, 0xFFFFFFFF);
            Draw.stroke(canvas, knobCx - 4.2f, cy - 4.2f, 8.4f, 8.4f, 4.2f, 0.8f, 0xFFB9C4C0);
        }
    }

    // ------------------------------------------------------------------ player price comparison

    private void drawCompare(Canvas canvas, float fx, float fy, float fw, float fh, float mx, float my,
                             ClientMarketState.Row row) {
        Draw.fill(canvas, fx, fy, fw, fh, 0f, MarketTheme.overlay());
        float pw = Math.max(230f, Math.min(fw - 14f, 360f));
        float ph = Math.max(150f, Math.min(fh - 10f, 220f));
        float px = fx + (fw - pw) / 2f;
        float py = fy + (fh - ph) / 2f;
        this.comparePx = px;
        this.comparePy = py;
        this.comparePw = pw;
        this.comparePh = ph;
        Draw.shadow(canvas, px, py + 1f, pw, ph, 6f, 10f, 3f, 0x66000000);
        Draw.fill(canvas, px, py, pw, ph, 6f, MarketTheme.detailBg());
        Draw.stroke(canvas, px, py, pw, ph, 6f, 1f, 0xFFFFFFFF);

        float pad = 9f;
        float headCy = py + 12.5f;
        Draw.fill(canvas, px + pad, headCy - 4.5f, 9f, 9f, 2f, MarketTheme.accentDeep());
        Draw.line(canvas, px + pad + 2.4f, headCy - 2f, px + pad + 2.4f, headCy + 2f, 1.1f, 0xFFFFFFFF);
        Draw.line(canvas, px + pad + 5.2f, headCy - 2f, px + pad + 5.2f, headCy + 2f, 1.1f, 0xFFFFFFFF);
        Text.drawLine(canvas, tr("players_title"), ShopTheme.bold(), 8.4f, MarketTheme.text(), px + pad + 13f,
                headCy, pw - pad * 2f - 34f, Text.Align.LEFT);
        this.compareCloseCx = px + pw - 13f;
        this.compareCloseCy = headCy;
        boolean closeHover = Math.abs(mx - compareCloseCx) <= 7f && Math.abs(my - compareCloseCy) <= 7f;
        if (closeHover) Draw.fill(canvas, compareCloseCx - 7f, compareCloseCy - 7f, 14f, 14f, 7f, 0x14000000);
        Draw.cross(canvas, compareCloseCx, compareCloseCy, 2.8f, 1.25f,
                closeHover ? MarketTheme.text() : MarketTheme.text2());
        float headBottom = py + 19f;
        Draw.fill(canvas, px + pad, headBottom, pw - pad * 2f, 1f, 0f, MarketTheme.divider());

        float innerX = px + pad;
        float innerW = pw - pad * 2f;
        ClientMarketState.PlayersResult result = ClientMarketState.players();
        boolean loading = compareLoading || result == null || !compareItemId.equals(result.itemId());
        boolean ok = !loading && result.ok();

        float subCy = py + 28.5f;
        String itemName = ClientMarketState.displayName(row);
        if (ok) {
            String label = tr("compare_my_price");
            String val = MarketUi.number(result.ownPrice());
            float vw = Text.width(val, ShopTheme.bold(), 7.2f);
            float lw = Text.width(label, ShopTheme.regular(), 6.0f);
            Text.drawLine(canvas, val, ShopTheme.bold(), 7.2f, MarketTheme.accentDeep(),
                    innerX + innerW - vw - 1f, subCy, vw + 2f, Text.Align.LEFT);
            Text.drawLine(canvas, label, ShopTheme.regular(), 6.0f, MarketTheme.text2(),
                    innerX + innerW - vw - lw - 5f, subCy, lw + 2f, Text.Align.LEFT);
            float nameW = Math.max(20f, innerW - vw - lw - 12f);
            Text.drawLine(canvas, itemName, ShopTheme.bold(), 7.8f, MarketTheme.text(), innerX, subCy, nameW, Text.Align.LEFT);
        } else {
            Text.drawLine(canvas, itemName, ShopTheme.bold(), 7.8f, MarketTheme.text(), innerX, subCy, innerW, Text.Align.LEFT);
        }
        float subBottom = py + 36f;
        Draw.fill(canvas, innerX, subBottom, innerW, 0.8f, 0f, MarketTheme.borderDim());

        float listTop = py + 50f;
        float listBottom = py + ph - 21f;
        float listH = Math.max(10f, listBottom - listTop);
        if (loading) {
            String text = tr("compare_loading");
            float tw = Text.width(text, ShopTheme.regular(), 6.8f);
            Text.drawLine(canvas, text, ShopTheme.regular(), 6.8f, MarketTheme.muted(),
                    px + (pw - tw) / 2f, listTop + listH / 2f, tw + 4f, Text.Align.LEFT);
        } else if (!result.ok()) {
            String key = result.error();
            String text = key == null || key.isBlank() ? tr("data_error") : Component.translatable(key).getString();
            float tw = Math.min(Text.width(text, ShopTheme.regular(), 6.8f), innerW - 4f);
            Text.drawLine(canvas, text, ShopTheme.regular(), 6.8f, MarketTheme.red(),
                    px + (pw - tw) / 2f, listTop + listH / 2f, innerW - 2f, Text.Align.LEFT);
        } else if (result.players().isEmpty()) {
            float midY = listTop + listH / 2f;
            String line1 = tr("compare_empty");
            float w1 = Text.width(line1, ShopTheme.bold(), 7.4f);
            Text.drawLine(canvas, line1, ShopTheme.bold(), 7.4f, MarketTheme.text(),
                    px + (pw - w1) / 2f, midY - 6f, innerW - 2f, Text.Align.LEFT);
            String line2 = tr("compare_empty_hint");
            float w2 = Math.min(Text.width(line2, ShopTheme.regular(), 6.1f), innerW - 4f);
            Text.drawLine(canvas, line2, ShopTheme.regular(), 6.1f, MarketTheme.muted(),
                    px + (pw - w2) / 2f, midY + 6f, innerW - 2f, Text.Align.LEFT);
        } else {
            float hdrY = py + 43.5f;
            Text.drawLine(canvas, tr("compare_col_player"), ShopTheme.regular(), 5.8f, MarketTheme.muted(),
                    innerX + 26f, hdrY, innerW * 0.4f, Text.Align.LEFT);
            String rightHdr = tr("compare_col_price");
            float rhw = Text.width(rightHdr, ShopTheme.regular(), 5.8f);
            Text.drawLine(canvas, rightHdr, ShopTheme.regular(), 5.8f, MarketTheme.muted(),
                    innerX + innerW - 44f - rhw, hdrY, rhw + 2f, Text.Align.LEFT);

            float rowH = 26f, gap = 3f;
            List<ClientMarketState.PlayerQuote> quotes = result.players();
            float contentH = quotes.size() * rowH + (quotes.size() - 1) * gap;
            compareMaxScroll = Math.max(0f, contentH - listH);
            compareScroll = Math.max(0f, Math.min(compareScroll, compareMaxScroll));
            float rowW = innerW - 6f;
            int saved = canvas.save();
            Draw.clip(canvas, innerX, listTop, innerW, listH);
            float yy = listTop - compareScroll;
            for (ClientMarketState.PlayerQuote quote : quotes) {
                boolean visible = yy + rowH > listTop && yy < listBottom;
                if (visible) {
                    boolean enabled = isVisitEnabled(quote);
                    boolean hover = mx >= innerX && mx < innerX + rowW && my >= yy && my < yy + rowH
                            && my >= listTop && my < listBottom;
                    drawCompareRow(canvas, quote, result, innerX, yy, rowW, rowH, hover && enabled);
                    if (hover && enabled) compareHits.add(new CompareHit(innerX, yy, rowW, rowH, quote));
                }
                yy += rowH + gap;
            }
            canvas.restoreToCount(saved);
            if (compareMaxScroll > 0f && contentH > listH) {
                float trackX = px + pw - 7f;
                float trackW = 2.2f;
                Draw.fill(canvas, trackX, listTop + 1f, trackW, listH - 2f, 1.1f, MarketTheme.borderDim());
                float thumbH = Math.max(14f, listH * listH / contentH);
                float thumbY = listTop + 1f + (listH - 2f - thumbH) * (compareScroll / compareMaxScroll);
                Draw.fill(canvas, trackX, thumbY, trackW, thumbH, 1.1f, MarketTheme.accentDeep());
            }
        }
        String hint = tr("compare_hint");
        Text.drawLine(canvas, hint, ShopTheme.regular(), 6.0f, MarketTheme.muted(), innerX, py + ph - 10f,
                innerW, Text.Align.LEFT);
    }

    private static boolean isVisitEnabled(ClientMarketState.PlayerQuote quote) {
        return quote != null && quote.canVisit() && quote.cratePos() != null
                && quote.price() > 0L && quote.demandRemaining() > 0;
    }

    private void drawCompareRow(Canvas canvas, ClientMarketState.PlayerQuote quote,
                                ClientMarketState.PlayersResult result, float x, float y, float w, float h,
                                boolean hover) {
        boolean enabled = isVisitEnabled(quote);
        Draw.fill(canvas, x, y, w, h, 4f, hover ? MarketTheme.cardHover() : 0xFFFAFCFA);
        Draw.stroke(canvas, x, y, w, h, 4f, hover ? 1.1f : 0.65f,
                hover ? MarketTheme.accentDeep() : MarketTheme.borderDim());
        float cy = y + h / 2f;
        float avatarD = 17f;
        float ax = x + 5f;
        float acx = ax + avatarD / 2f;
        Draw.fill(canvas, ax, cy - avatarD / 2f, avatarD, avatarD, avatarD / 2f,
                enabled ? MarketTheme.accentSoft() : 0xFFE9EDEA);
        String name = quote.name() == null || quote.name().isBlank() ? "?" : quote.name();
        String initial = name.substring(0, 1).toUpperCase(Locale.ROOT);
        Text.drawLine(canvas, initial, ShopTheme.bold(), 7.2f, enabled ? MarketTheme.accentDeep() : MarketTheme.muted(),
                ax, cy - 0.2f, avatarD, Text.Align.CENTER);

        float line1 = y + 8.6f, line2 = y + 18.0f;
        float nameX = ax + avatarD + 6f;
        float btnW = 38f, btnH = 17f;
        float btnX = x + w - 6f - btnW, btnY = cy - btnH / 2f;
        float priceRight = btnX - 8f;
        String priceText = MarketUi.number(quote.price());
        float wPrice = Text.width(priceText, ShopTheme.bold(), 8.6f);
        float pctW;
        String pctText;
        int dir = 0;
        boolean hasCompare = result.ownPrice() > 0L;
        if (hasCompare) {
            dir = MarketUi.direction(quote.price(), result.ownPrice());
            pctText = MarketUi.fmtPct(MarketUi.pct(quote.price(), result.ownPrice()));
            pctW = Text.width(pctText, ShopTheme.bold(), 6.0f) + (dir == 0 ? 0f : 6.0f);
        } else {
            pctText = "—";
            pctW = Text.width(pctText, ShopTheme.regular(), 6.0f);
        }
        float coinD = 7f;
        float priceW = coinD + 3f + wPrice;
        float rightMin = priceRight - Math.max(priceW, pctW);
        float nameMax = Math.max(16f, rightMin - nameX - 5f);
        Text.drawLine(canvas, name, ShopTheme.bold(), 7.3f, MarketTheme.text(), nameX, line1, nameMax, Text.Align.LEFT);
        String sub;
        int subColor;
        if (!quote.canVisit() || quote.cratePos() == null) {
            sub = tr("compare_no_crate");
            subColor = MarketTheme.muted();
        } else if (quote.demandRemaining() <= 0) {
            sub = tr("compare_demand_empty");
            subColor = MarketTheme.red();
        } else {
            sub = (quote.online() ? tr("compare_online") : tr("compare_offline")) + " · "
                    + tr("compare_quota", quote.demandRemaining());
            subColor = quote.online() ? MarketTheme.accentDeep() : MarketTheme.text2();
        }
        Text.drawLine(canvas, sub, ShopTheme.regular(), 5.8f, subColor, nameX, line2, nameMax, Text.Align.LEFT);

        float coinR = coinD / 2f;
        float startX = priceRight - priceW;
        drawCoin(canvas, startX + coinR, line1, coinR, enabled ? MarketTheme.accentDeep() : MarketTheme.muted(),
                hover ? MarketTheme.cardHover() : 0xFFFAFCFA);
        Text.drawLine(canvas, priceText, ShopTheme.bold(), 8.6f, enabled ? 0xFF15202B : MarketTheme.text2(),
                startX + coinD + 3f, line1 - 0.15f, wPrice + 3f, Text.Align.LEFT);
        if (hasCompare) {
            int color = MarketUi.trendColor(quote.price(), result.ownPrice());
            float tx = priceRight - pctW;
            if (dir != 0) drawTriangle(canvas, tx + 2.2f, line2, 2.2f, dir, color);
            Text.drawLine(canvas, pctText, ShopTheme.bold(), 6.0f, color, tx + (dir == 0 ? 0f : 6.0f),
                    line2 - 0.1f, pctW + 2f, Text.Align.LEFT);
        } else {
            Text.drawLine(canvas, pctText, ShopTheme.regular(), 6.0f, MarketTheme.muted(),
                    priceRight - pctW, line2 - 0.1f, pctW + 2f, Text.Align.LEFT);
        }

        Draw.fill(canvas, btnX, btnY, btnW, btnH, btnH / 2f,
                enabled ? (hover ? MarketTheme.accentDeep() : MarketTheme.dark()) : 0xFFE3E8E4);
        Text.drawLine(canvas, tr("compare_go"), ShopTheme.bold(), 6.4f,
                enabled ? MarketTheme.onDark() : 0xFF98A39D, btnX, cy - 0.2f, btnW, Text.Align.CENTER);
    }

    /** Small centered acknowledgement after the server settles a buy or sell attempt. */
    private void drawTradePopup(Canvas canvas, float fx, float fy, float fw, float fh, float mx, float my,
                                ClientTradeFeedback.Result result) {
        float pw = Math.max(178f, Math.min(fw - 24f, 210f));
        float ph = Math.max(116f, Math.min(fh - 16f, 128f));
        float px = fx + (fw - pw) / 2f;
        float py = fy + (fh - ph) / 2f;
        Draw.shadow(canvas, px, py + 2f, pw, ph, 7f, 12f, 3.5f, 0x66000000);
        Draw.fill(canvas, px, py, pw, ph, 7f, MarketTheme.detailBg());
        Draw.stroke(canvas, px, py, pw, ph, 7f, 1f, 0xFFFFFFFF);

        float cx = px + pw / 2f;
        float badgeCy = py + 24f;
        int tone = result.success() ? MarketTheme.accentDeep() : MarketTheme.red();
        Draw.fill(canvas, cx - 13f, badgeCy - 12f, 26f, 26f, 13f, 0x1A000000);
        Draw.fill(canvas, cx - 13f, badgeCy - 13f, 26f, 26f, 13f, tone);
        if (result.success()) {
            drawCheck(canvas, cx, badgeCy, 5.2f, MarketTheme.onDark());
        } else {
            Draw.cross(canvas, cx, badgeCy, 3.7f, 1.6f, MarketTheme.onDark());
        }

        boolean insufficient = !result.success() && "not_enough_money".equals(result.reason());
        String title;
        if (result.success()) {
            title = tr(result.sell() ? "trade_sold_title" : "trade_bought_title");
        } else {
            title = tr(insufficient ? "trade_insufficient" : "trade_failed_title");
        }
        Text.drawLine(canvas, title, ShopTheme.bold(), 10.5f, insufficient ? MarketTheme.red() : MarketTheme.text(),
                cx - (pw - 20f) / 2f, py + 52f, pw - 20f, Text.Align.CENTER);

        ClientMarketState.Row row = findRow(result.itemId());
        String itemName = row != null ? ClientMarketState.displayName(row) : result.itemId();
        if (result.success()) {
            Text.drawLine(canvas, itemName, ShopTheme.bold(), 7.2f, MarketTheme.text2(),
                    px + 12f, py + 69.5f, pw - 24f, Text.Align.CENTER);
            String summary = tr(result.sell() ? "trade_sell_summary" : "trade_buy_summary",
                    result.quantity(), result.total(), ClientMarketState.currency());
            Text.drawLine(canvas, summary, ShopTheme.regular(), 6.8f, MarketTheme.text(),
                    px + 12f, py + 84f, pw - 24f, Text.Align.CENTER);
        } else {
            String detail = insufficient ? tr("trade_insufficient_hint") : reasonText(result.reason());
            Text.drawLine(canvas, detail, ShopTheme.regular(), 6.9f,
                    insufficient ? MarketTheme.text2() : MarketTheme.red(),
                    px + 12f, py + 74f, pw - 24f, Text.Align.CENTER);
        }

        float bw = 70f, bh = 18f;
        float bx = cx - bw / 2f;
        float by = py + ph - 26f;
        boolean hover = inside(mx, my, bx, by, bw, bh);
        int buttonColor = result.success()
                ? (hover ? 0xFF12A090 : MarketTheme.accentDeep())
                : (hover ? 0xFFE2564E : MarketTheme.red());
        Draw.fill(canvas, bx, by, bw, bh, bh / 2f, buttonColor);
        Text.drawLine(canvas, tr("trade_ok"), ShopTheme.bold(), 7.2f, MarketTheme.onDark(),
                bx, by + bh / 2f - 0.15f, bw, Text.Align.CENTER);
        this.tradeOkX = bx;
        this.tradeOkY = by;
        this.tradeOkW = bw;
        this.tradeOkH = bh;
    }

    /** Coordinate-only visit result: where the owner's primary crate is, without moving the player. */
    private void drawVisitNotice(Canvas canvas, float fx, float fy, float fw, float fh, float mx, float my,
                                 ClientVisitNotice.Notice notice) {
        float pw = Math.max(214f, Math.min(fw - 24f, 248f));
        float ph = Math.max(132f, Math.min(fh - 16f, 148f));
        float px = fx + (fw - pw) / 2f;
        float py = fy + (fh - ph) / 2f;
        Draw.shadow(canvas, px, py + 2f, pw, ph, 7f, 12f, 3.5f, 0x66000000);
        Draw.fill(canvas, px, py, pw, ph, 7f, MarketTheme.detailBg());
        Draw.stroke(canvas, px, py, pw, ph, 7f, 1f, 0xFFFFFFFF);

        Draw.fill(canvas, px + 14f, py + 14.5f, 9.5f, 9.5f, 2.2f, notice.ok() ? MarketTheme.accentDeep() : MarketTheme.red());
        if (notice.ok()) {
            Draw.fill(canvas, px + 16.8f, py + 17f, 1.6f, 5.2f, 0f, MarketTheme.onDark());
            Draw.fill(canvas, px + 20.3f, py + 17f, 1.6f, 5.2f, 0f, MarketTheme.onDark());
        } else {
            Draw.cross(canvas, px + 18.75f, py + 19.25f, 2f, 1.2f, MarketTheme.onDark());
        }
        String title = tr(notice.ok() ? "visit_coords_title" : "visit_failed_title");
        Text.drawLine(canvas, title, ShopTheme.bold(), 8.8f,
                notice.ok() ? MarketTheme.text() : MarketTheme.red(),
                px + 29f, py + 19.5f, pw - 52f, Text.Align.LEFT);
        this.visitCloseCx = px + pw - 15f;
        this.visitCloseCy = py + 19.5f;
        boolean closeHover = Math.abs(mx - visitCloseCx) <= 7 && Math.abs(my - visitCloseCy) <= 7;
        if (closeHover) {
            Draw.fill(canvas, visitCloseCx - 6.5f, visitCloseCy - 6.5f, 13f, 13f, 6.5f, 0xFFE4EAE7);
        }
        Draw.cross(canvas, visitCloseCx, visitCloseCy, 2.6f, 1.2f, closeHover ? MarketTheme.text() : MarketTheme.text2());
        Draw.fill(canvas, px + 1f, py + 32f, pw - 2f, 0.8f, 0f, MarketTheme.divider());

        float cx = px + pw / 2f;
        if (notice.ok()) {
            ClientMarketState.Row row = findRow(notice.itemId());
            String itemName = row != null ? ClientMarketState.displayName(row) : notice.itemId();
            String owner = tr("visit_owner_line", notice.ownerName(), itemName);
            Text.drawLine(canvas, owner, ShopTheme.regular(), 6.7f, MarketTheme.text2(),
                    px + 12f, py + 45.5f, pw - 24f, Text.Align.CENTER);
            String coords = String.format(Locale.ROOT, "X: %d   Y: %d   Z: %d",
                    notice.pos().getX(), notice.pos().getY(), notice.pos().getZ());
            Text.drawLine(canvas, coords, ShopTheme.bold(), 10.2f, MarketTheme.accentDeep(),
                    px + 10f, py + 64.5f, pw - 20f, Text.Align.CENTER);
            String dimension = tr("visit_dimension", dimensionName(notice.dimension()));
            Text.drawLine(canvas, dimension, ShopTheme.regular(), 6.5f, MarketTheme.text(),
                    px + 12f, py + 81.5f, pw - 24f, Text.Align.CENTER);
            Text.drawLine(canvas, tr("visit_coords_hint"), ShopTheme.regular(), 5.9f, MarketTheme.muted(),
                    px + 10f, py + 94.5f, pw - 20f, Text.Align.CENTER);
        } else {
            Text.drawLine(canvas, reasonText(notice.errorKey()), ShopTheme.regular(), 7f, MarketTheme.red(),
                    px + 14f, py + 65f, pw - 28f, Text.Align.CENTER);
        }

        float bw = 70f, bh = 18f;
        float bx = cx - bw / 2f;
        float by = py + ph - 25f;
        boolean hover = inside(mx, my, bx, by, bw, bh);
        Draw.fill(canvas, bx, by, bw, bh, bh / 2f,
                notice.ok() ? (hover ? 0xFF12A090 : MarketTheme.accentDeep()) : (hover ? 0xFFE2564E : MarketTheme.red()));
        Text.drawLine(canvas, tr("trade_ok"), ShopTheme.bold(), 7.2f, MarketTheme.onDark(),
                bx, by + bh / 2f - 0.15f, bw, Text.Align.CENTER);
        this.visitOkX = bx;
        this.visitOkY = by;
        this.visitOkW = bw;
        this.visitOkH = bh;
    }

    private static String reasonText(String key) {
        if (key == null || key.isBlank()) return "";
        String full = key.startsWith("ui.") ? key : "ui.module_shop_elastic_demand." + key;
        return Component.translatable(full).getString();
    }

    private static String dimensionName(String id) {
        if (id.endsWith(":overworld") || id.equals("overworld")) return tr("dimension_overworld");
        if (id.endsWith(":the_nether") || id.equals("the_nether")) return tr("dimension_the_nether");
        if (id.endsWith(":the_end") || id.equals("the_end")) return tr("dimension_the_end");
        return id;
    }

    private void drawTrendLine(Canvas canvas, float x, float cy, float maxW, String label, long price, long basis, boolean tradeable) {
        float labelW = Text.width(label + " ", ShopTheme.regular(), 6.1f);
        Text.drawLine(canvas, label, ShopTheme.regular(), 6.1f, MarketTheme.text2(), x, cy, labelW + 2f, Text.Align.LEFT);
        if (!tradeable || basis <= 0L) {
            Text.drawLine(canvas, "—", ShopTheme.regular(), 6.1f, MarketTheme.muted(), x + labelW + 1f, cy,
                    Math.max(4f, maxW - labelW), Text.Align.LEFT);
            return;
        }
        int dir = MarketUi.direction(price, basis);
        int color = MarketUi.trendColor(price, basis);
        float tx = x + labelW + 1f;
        drawTriangle(canvas, tx + 2.7f, cy, 2.7f, dir == 0 ? 1 : dir, color);
        String val = MarketUi.fmtSigned(MarketUi.change(price, basis)) + "(" + MarketUi.fmtPct(MarketUi.pct(price, basis)) + ")";
        Text.drawLine(canvas, val, ShopTheme.bold(), 6.1f, color, tx + 6.4f, cy - 0.1f,
                Math.max(6f, maxW - (tx - x) - 6.4f), Text.Align.LEFT);
    }

    private record ChartText(String text, float size) {
    }

    /**
     * Reference-line price history in the style of the in-game market terminal: each day sits in a
     * soft vertical column, the price is a rounded tag lifted above (or lowered below) the basis
     * line by its distance from the reference, and today is the dark highlighted tag on the right.
     * Older tags below the reference are therefore visibly offered under the cost / suggested line.
     * Prices are plotted relative to the basis, never against a hidden price floor or ceiling.
     */
    private static void drawChart(Canvas canvas, float x, float top, float w, float h, long[] values,
                                  long basis, String caption, boolean markCurrent) {
        if (values.length == 0 || basis <= 0L || w < 64f || h < 46f) return;
        Draw.fill(canvas, x, top, w, h, 4.5f, 0xFFE9EDE8);
        Draw.stroke(canvas, x, top, w, h, 4.5f, 0.6f, 0x66FFFFFF);
        int saved = canvas.save();
        Draw.clip(canvas, x, top, w, h);

        // Left reference: large basis value above the line, caption underneath.
        float captionSize = 5.35f;
        float captionWidth = Text.width(caption, ShopTheme.regular(), captionSize);
        float labelArea = Math.max(34f, Math.min(w * 0.28f, Math.max(46f, captionWidth + 11.5f)));
        float labelMaxW = Math.max(14f, labelArea - 11f);
        float captionMaxW = Math.max(12f, labelArea - 8f);
        if (captionWidth > captionMaxW) {
            captionSize = Math.max(3.8f, captionSize * captionMaxW / captionWidth);
        }
        ChartText basisText = fitChartNumber(basis, 8.4f, 5.6f, labelMaxW, true);

        float plotLeft = x + labelArea;
        float plotRight = x + w - 4.5f;
        float plotW = plotRight - plotLeft;
        if (plotW < 20f) {
            canvas.restoreToCount(saved);
            return;
        }
        // Seven days in the wide sheet; fewer only when the embedded page is squeezed narrow.
        int capacity = Math.max(1, Math.min(7, (int) Math.floor(plotW / 18f)));
        float step = plotW / (capacity + 0.84f);
        int n = Math.min(values.length, capacity);
        int from = values.length - n;
        float baselineY = top + h * 0.53f;
        // Keep room above for the down-pointing marker of today's tag, and below for low prices.
        float maxTravel = Math.min(baselineY - top - 9.4f, top + h - baselineY - 6.2f);
        if (maxTravel < 2f) {
            canvas.restoreToCount(saved);
            return;
        }
        double maxAbs = 0.0;
        for (int i = 0; i < n; i++) {
            maxAbs = Math.max(maxAbs, Math.abs((double) values[from + i] - (double) basis));
        }

        Text.drawLine(canvas, basisText.text(), ShopTheme.bold(), basisText.size(), MarketTheme.darkSoft(),
                x + 6f, baselineY - 4.7f, labelMaxW, Text.Align.LEFT);
        Text.drawLine(canvas, caption, ShopTheme.regular(), captionSize, MarketTheme.text2(),
                x + 6f, baselineY + 5.5f, labelArea - 8f, Text.Align.LEFT);

        float rightMost = plotRight - step * 0.92f;
        float firstCenter = rightMost - (n - 1) * step;
        float bandW = Math.max(4f, step * 0.76f);
        float bandTop = top + 1.2f;
        float bandH = Math.max(2f, h - 2.4f);
        for (int i = 0; i < n; i++) {
            float cx = firstCenter + i * step;
            drawChartColumn(canvas, cx - bandW / 2f, bandTop, bandW, bandH, markCurrent && i == n - 1);
        }

        // Soft horizontal rail and the thin reference line running through every day column.
        Draw.fill(canvas, plotLeft, baselineY - 8.4f, plotW, 16.8f, 8.4f, withAlpha(0x10, 0x31423B));
        Draw.fill(canvas, plotLeft, baselineY - 0.55f, plotW, 1.1f, 0.55f, withAlpha(0x66, 0x34433D));
        Draw.fill(canvas, plotLeft + 0.5f, baselineY - 2.7f, 0.9f, 5.4f, 0.45f, withAlpha(0x66, 0x3D4D46));
        Draw.fill(canvas, plotRight - 1.4f, baselineY - 2.7f, 0.9f, 5.4f, 0.45f, withAlpha(0x66, 0x3D4D46));

        float[] centers = new float[n];
        float[] centerXs = new float[n];
        for (int i = 0; i < n; i++) {
            long value = values[from + i];
            double delta = (double) value - (double) basis;
            boolean current = markCurrent && i == n - 1;
            float halfH = current ? 4.5f : 4.3f;
            float travel = maxAbs > 0.0 ? (float) (Math.abs(delta) / maxAbs) * maxTravel : 0f;
            if (delta != 0.0 && travel < 8.2f) travel = 8.2f;
            float cy = delta > 0.0 ? baselineY - travel : delta < 0.0 ? baselineY + travel : baselineY;
            float cx = firstCenter + i * step;
            centers[i] = cy;
            centerXs[i] = cx;
            if (delta != 0.0) {
                float edgeY = cy + (delta > 0.0 ? halfH : -halfH);
                if (current) {
                    Draw.line(canvas, cx, baselineY, cx, edgeY, 0.85f, withAlpha(0x99, 0x1B292C));
                } else {
                    Draw.line(canvas, cx, baselineY, cx, edgeY, 0.65f, withAlpha(0x85, 0x465A52));
                }
            }
            if (current) {
                // Yellow notch riding the rail under today's tag, straight above or below it.
                Draw.fill(canvas, cx - 1.9f, baselineY - 0.8f, 3.8f, 1.6f, 0.8f, MarketTheme.yellow());
            }
        }

        float maxBadgeW = Math.max(8f, step - 0.8f);
        for (int i = 0; i < n; i++) {
            long value = values[from + i];
            float cx = centerXs[i];
            float cy = centers[i];
            boolean current = markCurrent && i == n - 1;
            if (current) {
                float padX = 2.8f;
                ChartText label = fitChartNumber(value, 5.5f, 4.1f, maxBadgeW - 2f * padX, true);
                float tw = Text.width(label.text(), ShopTheme.bold(), label.size());
                float bw = tw + 2f * padX;
                boolean dashes = false;
                float dashW = 1.3f, gap = 0.6f;
                if (bw + 2f * (dashW + gap) <= maxBadgeW) {
                    dashes = true;
                    bw += 2f * (dashW + gap);
                }
                float bx = cx - bw / 2f;
                float by = cy - 4.5f;
                Draw.fill(canvas, bx, by, bw, 9f, 2.9f, 0xFF1A242B);
                // A small dark chevron sits on top of the capsule and points at the value.
                float triHalf = 2.15f;
                float triH = triHalf * 1.55f;
                float triBottom = by - 0.35f;
                drawTriangle(canvas, cx, triBottom - triH / 2f, triHalf, -1, 0xFF1A242B);
                float textX;
                if (dashes) {
                    float start = bx + padX;
                    Draw.fill(canvas, start, cy - 0.38f, dashW, 0.76f, 0.38f, withAlpha(0xD8, 0xF4D34A));
                    Draw.fill(canvas, bx + bw - padX - dashW, cy - 0.38f, dashW, 0.76f, 0.38f,
                            withAlpha(0xD8, 0xF4D34A));
                    textX = start + dashW + gap;
                    Text.drawLine(canvas, label.text(), ShopTheme.bold(), label.size(), MarketTheme.yellow(),
                            textX, cy - 0.15f, tw + 2f, Text.Align.LEFT);
                } else {
                    Text.drawLine(canvas, label.text(), ShopTheme.bold(), label.size(), MarketTheme.yellow(),
                            bx, cy - 0.15f, bw, Text.Align.CENTER);
                }
            } else {
                float padX = 3f;
                ChartText label = fitChartNumber(value, 5.25f, 4.05f, maxBadgeW - 2f * padX, true);
                float tw = Text.width(label.text(), ShopTheme.bold(), label.size());
                float bw = tw + 2f * padX;
                float bx = cx - bw / 2f;
                Draw.fill(canvas, bx, cy - 4.3f, bw, 8.6f, 2.8f, 0xFF6B7672);
                Text.drawLine(canvas, label.text(), ShopTheme.bold(), label.size(), MarketTheme.onDark(),
                        bx, cy - 0.15f, bw, Text.Align.CENTER);
            }
        }
        canvas.restoreToCount(saved);
    }

    /** One vertical day column; today's copy carries a stronger, hatched charcoal gradient. */
    private static void drawChartColumn(Canvas canvas, float bx, float by, float bw, float bh, boolean active) {
        int strips = 20;
        float stripH = bh / strips;
        for (int j = 0; j < strips; j++) {
            float f = (j + 0.5f) / strips;
            double wave = Math.max(0.0, Math.sin(Math.PI * f));
            float alpha = active
                    ? 0.04f + 0.31f * (float) Math.pow(wave, 1.45)
                    : 0.012f + 0.058f * (float) Math.pow(wave, 0.9);
            int color = withAlpha(Math.round(alpha * 255f), active ? 0x1E2A2E : 0x31443E);
            Draw.fill(canvas, bx, by + j * stripH, bw, stripH + 0.05f, 0f, color);
        }
        if (!active) return;
        int saved = canvas.save();
        Draw.clip(canvas, bx, by, bw, bh);
        float slope = 0.46f;
        for (float offset = -bh * slope; offset < bw; offset += 3.1f) {
            Draw.line(canvas, bx + offset, by + bh, bx + offset + bh * slope, by, 0.55f, 0x12FFFFFF);
        }
        canvas.restoreToCount(saved);
    }

    private static ChartText fitChartNumber(long value, float preferred, float minSize, float maxWidth, boolean bold) {
        String raw = MarketUi.number(value);
        float rawW = bold ? Text.width(raw, ShopTheme.bold(), preferred) : Text.width(raw, ShopTheme.regular(), preferred);
        if (rawW <= maxWidth) return new ChartText(raw, preferred);
        float scaled = preferred * maxWidth / Math.max(0.01f, rawW);
        if (scaled >= minSize) return new ChartText(raw, scaled);
        String compact = compactChartNumber(value);
        if (!compact.equals(raw)) {
            float compactW = bold ? Text.width(compact, ShopTheme.bold(), preferred)
                    : Text.width(compact, ShopTheme.regular(), preferred);
            float fit = compactW <= maxWidth ? preferred : preferred * maxWidth / Math.max(0.01f, compactW);
            return new ChartText(compact, Math.max(3.1f, Math.min(preferred, fit)));
        }
        return new ChartText(raw, Math.max(3.1f, scaled));
    }

    /** K/M/B/T labels only appear when an admin-configured price is too long for its tag. */
    private static String compactChartNumber(long value) {
        if (value < 1000L) return Long.toString(value);
        double v = (double) value;
        String[] units = {"", "K", "M", "B", "T", "P"};
        int unit = 0;
        while (v >= 1000.0 && unit < units.length - 1) {
            v /= 1000.0;
            unit++;
        }
        if (v >= 99.5) return Math.round(v) + units[unit];
        String text = String.format(Locale.ROOT, "%.1f", v);
        if (text.endsWith(".0")) text = text.substring(0, text.length() - 2);
        return text + units[unit];
    }

    private static int withAlpha(int alpha, int rgb) {
        return (Math.max(0, Math.min(255, alpha)) << 24) | (rgb & 0x00FFFFFF);
    }

    private static void drawPillCentered(Canvas canvas, float cx, float y, String text, float size) {
        float tw = Text.width(text, ShopTheme.bold(), size);
        float pw = tw + 12f;
        float px = cx - pw / 2f;
        Draw.fill(canvas, px, y, pw, 11f, 5.5f, MarketTheme.dark());
        Text.drawLine(canvas, text, ShopTheme.bold(), size, MarketTheme.onDark(), px, y + 5.5f - 0.2f, pw, Text.Align.CENTER);
    }

    private static void drawCircleButton(Canvas canvas, float cx, float cy, float r, boolean enabled, boolean minus) {
        Draw.fill(canvas, cx - r, cy - r, 2f * r, 2f * r, r, enabled ? MarketTheme.darkSoft() : 0xFF28333D);
        int fg = enabled ? 0xFFFFFFFF : 0xFF6B7780;
        Draw.line(canvas, cx - r * 0.45f, cy, cx + r * 0.45f, cy, 1.25f, fg);
        if (!minus) Draw.line(canvas, cx, cy - r * 0.45f, cx, cy + r * 0.45f, 1.25f, fg);
    }

    private static void drawCoin(Canvas canvas, float cx, float cy, float r, int color, int inner) {
        Draw.fill(canvas, cx - r, cy - r, 2f * r, 2f * r, r, color);
        float ir = r * 0.42f;
        Draw.fill(canvas, cx - ir, cy - ir, 2f * ir, 2f * ir, ir, inner);
    }

    private static void drawTriangle(Canvas canvas, float cx, float cy, float halfW, int dir, int color) {
        int steps = 6;
        float h = halfW * 1.55f;
        float top = cy - h / 2f;
        float rowH = h / steps;
        for (int i = 0; i < steps; i++) {
            float t = dir > 0 ? (i + 1f) / steps : (steps - i) / (float) steps;
            float half = halfW * t;
            Draw.fill(canvas, cx - half, top + i * rowH, half * 2f, rowH + 0.25f, 0f, color);
        }
    }

    private static void drawCheck(Canvas canvas, float cx, float cy, float size, int color) {
        Draw.line(canvas, cx - size, cy + size * 0.05f, cx - size * 0.25f, cy + size * 0.75f, 1.35f, color);
        Draw.line(canvas, cx - size * 0.25f, cy + size * 0.75f, cx + size, cy - size * 0.7f, 1.35f, color);
    }

    private static void fillDisc(GuiGraphics g, float cx, float cy, float r, int color) {
        int y0 = (int) Math.floor(cy - r), y1 = (int) Math.ceil(cy + r);
        for (int y = y0; y < y1; y++) {
            float dy = y + 0.5f - cy;
            float half = (float) Math.sqrt(Math.max(0f, r * r - dy * dy));
            if (half <= 0f) continue;
            g.fill((int) Math.floor(cx - half), y, (int) Math.ceil(cx + half), y + 1, color);
        }
    }

    /** White circular info button with a dark "i", matching the detail sheet's icon ring. */
    private static void drawInfoButton(GuiGraphics g, float cx, float cy, float r, boolean hover) {
        fillDisc(g, cx, cy + 1f, r + 1.2f, 0x33000000);
        fillDisc(g, cx, cy, r + 1.1f, hover ? MarketTheme.accentDeep() : 0xFFC3D0C9);
        fillDisc(g, cx, cy, r, hover ? MarketTheme.accentSoft() : 0xFFFFFFFF);
        int glyph = hover ? MarketTheme.accentDeep() : 0xFF0E6E66;
        float dotR = Math.max(1.15f, r * 0.17f);
        fillDisc(g, cx, cy - r * 0.46f, dotR, glyph);
        float stemW = Math.max(1.8f, r * 0.34f);
        g.fill(Math.round(cx - stemW / 2f), Math.round(cy - r * 0.08f),
                Math.round(cx + stemW / 2f), Math.round(cy - r * 0.08f + r * 0.80f), glyph);
    }

    // ------------------------------------------------------------------ input

    @Override
    public boolean mouseClicked(AddonFrame frame, double mx, double my, int button) {
        if (tradePopupOpen) {
            if (button == 0 && inside(mx, my, tradeOkX, tradeOkY, tradeOkW, tradeOkH)) tradePopupOpen = false;
            return true;
        }
        if (visitNoticeOpen) {
            if (button == 0) {
                boolean overClose = Math.abs(mx - visitCloseCx) <= 7 && Math.abs(my - visitCloseCy) <= 7;
                if (overClose || inside(mx, my, visitOkX, visitOkY, visitOkW, visitOkH)) visitNoticeOpen = false;
            }
            return true;
        }
        if (compareOpen) {
            if (button == 0) {
                if (Math.abs(mx - compareCloseCx) <= 7 && Math.abs(my - compareCloseCy) <= 7) {
                    closeCompare();
                    return true;
                }
                for (CompareHit hit : compareHits) {
                    if (hit.contains(mx, my)) {
                        visitQuote(hit.quote());
                        return true;
                    }
                }
                if (!inside(mx, my, comparePx, comparePy, comparePw, comparePh)) closeCompare();
            }
            return true;
        }
        if (infoId != null) {
            ClientMarketState.Row info = findRow(infoId);
            if (info == null) {
                infoId = null;
            } else {
                if (button == 0) {
                    CargoInfoCard.Rect rect = infoCardRect();
                    if (CargoInfoCard.overClose(rect, mx, my) || !rect.contains(mx, my)) infoId = null;
                }
                return true;
            }
        }
        if (button != 0) return false;
        float x = frame.x(), y = frame.y(), w = frame.w(), h = frame.h();
        if (inside(mx, my, tabX, tabY, tabW, tabH)) {
            if (detailId != null) toggleMode();
            return true;
        }
        ClientMarketState.Row detail = findRow(detailId);
        if (detail != null) {
            double bdx = mx - infoBtnCx, bdy = my - infoBtnCy, hitR = infoBtnR + 1.5f;
            if (bdx * bdx + bdy * bdy <= hitR * hitR) {
                infoId = detail.itemId();
                draggingSlider = false;
                return true;
            }
            if (Math.abs(mx - closeCx) <= 7 && Math.abs(my - closeCy) <= 7) {
                closeDetail();
                return true;
            }
            if (inside(mx, my, segBuyX, segY, segW, segH)) {
                setMode(Mode.BUY);
                return true;
            }
            if (inside(mx, my, segSellX, segY, segW, segH)) {
                setMode(Mode.SELL);
                return true;
            }
            if (inside(mx, my, detailPx + 4, detailPy + 2, 140, 17)) {
                toggleMode();
                return true;
            }
            if (compareBtnW > 0f
                    && inside(mx, my, compareBtnX, compareBtnY, compareBtnW, compareBtnH)) {
                openCompare(detail);
                return true;
            }
            int max = maxQty(detail);
            int q = MarketUi.clampQty(quantity, max);
            float r = circleR;
            if (inside(mx, my, minusCx - r, minusCy - r, 2f * r, 2f * r)) {
                if (max > 0) quantity = Math.max(1, q - 1);
                return true;
            }
            if (inside(mx, my, plusCx - r, plusCy - r, 2f * r, 2f * r)) {
                if (max > 0) quantity = Math.min(max, q + 1);
                return true;
            }
            if (inside(mx, my, confirmX, confirmY, confirmW, confirmH)) {
                confirm(detail, max);
                return true;
            }
            if (max > 0 && inside(mx, my, trackX - 4f, barCenterY - 8f, trackW + 8f, 16f)) {
                draggingSlider = true;
                updateSlider(mx, max);
                return true;
            }
            if (!inside(mx, my, detailPx, detailPy, detailPw, detailPh)) closeDetail();
            return true;
        }
        for (Hit hit : hits) {
            if (hit.contains(mx, my)) {
                openDetail(hit.itemId(), hit.sell());
                return true;
            }
        }
        return inside(mx, my, x, y, w, h);
    }

    @Override
    public boolean mouseDragged(AddonFrame frame, double mx, double my, int button, double dragX, double dragY) {
        if (tradePopupOpen || visitNoticeOpen) return false;
        if (infoId != null) return false;
        if (compareOpen) return false;
        if (!draggingSlider || button != 0) return false;
        ClientMarketState.Row detail = findRow(detailId);
        if (detail == null) {
            draggingSlider = false;
            return false;
        }
        updateSlider(mx, maxQty(detail));
        return true;
    }

    @Override
    public boolean mouseReleased(AddonFrame frame, double mx, double my, int button) {
        if (draggingSlider && button == 0) {
            draggingSlider = false;
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(AddonFrame frame, double mx, double my, double scrollY) {
        float x = frame.x(), y = frame.y(), w = frame.w(), h = frame.h();
        if (mx < x || mx >= x + w || my < y || my >= y + h) return false;
        if (tradePopupOpen || visitNoticeOpen) return true;
        if (compareOpen) {
            if (compareMaxScroll > 0f && scrollY != 0) {
                compareScroll = Math.max(0f, Math.min(compareMaxScroll, compareScroll - (float) scrollY * 16f));
            }
            return true;
        }
        if (infoId != null && findRow(infoId) != null) return true;
        if (detailId != null) {
            ClientMarketState.Row detail = findRow(detailId);
            if (detail != null) {
                int max = maxQty(detail);
                if (max > 0 && scrollY != 0) {
                    int q = MarketUi.clampQty(quantity, max);
                    quantity = scrollY > 0 ? Math.min(max, q + 1) : Math.max(1, q - 1);
                }
            }
            return true;
        }
        if (scrollY != 0) scroll = Math.max(0f, Math.min(maxScroll, scroll - (float) scrollY * 22f));
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (tradePopupOpen || visitNoticeOpen) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                tradePopupOpen = false;
                visitNoticeOpen = false;
            }
            return true;
        }
        if (compareOpen) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) closeCompare();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && infoId != null) {
            infoId = null;
            return true;
        }
        if (detailId != null && keyCode == GLFW.GLFW_KEY_ESCAPE) {
            closeDetail();
            return true;
        }
        return false;
    }

    @Override
    public void clickedOutside() {
        hits.clear();
        draggingSlider = false;
        infoId = null;
        closeCompare();
        tradePopupOpen = false;
        visitNoticeOpen = false;
    }

    @Override
    public void cancelInput() {
        draggingSlider = false;
    }

    private int maxQty(ClientMarketState.Row row) {
        boolean sell = mode == Mode.SELL;
        if (!sell && !ClientMarketState.canBuyHere()) return 0;
        return (int) Math.max(0L, Math.min(Integer.MAX_VALUE, MarketUi.tradeLimit(row, sell)));
    }

    private void updateSlider(double mx, int max) {
        if (max <= 0) return;
        if (max == 1) {
            quantity = 1;
            return;
        }
        float frac = (float) ((mx - trackX) / Math.max(1f, trackW));
        frac = Math.max(0f, Math.min(1f, frac));
        quantity = Math.max(1, Math.min(max, 1 + Math.round(frac * (max - 1))));
    }

    private void confirm(ClientMarketState.Row row, int max) {
        if (row == null) return;
        boolean sell = mode == Mode.SELL;
        if (!sell && !ClientMarketState.canBuyHere()) return;
        int q = MarketUi.clampQty(quantity, max);
        if (max <= 0 || q < 1 || !row.tradeable()) return;
        BlockPos pos = ClientMarketState.marketPos();
        PacketDistributor.sendToServer(new MarketActionPayload(sell ? "sell" : "buy", row.itemId(), q, row.price(),
                pos == null ? BlockPos.ZERO : pos));
    }

    private void openDetail(String id, boolean sell) {
        resetCompare();
        detailId = id;
        infoId = null;
        mode = sell ? Mode.SELL : Mode.BUY;
        quantity = 1;
        draggingSlider = false;
    }

    private void closeDetail() {
        resetCompare();
        detailId = null;
        infoId = null;
        draggingSlider = false;
    }

    private void resetCompare() {
        compareOpen = false;
        compareLoading = false;
        compareItemId = null;
        compareHits.clear();
        compareScroll = 0f;
        compareMaxScroll = 0f;
    }

    private void closeCompare() {
        resetCompare();
        ClientMarketState.clearPlayers();
    }

    private void openCompare(ClientMarketState.Row row) {
        infoId = null;
        draggingSlider = false;
        resetCompare();
        compareOpen = true;
        compareLoading = true;
        compareItemId = row.itemId();
        ClientMarketState.clearPlayers();
        BlockPos pos = ClientMarketState.marketPos();
        PacketDistributor.sendToServer(new MarketActionPayload("compare", row.itemId(), 0, 0L,
                pos == null ? BlockPos.ZERO : pos));
    }

    private void visitQuote(ClientMarketState.PlayerQuote quote) {
        if (!isVisitEnabled(quote)) return;
        String item = compareItemId != null ? compareItemId : detailId;
        if (item == null || item.isBlank()) return;
        closeCompare();
        PacketDistributor.sendToServer(new MarketVisitPayload(quote.playerId(), item, quote.price()));
    }

    /**
     * Small portrait popup anchored inside the current detail sheet's lower middle-right region.
     * Screen size is expressed in the page's canvas units (host v2 uses its own UI scale).
     */
    private CargoInfoCard.Rect infoCardRect() {
        Minecraft minecraft = Minecraft.getInstance();
        float unitsToGui = Math.max(0.0001f, SkiaFrame.unitsToGui());
        int sw = Math.max(1, Math.round(minecraft.getWindow().getGuiScaledWidth() / unitsToGui));
        int sh = Math.max(1, Math.round(minecraft.getWindow().getGuiScaledHeight() / unitsToGui));
        float dw = detailPw, dh = detailPh, dx = detailPx, dy = detailPy;
        if (dw <= 0f || dh <= 0f) {
            // Not laid out yet (should not happen while an info card is open): mirror drawDetail().
            dw = Math.max(220f, Math.min(sw - 14f, 360f));
            dh = Math.max(150f, Math.min(sh - 10f, 220f));
            dx = (sw - dw) / 2f;
            dy = (sh - dh) / 2f;
        }
        return CargoInfoCard.place(dx, dy, dw, dh, sw, sh);
    }

    private void toggleMode() {
        Mode next = mode == Mode.SELL ? Mode.BUY : Mode.SELL;
        if (next == Mode.BUY && !ClientMarketState.canBuyHere()) return;
        mode = next;
        quantity = 1;
        draggingSlider = false;
    }

    private void setMode(Mode next) {
        if (mode != next) {
            if (next == Mode.BUY && !ClientMarketState.canBuyHere()) return;
            mode = next;
            quantity = 1;
            draggingSlider = false;
        }
    }

    private static boolean inside(double mx, double my, float x, float y, float w, float h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static ClientMarketState.Row findRow(String id) {
        if (id == null) return null;
        for (ClientMarketState.Row row : ClientMarketState.rows()) {
            if (row.itemId().equals(id)) return row;
        }
        return null;
    }

    private static String tr(String key, Object... args) {
        return Component.translatable("ui.module_shop_elastic_demand." + key, args).getString();
    }
}
