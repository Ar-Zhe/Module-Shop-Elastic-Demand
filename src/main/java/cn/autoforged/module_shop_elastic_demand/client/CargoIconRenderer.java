package cn.autoforged.module_shop_elastic_demand.client;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/** Draws the wiki's standalone cargo PNGs directly; cargo goods are not Minecraft item models. */
final class CargoIconRenderer {
    private static final Map<String, ResourceLocation> TEXTURES = new ConcurrentHashMap<>();

    private CargoIconRenderer() {
    }

    static void blit(GuiGraphics graphics, String icon, int x, int y, int size) {
        if (icon == null || icon.isBlank() || size <= 0) return;
        ResourceLocation texture = TEXTURES.computeIfAbsent(icon, CargoIconRenderer::textureId);
        // Keep the destination size independent from the source region: using the 10-arg
        // overload here sampled only the top-left `size` pixels of the 256x256 icon.
        graphics.blit(texture, x, y, size, size, 0.0F, 0.0F, 256, 256, 256, 256);
    }

    private static ResourceLocation textureId(String icon) {
        ResourceLocation id = ResourceLocation.tryParse(icon);
        if (id == null) id = ResourceLocation.fromNamespaceAndPath("module_shop_elastic_demand", "item/missing");
        String path = id.getPath();
        if (!path.startsWith("textures/")) path = "textures/" + path;
        if (!path.endsWith(".png")) path += ".png";
        return ResourceLocation.fromNamespaceAndPath(id.getNamespace(), path);
    }
}
