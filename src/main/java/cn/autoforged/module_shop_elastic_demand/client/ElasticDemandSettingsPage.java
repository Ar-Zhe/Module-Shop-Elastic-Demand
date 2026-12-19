package cn.autoforged.module_shop_elastic_demand.client;

import cn.autoforged.module_shop.api.client.AddonFrame;
import cn.autoforged.module_shop.api.client.AddonPage;
import cn.autoforged.module_shop.api.client.AddonPageHost;
import cn.autoforged.module_shop.api.client.ShopTheme;
import cn.autoforged.module_shop.client.screen.IOStyle;
import cn.autoforged.module_shop.client.ui.render.Draw;
import cn.autoforged.module_shop.client.ui.render.Text;
import cn.autoforged.module_shop.client.ui.widget.Button;
import cn.autoforged.module_shop.client.ui.widget.SkiaTextField;
import cn.autoforged.module_shop_elastic_demand.net.MarketConfigPayload;
import cn.autoforged.module_shop_elastic_demand.server.MarketTiers;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.humbleui.skija.Canvas;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Policy editor embedded in Module Shop's settings screen: three price grades plus one personal
 * purchase allowance shared by every grade. The server owns the file and validates every save.
 */
public final class ElasticDemandSettingsPage implements AddonPage {
    private static final int VALUES = 3;
    private static final String[] KEYS = {"start_price", "floor_percent", "ceil_percent"};
    private static final int TONE_NEUTRAL = 0;
    private static final int TONE_OK = 1;
    private static final int TONE_ERROR = 2;
    private static final int TONE_WARN = 3;

    private AddonPageHost host;
    private final SkiaTextField[][] fields = new SkiaTextField[MarketTiers.COUNT][VALUES];
    private final SkiaTextField[] quotaFields = new SkiaTextField[2];
    private final String[] quotaModel = new String[2];
    private final List<SkiaTextField> inputs = new ArrayList<>();
    private final String[][] model = new String[MarketTiers.COUNT][VALUES];
    private boolean loadingInputs;
    private boolean loadedOnce;
    private boolean awaitingSave;
    private boolean dirty;
    private long seenVersion = -1L;
    private String status = "";
    private int tone = TONE_NEUTRAL;
    private MarketTiers.VisitMode visitMode = MarketTiers.VisitMode.TELEPORT;
    private float visitTeleportX, visitTeleportY, visitTeleportW, visitTeleportH;
    private float visitCoordsX, visitCoordsY, visitCoordsW, visitCoordsH;

    private final Button reloadButton = new Button(Button.Kind.NORMAL, () -> tr("settings_reload"), this::reloadFromServer)
            .radius(4f).fontSize(6.6f);
    private final Button resetButton = new Button(Button.Kind.NORMAL, () -> tr("settings_reset"), this::restoreDefaults)
            .radius(4f).fontSize(6.6f);
    private final Button saveButton = new Button(Button.Kind.ACCENT,
            () -> tr(awaitingSave ? "settings_saving" : "settings_save"), this::save).radius(4f).fontSize(6.8f);

    public ElasticDemandSettingsPage() {
        fillModel(MarketTiers.defaults(), MarketTiers.defaultPurchase());
        visitMode = MarketTiers.VisitMode.TELEPORT;
    }

    @Override
    public void init(AddonPageHost host) {
        this.host = host;
        inputs.clear();
        loadingInputs = true;
        try {
            for (int t = 0; t < MarketTiers.COUNT; t++) {
                for (int f = 0; f < VALUES; f++) {
                    final int tier = t;
                    final int column = f;
                    SkiaTextField box = new SkiaTextField(host.screen(), host.font(), 18);
                    box.fontSize(7.4f).placeholder("0").setClearable(false);
                    box.setValue(model[t][f] == null ? "" : model[t][f]);
                    box.onChange(value -> {
                        model[tier][column] = value;
                        if (!loadingInputs) {
                            dirty = true;
                            status = "";
                            tone = TONE_NEUTRAL;
                        }
                    });
                    host.registerInput(box.editBox());
                    fields[t][f] = box;
                    inputs.add(box);
                }
            }
            for (int q = 0; q < quotaFields.length; q++) {
                final int slot = q;
                SkiaTextField box = new SkiaTextField(host.screen(), host.font(), 18);
                box.fontSize(7.4f).placeholder("0").setClearable(false);
                box.setValue(quotaModel[q] == null ? "" : quotaModel[q]);
                box.onChange(value -> {
                    quotaModel[slot] = value;
                    if (!loadingInputs) {
                        dirty = true;
                        status = "";
                        tone = TONE_NEUTRAL;
                    }
                });
                host.registerInput(box.editBox());
                quotaFields[q] = box;
                inputs.add(box);
            }
        } finally {
            loadingInputs = false;
        }
        for (Button button : buttons()) button.visible(true);
        loadedOnce = false;
        seenVersion = ClientMarketConfig.version();
        if (!awaitingSave) requestConfig();
    }

