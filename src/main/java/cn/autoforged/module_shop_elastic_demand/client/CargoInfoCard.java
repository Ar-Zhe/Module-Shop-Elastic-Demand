package cn.autoforged.module_shop_elastic_demand.client;

import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * Small portrait cargo info popup opened from the info button on the detail sheet's item icon.
 * It replaces the old hover tooltip: name, category, volatility, current price, price range,
 * description and the player's own holdings. The footprint follows the reference in-game info
 * card (about 438x594, aspect 0.737): lime header, a dark cover that melts into the pale body,
 * and a light footer. It is anchored to the detail sheet, opening inside the lower middle-right
 * region of the sheet just like the reference card pops over its selling window. Plain
 * GuiGraphics in canvas units so the embedded Skija page paints it through its item overlay
 * above the sheet.
 */
final class CargoInfoCard {
    /** Card width as a fraction of the detail sheet width (111 of 352 canvas units at 1920x1032). */
    private static final float CARD_WIDTH_FRACTION = 0.316f;
    /** Reference card footprint: 438 wide by 594 tall. */
    private static final float REF_ASPECT = 438f / 594f;
    /** Top-left anchor inside the detail sheet (red-marked region of the reference screenshot). */
    private static final float CARD_LEFT_FRACTION = 0.300f;
    private static final float CARD_TOP_FRACTION = 0.205f;
    /** Layout proportions measured on the reference card. */
    private static final float HEADER_FRACTION = 0.115f;
    private static final float FOOTER_FRACTION = 0.10f;
    private static final float COVER_END_FRACTION = 0.455f;

    private static final int HEADER_FROM = 0xFF93B43C;
    private static final int HEADER_TO = 0xFFB5D35E;
    private static final int HERO_DARK = 0xFF3A3B39;
    private static final int HERO_MID = 0xFF484846;
    private static final int BODY_BG = 0xFFD6D4D3;
    private static final int FOOTER_FROM = 0xFFF4F2F2;
    private static final int FOOTER_TO = 0xFFE4E2E2;
    private static final int FOOTER_HOLE = 0xFFEFEDED;
    private static final int TITLE_COLOR = 0xFFF8FAEF;
    private static final int CLOSE_COLOR = 0xFFEDF3DC;
    private static final int SUBTITLE_COLOR = 0xFFC9C8C4;
    private static final int PRICE_COLOR = 0xFF0C6F66;
    private static final int RANGE_COLOR = 0xFF67635F;
    private static final int META_COLOR = 0xFF55524F;
    private static final int DESC_COLOR = 0xFF3F3D3B;
    private static final int OWNED_COLOR = 0xFF5C5956;
    private static final int BAG_COLOR = 0xFFA6A3A1;

    private CargoInfoCard() {
    }

    record Rect(int x, int y, int w, int h) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    /**
     * Sizes the popup from the reference aspect and anchors it inside the detail sheet. All
     * coordinates are canvas units; the result is clamped to the screen as a safety net.
     */
    static Rect place(float detailX, float detailY, float detailW, float detailH, int screenW, int screenH) {
        float w = Math.max(1f, detailW) * CARD_WIDTH_FRACTION;
        float h = w / REF_ASPECT;
        int iw = Math.max(1, Math.round(w));
        int ih = Math.max(1, Math.round(h));
        int x = Math.round(detailX + Math.max(0f, detailW) * CARD_LEFT_FRACTION);
        int y = Math.round(detailY + Math.max(0f, detailH) * CARD_TOP_FRACTION);
        x = Math.max(4, Math.min(x, Math.max(4, screenW - iw - 4)));
        y = Math.max(4, Math.min(y, Math.max(4, screenH - ih - 4)));
        return new Rect(x, y, iw, ih);
    }

    static boolean overClose(Rect rect, double mx, double my) {
        double dx = mx - closeX(rect);
        double dy = my - closeY(rect);
        double r = Math.max(6.0, closeInset(rect) * 0.9);
        return dx * dx + dy * dy <= r * r;
    }

    private static int headerHeight(int h) {
        return Math.max(8, Math.round(h * HEADER_FRACTION));
    }

    private static int footerHeight(int h) {
        return Math.max(8, Math.round(h * FOOTER_FRACTION));
    }

