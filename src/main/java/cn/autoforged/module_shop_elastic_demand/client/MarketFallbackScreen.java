package cn.autoforged.module_shop_elastic_demand.client;

import cn.autoforged.module_shop.api.client.ShopModules;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Last-resort screen handed to Module Shop's addon adapter when the embedded page cannot be shown.
 * The crate's own popup UI is gone; this only explains where to find the market and closes back
 * into the host shop's navigation stack.
 */
public final class MarketFallbackScreen extends Screen {
    public MarketFallbackScreen() {
        super(Component.translatable("ui.module_shop_elastic_demand.title"));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, height / 2 - 14, 0xFFFFFFFF);
        graphics.drawCenteredString(font, Component.translatable("ui.module_shop_elastic_demand.fallback_hint"),
                width / 2, height / 2 + 4, 0xFFC8D2CE);
    }

    @Override
    public void onClose() {
        ShopModules.back();
    }
}