    private void requestConfig() {
        PacketDistributor.sendToServer(new MarketConfigPayload("get", ""));
    }

    private void reloadFromServer() {
        if (awaitingSave || host == null) return;
        loadedOnce = false;
        dirty = false;
        status = "";
        tone = TONE_NEUTRAL;
        seenVersion = ClientMarketConfig.version();
        requestConfig();
    }

    private void restoreDefaults() {
        if (awaitingSave) return;
        fillModel(MarketTiers.defaults(), MarketTiers.defaultPurchase());
        visitMode = MarketTiers.VisitMode.TELEPORT;
        loadingInputs = true;
        try {
            for (int t = 0; t < MarketTiers.COUNT; t++) {
                for (int f = 0; f < VALUES; f++) {
                    if (fields[t][f] != null) fields[t][f].setValue(model[t][f]);
                }
            }
            for (int q = 0; q < quotaFields.length; q++) {
                if (quotaFields[q] != null) quotaFields[q].setValue(quotaModel[q]);
            }
        } finally {
            loadingInputs = false;
        }
        dirty = true;
        setStatus(tr("settings_defaults_local"), TONE_WARN);
    }

    private void fillModel(List<MarketTiers.Tier> source, MarketTiers.Purchase quota) {
        for (MarketTiers.Tier tier : source) {
            int t = tier.tier() - 1;
            if (t < 0 || t >= MarketTiers.COUNT) continue;
            model[t][0] = Long.toString(tier.startPrice());
            model[t][1] = Integer.toString(tier.floorPercent());
            model[t][2] = Integer.toString(tier.ceilPercent());
        }
        quotaModel[0] = Integer.toString(quota.dailyGrant());
        quotaModel[1] = Integer.toString(quota.cap());
    }

    private void applyJson(String json) {
        MarketTiers.Policy parsed = MarketTiers.parsePolicy(json);
        visitMode = parsed.visitMode();
        loadingInputs = true;
        try {
            for (MarketTiers.Tier tier : parsed.tiers()) {
                int t = tier.tier() - 1;
                if (t < 0 || t >= MarketTiers.COUNT) continue;
                model[t][0] = Long.toString(tier.startPrice());
                model[t][1] = Integer.toString(tier.floorPercent());
                model[t][2] = Integer.toString(tier.ceilPercent());
                for (int f = 0; f < VALUES; f++) {
                    if (fields[t][f] != null) fields[t][f].setValue(model[t][f]);
                }
            }
            quotaModel[0] = Integer.toString(parsed.purchase().dailyGrant());
            quotaModel[1] = Integer.toString(parsed.purchase().cap());
            for (int q = 0; q < quotaFields.length; q++) {
                if (quotaFields[q] != null) quotaFields[q].setValue(quotaModel[q]);
            }
        } finally {
            loadingInputs = false;
        }
    }

    /** Reads the form strictly through the same validator the server uses. */
    private MarketTiers.Policy readPolicy() {
        JsonObject root = new JsonObject();
        JsonArray array = new JsonArray();
        for (int t = 0; t < MarketTiers.COUNT; t++) {
            JsonObject row = new JsonObject();
            row.addProperty("tier", t + 1);
            for (int f = 0; f < VALUES; f++) {
                String value = fields[t][f] == null ? model[t][f] : fields[t][f].value();
                row.addProperty(KEYS[f], value == null ? "" : value.trim());
            }
            array.add(row);
        }
        root.add("tiers", array);
        JsonObject quota = new JsonObject();
        String[] quotaKeys = {"daily_grant", "cap"};
        for (int q = 0; q < quotaKeys.length; q++) {
            String value = quotaFields[q] == null ? quotaModel[q] : quotaFields[q].value();
            quota.addProperty(quotaKeys[q], value == null ? "" : value.trim());
        }
        root.add("purchase", quota);
        root.addProperty("visit_mode", visitMode.id());
        return MarketTiers.parsePolicy(root.toString());
    }