    private static int closeInset(Rect rect) {
        return Math.max(5, Math.round(headerHeight(rect.h()) * 0.46f));
    }

    private static int closeX(Rect rect) {
        return rect.x() + rect.w() - closeInset(rect);
    }

    private static int closeY(Rect rect) {
        return rect.y() + headerHeight(rect.h()) / 2;
    }

    static void render(GuiGraphics g, Font font, ClientMarketState.Row row, Rect rect, int mouseX, int mouseY) {
        int x = rect.x();
        int y = rect.y();
        int w = rect.w();
        int h = rect.h();
        // Typography scales with the card so the reference proportions survive other UI scales.
        float b = Math.max(0.62f, Math.min(1.7f, w / 111f));
        int r = Math.max(2, Math.round(w * 0.036f));
        int pad = Math.max(4, Math.round(w * 0.055f));
        int headerH = headerHeight(h);
        int footerH = footerHeight(h);
        int heroTop = y + headerH;
        int footerTop = y + h - footerH;
        int lightTop = y + Math.round(h * COVER_END_FRACTION);

        // Soft drop shadow, thin rim and the pale body base (also visible under the rounded corners).
        rounded(g, x - 2, y + 1, w + 4, h + 3, r + 2, 0x24000000);
        rounded(g, x - 1, y + 1, w + 2, h + 2, r + 1, 0x4D000000);
        rounded(g, x - 1, y - 1, w + 2, h + 2, r + 1, 0xFFB5BDAE);
        rounded(g, x, y, w, h, r, BODY_BG);

        // ---- header: lime horizontal gradient with faint diagonal highlights and rounded top corners.
        int segments = 18;
        for (int i = 0; i < headerH; i++) {
            int inset = cornerInset(i, r);
            int left = x + inset;
            int right = x + w - inset;
            int span = Math.max(0, right - left);
            for (int k = 0; k < segments; k++) {
                int sx0 = left + span * k / segments;
                int sx1 = left + span * (k + 1) / segments;
                if (sx1 <= sx0) continue;
                float t = spanCount(k, segments);
                g.fill(sx0, y + i, sx1, y + i + 1, lerpColor(HEADER_FROM, HEADER_TO, t));
            }
            int stripeW = Math.max(2, Math.round(w * 0.065f));
            int shift = Math.round(i * 0.55f);
            int s1 = x + Math.round(w * 0.64f) + shift;
            if (s1 > left && s1 + stripeW < right) g.fill(s1, y + i, s1 + stripeW, y + i + 1, 0x16FFFFFF);
            int s2 = x + Math.round(w * 0.79f) + shift;
            if (s2 > left && s2 + stripeW < right) g.fill(s2, y + i, s2 + stripeW, y + i + 1, 0x10FFFFFF);
        }

        // ---- cover: dark band that melts into the pale body, like the reference card's gradient.
        int gradH = Math.max(1, lightTop - heroTop);
        for (int i = 0; i < gradH; i++) {
            float t = gradH <= 1 ? 1f : i / (float) (gradH - 1);
            int color = t < 0.34f ? lerpColor(HERO_DARK, HERO_MID, t / 0.34f)
                    : lerpColor(HERO_MID, BODY_BG, (t - 0.34f) / 0.66f);
            g.fill(x, heroTop + i, x + w, heroTop + i + 1, color);
        }

        // ---- footer: light band with rounded bottom corners and a thin top divider.
        for (int i = 0; i < footerH; i++) {
            int inset = cornerInset(footerH - 1 - i, r);
            float t = footerH <= 1 ? 0f : i / (float) (footerH - 1);
            g.fill(x + inset, footerTop + i, x + w - inset, footerTop + i + 1, lerpColor(FOOTER_FROM, FOOTER_TO, t));
        }
        g.fill(x + pad, footerTop, x + w - pad, footerTop + 1, 0x224F4F4F);

        // ---- header content: title + close cross.
        String title = ClientMarketState.displayName(row);
        float titleScale = b * 1.06f;
        int titleAvail = Math.max(8, (int) Math.floor((w - pad - closeInset(rect) - 3) / titleScale));
        drawScaled(g, font, fit(font, title, titleAvail), x + pad, y + (headerH - 9f * titleScale) / 2f - 0.2f,
                titleScale, TITLE_COLOR, true);
        int closeCx = closeX(rect);
        int closeCy = closeY(rect);
        int crossR = Math.max(2, Math.round(headerH * 0.16f));
        boolean closeHover = overClose(rect, mouseX, mouseY);
        if (closeHover) drawCircle(g, closeCx, closeCy, crossR + 3, 0x33FFFFFF);
        drawCross(g, closeCx, closeCy, crossR, closeHover ? 0xFFFFFFFF : CLOSE_COLOR);

        // ---- cover content: cargo illustration on the right, subtitle + technical marks on the left.
        int iconSz = Math.max(10, Math.round(w * 0.40f));
        int iconX = x + w - Math.round(w * 0.05f) - iconSz;
        int iconY = heroTop + Math.max(1, Math.round(h * 0.015f));
        int leftAvail = Math.max(12, iconX - (x + pad) - Math.round(w * 0.02f));
        String subtitle = tr("subtitle_short");
        float subDesired = b * 0.88f;
        float subScale = fitScale(font, subtitle, subDesired, leftAvail, b * 0.66f);
        int subTop = heroTop + Math.round(h * 0.045f);
        drawScaled(g, font, fit(font, subtitle, (int) Math.floor(leftAvail / subScale)), x + pad, subTop, subScale,
                SUBTITLE_COLOR, false);

        // Reference decorative motif: a hairline bracket and a short row of tiny blocks.
        int decoTop = heroTop + Math.round(h * 0.165f);
        int decoBottom = heroTop + Math.round(h * 0.235f);
        g.fill(x + pad, decoTop, x + pad + 1, decoBottom, 0x33FFFFFF);
        int ruleY = heroTop + Math.round(h * 0.29f);
        g.fill(x + pad, ruleY, x + pad + Math.round(w * 0.22f), ruleY + 1, 0x66FFFFFF);
        int blockY = ruleY + Math.max(2, Math.round(h * 0.028f));
        int blockH = Math.max(1, Math.round(2f * b));
        int bx = x + pad;
        int blockEnd = x + pad + Math.round(w * 0.30f);
        int[] widths = {2, 1, 3, 1, 2, 4, 1, 2};
        for (int k = 0; bx < blockEnd && k < 16; k++) {
            int bw = Math.max(1, Math.round(widths[k % widths.length] * b));
            if (bx + bw > blockEnd) break;
            g.fill(bx, blockY, bx + bw, blockY + blockH, 0x66FFFFFF);
            bx += bw + Math.max(1, Math.round(1.6f * b));
        }
        CargoIconRenderer.blit(g, row.icon(), iconX, iconY, iconSz);

        // ---- body: price highlight, category & volatility rows, divider, wrapped description.
        // Price bounds are intentionally never sent to players or shown on this card.
        int innerLeft = x + pad;
        int innerRight = x + w - pad;
        int innerW = Math.max(16, innerRight - innerLeft);
        float priceDesired = b * 0.95f;
        String priceText = tr("tooltip_price", row.price(), ClientMarketState.currency());
        float priceScale = fitScale(font, priceText, priceDesired, innerW, b * 0.78f);
        int priceTop = lightTop + Math.max(1, Math.round(h * 0.015f));
        drawScaled(g, font, fit(font, priceText, (int) Math.floor(innerW / priceScale)), innerLeft, priceTop, priceScale,
                PRICE_COLOR, false);

        String categoryText = category(row.description());
        String volText = tr("tooltip_volatility", volatility(row.volatility()));
        float metaDesired = b * 0.80f;
        float metaScale = Math.min(fitScale(font, categoryText, metaDesired, innerW, b * 0.68f),
                fitScale(font, volText, metaDesired, innerW, b * 0.68f));
        int categoryTop = priceTop + Math.round(h * 0.066f);
        drawScaled(g, font, fit(font, categoryText, (int) Math.floor(innerW / metaScale)), innerLeft, categoryTop,
                metaScale, META_COLOR, false);
        int volTop = categoryTop + Math.round(h * 0.052f);
        drawScaled(g, font, fit(font, volText, (int) Math.floor(innerW / metaScale)), innerLeft, volTop, metaScale,
                META_COLOR, false);

        int dividerY = Math.round(volTop + 9f * metaScale + h * 0.013f);
        g.fill(innerLeft, dividerY, innerRight, dividerY + 1, 0x334F4F4F);

        float descScale = b * 0.82f;
        int descTop = dividerY + Math.max(2, Math.round(h * 0.018f));
        int lineH = Math.max(6, Math.round(9.6f * b));
        int glyphH = (int) Math.ceil(9f * descScale);
        int maxLines = Math.max(1, (footerTop - 2 - descTop - glyphH) / lineH + 1);
        int descWidth = Math.max(24, (int) Math.floor(innerW / descScale));
        String description = cleanDescription(row.description());
        if (description.isBlank()) description = tr("tooltip_no_description");
        List<FormattedCharSequence> lines = wrap(font, description, descWidth, maxLines);
        for (int i = 0; i < lines.size(); i++) {
            drawScaled(g, font, lines.get(i), innerLeft, descTop + i * lineH, descScale, DESC_COLOR);
        }

        // ---- footer: small cargo-case glyph and the player's own holdings only (no market stock).
        int ownedScaleInt = Math.round(footerH * 0.5f);
        drawBag(g, innerLeft, footerTop + footerH / 2, b, ownedScaleInt);
        float ownedScale = b * 0.90f;
        String owned = ownedText(row);
        int ownedX = innerLeft + Math.round(11f * b);
        int ownedAvail = Math.max(8, (int) Math.floor((innerRight - ownedX) / ownedScale));
        drawScaled(g, font, fit(font, owned, ownedAvail), ownedX, footerTop + (footerH - 9f * ownedScale) / 2f,
                ownedScale, OWNED_COLOR, false);
    }