    private void save() {
        if (awaitingSave || host == null) return;
        String json;
        try {
            MarketTiers.Policy policy = readPolicy();
            json = MarketTiers.serialize(policy.tiers(), policy.purchase(), policy.visitMode());
        } catch (IllegalArgumentException invalid) {
            setStatus(tr("settings_invalid", invalid.getMessage()), TONE_ERROR);
            return;
        }
        awaitingSave = true;
        setStatus("", TONE_NEUTRAL);
        PacketDistributor.sendToServer(new MarketConfigPayload("save", json));
    }

    private void syncFromState() {
        long version = ClientMarketConfig.version();
        if (version == seenVersion) return;
        seenVersion = version;
        if (awaitingSave) {
            awaitingSave = false;
            if (ClientMarketConfig.ok()) {
                try {
                    applyJson(ClientMarketConfig.json());
                    loadedOnce = true;
                    dirty = false;
                    setStatus(tr("settings_saved"), TONE_OK);
                } catch (IllegalArgumentException unexpected) {
                    setStatus(tr("settings_failed"), TONE_ERROR);
                }
            } else {
                setStatus(ClientMarketConfig.message().isBlank() ? tr("settings_failed") : ClientMarketConfig.message(), TONE_ERROR);
            }
            return;
        }
        if (!loadedOnce && ClientMarketConfig.received()) {
            loadedOnce = true;
            if (ClientMarketConfig.ok()) {
                try {
                    applyJson(ClientMarketConfig.json());
                    dirty = false;
                    status = "";
                    tone = TONE_NEUTRAL;
                } catch (IllegalArgumentException unexpected) {
                    setStatus(tr("settings_failed"), TONE_ERROR);
                }
            } else {
                setStatus(ClientMarketConfig.message().isBlank() ? tr("settings_failed") : ClientMarketConfig.message(), TONE_ERROR);
            }
        }
    }

    private void setStatus(String text, int newTone) {
        status = text == null ? "" : text;
        tone = newTone;
    }

    @Override
    public void render(Canvas canvas, AddonFrame frame) {
        syncFromState();
        float x = frame.x();
        float y = frame.y();
        float w = frame.w();
        float h = frame.h();
        float mx = frame.mouseX();
        float my = frame.mouseY();
        float dt = frame.dtMs();

        Draw.fill(canvas, x, y, w, h, 0f, IOStyle.CONTENT);
        float pad = 10f;
        float titleX = x + pad + 8f;
        Draw.fill(canvas, x + pad, y + 7f, 3f, 15f, 1.5f, IOStyle.BLUE);
        Text.drawLine(canvas, tr("settings_title"), ShopTheme.bold(), 11.5f, IOStyle.TEXT, titleX, y + 14.5f, Math.max(20f, w - 2f * pad - 70f), Text.Align.LEFT);
        Text.drawLine(canvas, tr("settings_subtitle"), ShopTheme.regular(), 6.4f, IOStyle.TEXT_2, titleX, y + 25f, Math.max(20f, w - 2f * pad - 8f), Text.Align.LEFT);

        String badge = tr("settings_live_badge");
        float badgeTextW = Text.width(badge, ShopTheme.bold(), 6.0f);
        float badgeW = badgeTextW + 15f;
        float badgeX = x + w - pad - badgeW;
        if (badgeX > titleX + 100f) {
            Draw.fill(canvas, badgeX, y + 8f, badgeW, 13f, 6.5f, IOStyle.BLUE_TINT);
            Draw.fill(canvas, badgeX + 5.5f, y + 12.7f, 3.2f, 3.2f, 1.6f, IOStyle.GREEN);
            Text.drawLine(canvas, badge, ShopTheme.bold(), 6.0f, IOStyle.TEXT, badgeX + 11f, y + 14.2f, badgeW - 13f, Text.Align.LEFT);
        }

        float tableX = x + pad;
        float tableW = Math.max(120f, w - 2f * pad);
        float tableY = y + 34f;
        float footerH = 30f;
        float tableBottom = y + h - footerH;
        float tableH = tableBottom - tableY;
        boolean stackQuota = tableW < 520f;
        visitTeleportX = visitTeleportY = visitTeleportW = visitTeleportH = 0f;
        visitCoordsX = visitCoordsY = visitCoordsW = visitCoordsH = 0f;
        boolean compact = frame.w() < 330f || tableH < (stackQuota ? 260f : 228f);
        if (compact) {
            for (SkiaTextField box : inputs) box.visible(false);
            for (Button button : buttons()) button.visible(false);
            Text.drawLine(canvas, tr("settings_compact"), ShopTheme.regular(), 6.6f, IOStyle.TEXT_2, x + pad, y + h - 16f, w - 2f * pad, Text.Align.LEFT);
            return;
        }

        float inset = 12f;
        float contentX = tableX + inset;
        float contentW = tableW - 2f * inset;
        boolean editable = loadedOnce && !awaitingSave;

        // ---- one shared allowance for every grade -------------------------------------------
        float gapY = 7f;
        float policyH = stackQuota ? 70f : Math.max(46f, Math.min(58f, tableH * 0.18f));
        Draw.fill(canvas, tableX, tableY, tableW, policyH, 6f, IOStyle.CARD);
        Draw.stroke(canvas, tableX, tableY, tableW, policyH, 6f, 1f, IOStyle.BORDER_DIM);
        Draw.fill(canvas, tableX + 11f, tableY + policyH / 2f - 9f, 2.8f, 18f, 1.4f, IOStyle.BLUE);

        float quotaTitleX = tableX + 22f;
        String quotaTitle = tr("settings_quota_title");
        String quotaNote = tr("settings_quota_note");
        String dailyLabel = tr("settings_quota_daily");
        String capLabel = tr("settings_quota_cap");
        float labelFont = 6.1f;
        float dailyLabelW = Text.width(dailyLabel, ShopTheme.bold(), labelFont);
        float capLabelW = Text.width(capLabel, ShopTheme.bold(), labelFont);
        float quotaFieldW = Math.max(64f, Math.min(88f, tableW * 0.112f));
        float fieldH = 18f;
        if (stackQuota) {
            Text.drawLine(canvas, quotaTitle, ShopTheme.bold(), 8.4f, IOStyle.TEXT, quotaTitleX, tableY + 15f, Math.max(30f, tableW - 34f), Text.Align.LEFT);
            Text.drawLine(canvas, quotaNote, ShopTheme.regular(), 6.0f, IOStyle.TEXT_2, quotaTitleX, tableY + 27.5f, Math.max(30f, tableW - 34f), Text.Align.LEFT);
            float fieldY = tableY + 41f;
            float groupGap = 22f;
            float label1X = tableX + 22f;
            float field1X = label1X + dailyLabelW + 5f;
            float label2X = field1X + quotaFieldW + groupGap;
            float field2X = label2X + capLabelW + 5f;
            float labelCy = fieldY + fieldH / 2f;
            Text.drawLine(canvas, dailyLabel, ShopTheme.bold(), labelFont, IOStyle.TEXT_2, label1X, labelCy, dailyLabelW + 2f, Text.Align.LEFT);
            Text.drawLine(canvas, capLabel, ShopTheme.bold(), labelFont, IOStyle.TEXT_2, label2X, labelCy, capLabelW + 2f, Text.Align.LEFT);
            renderQuotaField(canvas, 0, field1X, fieldY, quotaFieldW, fieldH, mx, my, dt, editable);
            renderQuotaField(canvas, 1, field2X, fieldY, quotaFieldW, fieldH, mx, my, dt, editable);
        } else {
            float midY = tableY + policyH / 2f;
            float fieldY = midY - fieldH / 2f;
            float field2X = tableX + tableW - inset - quotaFieldW;
            float label2X = field2X - 5f - capLabelW;
            float field1X = label2X - 22f - quotaFieldW;
            float label1X = field1X - 5f - dailyLabelW;
            float textW = Math.max(30f, label1X - 12f - quotaTitleX);
            Text.drawLine(canvas, quotaTitle, ShopTheme.bold(), 8.4f, IOStyle.TEXT, quotaTitleX, midY - 6.5f, textW, Text.Align.LEFT);
            Text.drawLine(canvas, quotaNote, ShopTheme.regular(), 6.0f, IOStyle.TEXT_2, quotaTitleX, midY + 6.5f, textW, Text.Align.LEFT);
            Text.drawLine(canvas, dailyLabel, ShopTheme.bold(), labelFont, IOStyle.TEXT_2, label1X, midY, dailyLabelW + 2f, Text.Align.LEFT);
            Text.drawLine(canvas, capLabel, ShopTheme.bold(), labelFont, IOStyle.TEXT_2, label2X, midY, capLabelW + 2f, Text.Align.LEFT);
            renderQuotaField(canvas, 0, field1X, fieldY, quotaFieldW, fieldH, mx, my, dt, editable);
            renderQuotaField(canvas, 1, field2X, fieldY, quotaFieldW, fieldH, mx, my, dt, editable);
        }

        // ---- how a visitor reaches the owner's market ----------------------------------------
        float visitY = tableY + policyH + gapY;
        float visitH = stackQuota ? 54f : 44f;
        Draw.fill(canvas, tableX, visitY, tableW, visitH, 6f, IOStyle.CARD);
        Draw.stroke(canvas, tableX, visitY, tableW, visitH, 6f, 1f, IOStyle.BORDER_DIM);
        Draw.fill(canvas, tableX + 11f, visitY + visitH / 2f - 9f, 2.8f, 18f, 1.4f, IOStyle.ORANGE);
        String visitTitle = tr("settings_visit_title");
        String visitNote = tr("settings_visit_note");
        String teleportLabel = tr("settings_visit_teleport");
        String coordsLabel = tr("settings_visit_coordinates");
        float modeFont = 6.2f;
        float teleportW = Math.max(74f, Text.width(teleportLabel, ShopTheme.bold(), modeFont) + 22f);
        float coordsW = Math.max(74f, Text.width(coordsLabel, ShopTheme.bold(), modeFont) + 22f);
        float optionH = stackQuota ? 18f : 20f;
        float segX;
        float segY;
        if (stackQuota) {
            Text.drawLine(canvas, visitTitle, ShopTheme.bold(), 8.4f, IOStyle.TEXT, quotaTitleX, visitY + 13.5f,
                    Math.max(30f, tableW - 34f), Text.Align.LEFT);
            Text.drawLine(canvas, visitNote, ShopTheme.regular(), 6.0f, IOStyle.TEXT_2, quotaTitleX, visitY + 25f,
                    Math.max(30f, tableW - 34f), Text.Align.LEFT);
            float total = teleportW + coordsW;
            segX = tableX + Math.max(22f, (tableW - total) / 2f);
            segY = visitY + 31.5f;
        } else {
            float midY = visitY + visitH / 2f;
            float total = teleportW + coordsW;
            segX = tableX + tableW - inset - total;
            segY = midY - optionH / 2f;
            float textW = Math.max(30f, segX - 12f - quotaTitleX);
            Text.drawLine(canvas, visitTitle, ShopTheme.bold(), 8.4f, IOStyle.TEXT, quotaTitleX, midY - 6.5f,
                    textW, Text.Align.LEFT);
            Text.drawLine(canvas, visitNote, ShopTheme.regular(), 6.0f, IOStyle.TEXT_2, quotaTitleX, midY + 6.5f,
                    textW, Text.Align.LEFT);
        }
        Draw.fill(canvas, segX, segY, teleportW + coordsW, optionH, optionH / 2f, IOStyle.FIELD_BG);
        Draw.stroke(canvas, segX, segY, teleportW + coordsW, optionH, optionH / 2f, 0.8f, IOStyle.BORDER_DIM);
        boolean teleportOn = visitMode == MarketTiers.VisitMode.TELEPORT;
        boolean teleportHover = editable && inside(mx, my, segX, segY, teleportW, optionH);
        boolean coordsHover = editable && inside(mx, my, segX + teleportW, segY, coordsW, optionH);
        if (teleportOn) {
            Draw.fill(canvas, segX + 1f, segY + 1f, teleportW - (coordsLabel.isEmpty() ? 2f : 1f), optionH - 2f,
                    (optionH - 2f) / 2f, IOStyle.BLUE);
        } else if (teleportHover) {
            Draw.fill(canvas, segX + 1f, segY + 1f, teleportW - 1f, optionH - 2f, (optionH - 2f) / 2f, IOStyle.ROW_HOVER);
        }
        if (!teleportOn) {
            Draw.fill(canvas, segX + teleportW, segY + 1f, coordsW - 1f, optionH - 2f, (optionH - 2f) / 2f, IOStyle.BLUE);
        } else if (coordsHover) {
            Draw.fill(canvas, segX + teleportW, segY + 1f, coordsW - 1f, optionH - 2f, (optionH - 2f) / 2f, IOStyle.ROW_HOVER);
        }
        int teleportText = teleportOn ? IOStyle.TEXT : (teleportHover ? IOStyle.TEXT : IOStyle.TEXT_2);
        int coordsText = !teleportOn ? IOStyle.TEXT : (coordsHover ? IOStyle.TEXT : IOStyle.TEXT_2);
        Text.drawLine(canvas, teleportLabel, ShopTheme.bold(), modeFont, teleportOn ? 0xFFFFFFFF : teleportText,
                segX, segY + optionH / 2f - 0.15f, teleportW, Text.Align.CENTER);
        Text.drawLine(canvas, coordsLabel, ShopTheme.bold(), modeFont, !teleportOn ? 0xFFFFFFFF : coordsText,
                segX + teleportW, segY + optionH / 2f - 0.15f, coordsW, Text.Align.CENTER);
        visitTeleportX = segX;
        visitTeleportY = segY;
        visitTeleportW = teleportW;
        visitTeleportH = optionH;
        visitCoordsX = segX + teleportW;
        visitCoordsY = segY;
        visitCoordsW = coordsW;
        visitCoordsH = optionH;

        // ---- price grades -------------------------------------------------------------------
        float tableCardY = visitY + visitH + gapY;
        float tiersH = tableBottom - tableCardY;
        Draw.fill(canvas, tableX, tableCardY, tableW, tiersH, 6f, IOStyle.CARD);
        Draw.stroke(canvas, tableX, tableCardY, tableW, tiersH, 6f, 1f, IOStyle.BORDER_DIM);

        float gap = 6f;
        float[] widths = {contentW * 0.185f, contentW * 0.140f, contentW * 0.125f, contentW * 0.125f};
        float[] cols = new float[5];
        cols[0] = contentX;
        for (int i = 1; i < 4; i++) cols[i] = cols[i - 1] + widths[i - 1] + gap;
        cols[4] = cols[3] + widths[3] + gap;
        float previewW = Math.max(20f, contentX + contentW - cols[4]);

        float headH = 24f;
        float headCy = tableCardY + headH / 2f;
        Text.drawLine(canvas, tr("settings_col_tier"), ShopTheme.regular(), 6.3f, IOStyle.TEXT_2, cols[0], headCy, widths[0], Text.Align.LEFT);
        String[] headers = {"settings_col_start", "settings_col_floor", "settings_col_ceil"};
        for (int i = 0; i < headers.length; i++) {
            Text.drawLine(canvas, tr(headers[i]), ShopTheme.regular(), 6.3f, IOStyle.TEXT_2, cols[i + 1], headCy, widths[i + 1], Text.Align.CENTER);
        }
        Text.drawLine(canvas, tr("settings_col_preview"), ShopTheme.regular(), 6.3f, IOStyle.TEXT_2, cols[4], headCy, previewW, Text.Align.LEFT);
        Draw.fill(canvas, tableX + inset, tableCardY + headH - 0.5f, contentW, 0.8f, 0f, IOStyle.HAIR);

        List<MarketTiers.Tier> preview = null;
        try {
            preview = readPolicy().tiers();
        } catch (IllegalArgumentException ignored) {
            // Incomplete input simply dims the live preview until all fields are valid.
        }
        float rowsTop = tableCardY + headH;
        float rowH = (tiersH - headH) / MarketTiers.COUNT;
        int[] accents = {IOStyle.GREEN, IOStyle.ORANGE, IOStyle.EPIC};
        String currency = ClientMarketState.currency();
        if (currency == null || currency.isBlank()) currency = tr("settings_currency_fallback");

        for (int t = 0; t < MarketTiers.COUNT; t++) {
            float rowTop = rowsTop + t * rowH;
            float rowCy = rowTop + rowH / 2f;
            boolean rowHover = mx >= tableX + 4f && mx < tableX + tableW - 4f && my >= rowTop && my < rowTop + rowH;
            if (rowHover) Draw.fill(canvas, tableX + 4f, rowTop + 2f, tableW - 8f, rowH - 4f, 4f, IOStyle.ROW_HOVER);

            int accent = accents[t];
            Draw.fill(canvas, cols[0], rowCy - 13f, 2.6f, 26f, 1.3f, accent);
            Text.drawLine(canvas, tr("settings_tier_" + (t + 1)), ShopTheme.bold(), 8.0f, IOStyle.TEXT, cols[0] + 9f, rowCy - 5.5f, widths[0] - 10f, Text.Align.LEFT);
            Text.drawLine(canvas, tr("settings_tier_sub_" + (t + 1)), ShopTheme.regular(), 6.0f, accent, cols[0] + 9f, rowCy + 5.5f, widths[0] - 10f, Text.Align.LEFT);

            for (int f = 0; f < VALUES; f++) {
                SkiaTextField box = fields[t][f];
                if (box == null) continue;
                box.bounds(cols[f + 1], rowCy - 8.5f, widths[f + 1], 17f);
                box.visible(true);
                box.enabled(editable);
                box.render(canvas, mx, my, dt);
            }

            if (preview != null && t < preview.size()) {
                MarketTiers.Tier tier = preview.get(t);
                Text.drawLine(canvas, tr("settings_price_range", format(tier.minPrice()), format(tier.maxPrice()), currency),
                        ShopTheme.bold(), 6.4f, IOStyle.TEXT, cols[4], rowCy - 5.5f, previewW, Text.Align.LEFT);
                Text.drawLine(canvas, tr("settings_preview_note", format(tier.startPrice()), tr("volatility_" + tier.volatilityId())),
                        ShopTheme.regular(), 5.9f, IOStyle.TEXT_2, cols[4], rowCy + 5.5f, previewW, Text.Align.LEFT);
            } else {
                Text.drawLine(canvas, "--", ShopTheme.bold(), 6.8f, IOStyle.TEXT_3, cols[4], rowCy - 5.5f, previewW, Text.Align.LEFT);
                Text.drawLine(canvas, tr("settings_preview_invalid"), ShopTheme.regular(), 5.9f, IOStyle.ORANGE, cols[4], rowCy + 5.5f, previewW, Text.Align.LEFT);
            }
            if (t < MarketTiers.COUNT - 1) Draw.fill(canvas, tableX + inset, rowTop + rowH - 0.4f, contentW, 0.8f, 0f, IOStyle.HAIR);
        }

        float footerTop = y + h - footerH;
        Draw.fill(canvas, x + pad, footerTop, w - 2f * pad, 0.8f, 0f, IOStyle.HAIR);

        float bh = 20f;
        float by = y + h - 25f;
        float bGap = 6f;
        boolean canEdit = editable;
        saveButton.enabled(canEdit);
        resetButton.enabled(canEdit);
        reloadButton.enabled(!awaitingSave);
        float saveW = Math.max(84f, Text.width(tr(awaitingSave ? "settings_saving" : "settings_save"), ShopTheme.bold(), 6.8f) + 28f);
        float resetW = Math.max(58f, Text.width(tr("settings_reset"), ShopTheme.bold(), 6.6f) + 22f);
        float reloadW = Math.max(58f, Text.width(tr("settings_reload"), ShopTheme.bold(), 6.6f) + 22f);
        float saveX = x + w - pad - saveW;
        float resetX = saveX - bGap - resetW;
        float reloadX = resetX - bGap - reloadW;
        reloadButton.bounds(reloadX, by, reloadW, bh).visible(true).render(canvas, mx, my, dt);
        resetButton.bounds(resetX, by, resetW, bh).visible(true).render(canvas, mx, my, dt);
        saveButton.bounds(saveX, by, saveW, bh).visible(true).render(canvas, mx, my, dt);

        String message = status;
        int messageColor;
        if (awaitingSave) {
            message = tr("settings_saving");
            messageColor = IOStyle.ORANGE;
        } else if (!loadedOnce) {
            message = tr("settings_loading");
            messageColor = IOStyle.TEXT_2;
        } else if (message.isEmpty()) {
            message = tr("settings_hint");
            messageColor = IOStyle.TEXT_2;
        } else {
            messageColor = tone == TONE_OK ? IOStyle.GREEN : tone == TONE_ERROR ? IOStyle.RED : tone == TONE_WARN ? IOStyle.ORANGE : IOStyle.TEXT_2;
        }
        float statusW = Math.max(10f, reloadX - bGap - (x + pad));
        Text.drawLine(canvas, message, ShopTheme.regular(), 6.5f, messageColor, x + pad, by + bh / 2f - 0.2f, statusW, Text.Align.LEFT);
    }