    private static float spanCount(int index, int segments) {
        return segments <= 1 ? 0f : (index + 0.5f) / segments;
    }

    private static float fitScale(Font font, String text, float desired, int maxWidth, float min) {
        int px = font.width(text);
        if (px <= 0) return desired;
        float fitted = (maxWidth - 0.5f) / px;
        return Math.max(min, Math.min(desired, fitted));
    }

    private static List<FormattedCharSequence> wrap(Font font, String text, int maxWidth, int maxLines) {
        List<FormattedCharSequence> lines = font.split(Component.literal(text), maxWidth);
        if (lines.size() <= maxLines) {
            return lines.isEmpty() ? List.of(Component.literal("").getVisualOrderText()) : lines;
        }
        String cut = text;
        while (!cut.isEmpty()) {
            cut = cut.substring(0, cut.length() - 1);
            lines = font.split(Component.literal(cut.stripTrailing() + "…"), maxWidth);
            if (lines.size() <= maxLines) return lines;
        }
        return List.of(Component.literal("…").getVisualOrderText());
    }

    private static String ownedText(ClientMarketState.Row row) {
        return tr("tooltip_owned", row.owned(), row.playerCap());
    }

    /** The source page has acquisition guidance that does not apply to this server-wide market. */
    private static String cleanDescription(String description) {
        if (description == null) return "";
        return description
                .replaceAll("，价值变动幅度(?:适中|较大|极大)", "")
                .replaceAll("，?可通过物资调度买卖赚取收益。?", "")
                .trim();
    }