    private void renderQuotaField(Canvas canvas, int slot, float fieldX, float fieldY, float fieldW,
                                  float fieldH, float mx, float my, float dt, boolean editable) {
        SkiaTextField box = quotaFields[slot];
        if (box == null) return;
        box.bounds(fieldX, fieldY, fieldW, fieldH);
        box.visible(true);
        box.enabled(editable);
        box.render(canvas, mx, my, dt);
    }

    @Override
    public boolean mouseClicked(AddonFrame frame, double mouseX, double mouseY, int button) {
        if (button != 0) return false;
        for (SkiaTextField box : inputs) {
            if (box.isVisible() && box.mouseClicked(mouseX, mouseY, button)) return true;
        }
        blurInputs();
        if (loadedOnce && !awaitingSave) {
            if (inside(mouseX, mouseY, visitTeleportX, visitTeleportY, visitTeleportW, visitTeleportH)) {
                selectVisitMode(MarketTiers.VisitMode.TELEPORT);
                return true;
            }
            if (inside(mouseX, mouseY, visitCoordsX, visitCoordsY, visitCoordsW, visitCoordsH)) {
                selectVisitMode(MarketTiers.VisitMode.COORDINATES);
                return true;
            }
        }
        for (Button buttonWidget : buttons()) {
            if (buttonWidget.isVisible() && buttonWidget.mouseClicked(mouseX, mouseY, button)) return true;
        }
        return false;
    }