    private static String category(String description) {
        String type = tr("tooltip_category_unknown");
        if (description != null && description.contains("日用消耗")) type = tr("tooltip_category_daily");
        else if (description != null && description.contains("人文物产")) type = tr("tooltip_category_culture");
        else if (description != null && description.contains("工业货品")) type = tr("tooltip_category_industry");
        return tr("tooltip_category", type);
    }

    private static String volatility(String tier) {
        return switch (tier == null ? "moderate" : tier) {
            case "high" -> tr("volatility_high");
            case "extreme" -> tr("volatility_extreme");
            default -> tr("volatility_moderate");
        };
    }

    private static String fit(Font font, String value, int maxWidth) {
        return font.plainSubstrByWidth(value, Math.max(1, maxWidth));
    }

    private static void drawScaled(GuiGraphics graphics, Font font, String text, int x, float y, float scale, int color) {
        drawScaled(graphics, font, text, x, y, scale, color, false);
    }

    private static void drawScaled(GuiGraphics graphics, Font font, String text, int x, float y, float scale, int color,
                                   boolean shadow) {
        graphics.pose().pushPose();
        graphics.pose().translate((double) x, (double) y, 0.0);
        graphics.pose().scale(scale, scale, 1f);
        graphics.drawString(font, text, 0, 0, color, shadow);
        graphics.pose().popPose();
    }

    private static void drawScaled(GuiGraphics graphics, Font font, FormattedCharSequence text, int x, float y,
                                   float scale, int color) {
        graphics.pose().pushPose();
        graphics.pose().translate((double) x, (double) y, 0.0);
        graphics.pose().scale(scale, scale, 1f);
        graphics.drawString(font, text, 0, 0, color, false);
        graphics.pose().popPose();
    }

    private static String tr(String key, Object... args) {
        return Component.translatable("ui.module_shop_elastic_demand." + key, args).getString();
    }

    // ------------------------------------------------------------------ primitive drawing helpers

    private static void rounded(GuiGraphics g, int x, int y, int w, int h, int r, int color) {
        if (w <= 0 || h <= 0) return;
        r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
        for (int i = 0; i < h; i++) {
            int inset = 0;
            if (r > 0) {
                int d = Math.min(i, h - 1 - i);
                if (d < r) {
                    double dy = r - d - 0.5;
                    inset = (int) Math.round(r - Math.sqrt(Math.max(0.0, (double) r * r - dy * dy)));
                }
            }
            g.fill(x + inset, y + i, x + w - inset, y + i + 1, color);
        }
    }

    private static int cornerInset(int d, int r) {
        if (d >= r) return 0;
        double dy = r - d - 0.5;
        return (int) Math.round(r - Math.sqrt(Math.max(0.0, (double) r * r - dy * dy)));
    }

    private static int lerpColor(int from, int to, float t) {
        int a = lerpChannel((from >>> 24) & 0xFF, (to >>> 24) & 0xFF, t);
        int r = lerpChannel((from >>> 16) & 0xFF, (to >>> 16) & 0xFF, t);
        int gr = lerpChannel((from >>> 8) & 0xFF, (to >>> 8) & 0xFF, t);
        int b = lerpChannel(from & 0xFF, to & 0xFF, t);
        return (a << 24) | (r << 16) | (gr << 8) | b;
    }

    private static int lerpChannel(int from, int to, float t) {
        return Math.max(0, Math.min(255, Math.round(from + (to - from) * t)));
    }

    private static void drawCircle(GuiGraphics g, int cx, int cy, int r, int color) {
        if (r <= 0) return;
        for (int dy = -r; dy <= r; dy++) {
            int half = (int) Math.sqrt(Math.max(0.0, r * (double) r - dy * (double) dy + 0.5));
            g.fill(cx - half, cy + dy, cx + half + 1, cy + dy + 1, color);
        }
    }

    private static void drawCross(GuiGraphics g, int cx, int cy, int r, int color) {
        for (int i = -r; i <= r; i++) {
            g.fill(cx + i - 1, cy + i, cx + i + 1, cy + i + 1, color);
            g.fill(cx + i - 1, cy - i, cx + i + 1, cy - i + 1, color);
        }
    }

    /** Tiny luggage glyph in front of the owned count, echoing the reference footer. */
    private static void drawBag(GuiGraphics g, int x, int cy, float b, int size) {
        int bw = Math.max(5, Math.round(7.2f * b));
        int bh = Math.max(4, Math.round(5.4f * b));
        int top = Math.round(cy - bh / 2f + 0.6f * b);
        rounded(g, x, top, bw, bh, Math.max(1, Math.round(1.2f * b)), BAG_COLOR);
        int hw = Math.max(3, Math.round(3.6f * b));
        int hh = Math.max(2, Math.round(2.2f * b));
        int hx = x + (bw - hw) / 2;
        rounded(g, hx, top - hh + 1, hw, hh + 1, Math.max(1, Math.round(0.8f * b)), BAG_COLOR);
        int holeW = Math.max(1, hw - Math.max(2, Math.round(1.6f * b)));
        rounded(g, hx + (hw - holeW) / 2, top - hh + Math.max(2, Math.round(1.1f * b)), holeW,
                Math.max(1, Math.round(0.8f * b)), 0, FOOTER_HOLE);
        g.fill(x + Math.max(1, Math.round(1.2f * b)), top + Math.round(bh * 0.38f), x + bw - Math.max(1, Math.round(1.2f * b)),
                top + Math.round(bh * 0.38f) + 1, 0x40FFFFFF);
    }
}