    private void selectVisitMode(MarketTiers.VisitMode mode) {
        if (visitMode == mode) return;
        visitMode = mode;
        dirty = true;
        status = "";
        tone = TONE_NEUTRAL;
    }

    private static boolean inside(double mx, double my, float x, float y, float w, float h) {
        return w > 0f && h > 0f && mx >= x && mx < x + w && my >= y && my < y + h;
    }

    @Override
    public void clickedOutside() {
        blurInputs();
        for (Button button : buttons()) button.cancelPress();
    }

    @Override
    public boolean mouseDragged(AddonFrame frame, double mouseX, double mouseY, int button, double dragX, double dragY) {
        for (SkiaTextField box : inputs) {
            if (box.isVisible() && box.mouseDragged(mouseX, mouseY, button, dragX, dragY)) return true;
        }
        return false;
    }

    @Override
    public boolean mouseReleased(AddonFrame frame, double mouseX, double mouseY, int button) {
        boolean handled = false;
        for (SkiaTextField box : inputs) {
            if (box.isVisible() && box.mouseReleased(mouseX, mouseY, button)) handled = true;
        }
        for (Button buttonWidget : buttons()) {
            if (buttonWidget.isVisible() && buttonWidget.mouseReleased(mouseX, mouseY, button)) handled = true;
        }
        return handled;
    }

    @Override
    public void cancelInput() {
        blurInputs();
        for (Button button : buttons()) button.cancelPress();
    }

    @Override
    public boolean isInputFocused() {
        for (SkiaTextField box : inputs) if (box.isFocused()) return true;
        return false;
    }

    private void blurInputs() {
        for (SkiaTextField box : inputs) {
            box.blur();
            box.visible(false);
        }
    }

    /** True after the administrator changed something that is not yet saved. */
    public boolean hasUnsavedChanges() {
        return dirty || awaitingSave;
    }

    private Button[] buttons() {
        return new Button[]{reloadButton, resetButton, saveButton};
    }

    private static String format(long value) {
        return String.format(Locale.ROOT, "%,d", value);
    }

    private static String tr(String key, Object... args) {
        return Component.translatable("ui.module_shop_elastic_demand." + key, args).getString();
    }
}
