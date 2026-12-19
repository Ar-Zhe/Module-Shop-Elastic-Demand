package cn.autoforged.module_shop_elastic_demand.client;

import cn.autoforged.module_shop_elastic_demand.block.ElasticMarketCrateBlock;
import cn.autoforged.module_shop_elastic_demand.block.ElasticMarketCrateBlockEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** Draws the owner's holographic avatar and name floating above the owned crate. */
public final class ElasticMarketCrateRenderer implements BlockEntityRenderer<ElasticMarketCrateBlockEntity> {
    private static final float SHOW_DISTANCE = 10.0F;
    private static final float FADE_END_DISTANCE = 16.0F;
    private static final float PIXEL = 0.024F;
    private static final int FACE_SPAN = 10;

    @Override
    public void render(ElasticMarketCrateBlockEntity crate, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        UUID owner = crate.getOwnerUuid();
        if (owner == null || crate.getLevel() == null) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null) return;

        BlockState state = crate.getBlockState();
        if (!(state.getBlock() instanceof ElasticMarketCrateBlock)
                || state.getValue(ElasticMarketCrateBlock.PART) != ElasticMarketCrateBlock.CratePart.MAIN) {
            return;
        }
        Direction partner = ElasticMarketCrateBlock.partnerDirection(state.getValue(ElasticMarketCrateBlock.FACING),
                ElasticMarketCrateBlock.CratePart.MAIN);
        float centerX = crate.getBlockPos().getX() + 0.5F + partner.getStepX() * 0.5F;
        float centerZ = crate.getBlockPos().getZ() + 0.5F + partner.getStepZ() * 0.5F;

        Vec3 camera = minecraft.gameRenderer.getMainCamera().getPosition();
        double dx = camera.x - centerX;
        double dz = camera.z - centerZ;
        double distance = Math.sqrt(dx * dx + dz * dz);
        if (distance > FADE_END_DISTANCE) return;
        float fade = distance <= SHOW_DISTANCE ? 1.0F : (float) ((FADE_END_DISTANCE - distance) / (FADE_END_DISTANCE - SHOW_DISTANCE));
        fade = Math.max(0.0F, Math.min(1.0F, fade));

        long gameTime = crate.getLevel().getGameTime();
        float time = gameTime + partialTick;
        float u = owner.hashCode() & 0xFFFF;
        float bob = (float) Math.sin(time * 0.065F + u * 0.01F) * 0.035F;
        float breathing = 0.93F + 0.07F * (float) Math.sin(time * 0.085F + u * 0.017F);
        float alpha = fade * breathing;
        if (alpha <= 0.01F) return;

        String playerName = crate.getOwnerName();
        if (playerName == null || playerName.isBlank()) playerName = owner.toString().substring(0, 8);
        if (playerName.length() > 32) playerName = playerName.substring(0, 32);

        PlayerSkin skin = resolveSkin(minecraft, owner);
        ResourceLocation texture = skin.texture();

        poseStack.pushPose();
        // The dispatcher has already translated the pose stack to this block entity's position,
        // so only the offset from the main half to the centre of the two-block crate goes here.
        poseStack.translate(0.5F + partner.getStepX() * 0.5F, 1.42F + bob, 0.5F + partner.getStepZ() * 0.5F);
        Quaternionf rotation = minecraft.gameRenderer.getMainCamera().rotation();
        poseStack.mulPose(rotation);

        // Flat front-face avatar: skin head (8..16) plus the translucent hat overlay (40..48).
        int headAlpha = (int) (alpha * 240.0F);
        poseStack.pushPose();
        poseStack.scale(PIXEL, PIXEL, PIXEL);
        VertexConsumer consumer = bufferSource.getBuffer(RenderType.entityTranslucent(texture));
        float half = FACE_SPAN / 2.0F;
        float bottom = 3.0F;
        float top = bottom + FACE_SPAN;
        quad(consumer, poseStack, -half, bottom, half, top, headAlpha, 8.0F / 64.0F, 16.0F / 64.0F, 8.0F / 64.0F, 16.0F / 64.0F, 0.0F);
        float hatHalf = half + 0.45F;
        quad(consumer, poseStack, -hatHalf, bottom - 0.45F, hatHalf, top + 0.45F, headAlpha,
                40.0F / 64.0F, 48.0F / 64.0F, 8.0F / 64.0F, 16.0F / 64.0F, 0.01F);
        poseStack.popPose();

        // Player id under the avatar: compact dark tag plate with crisp white text.
        Font font = minecraft.font;
        float textScale = 0.0105F;
        poseStack.pushPose();
        poseStack.scale(textScale, -textScale, textScale);
        float textX = -font.width(playerName) / 2.0F;
        float textY = -2.0F;
        int plate = ((int) (alpha * 150.0F) << 24) | 0x0C151C;
        int white = ((int) (alpha * 255.0F) << 24) | 0xFFFFFF;
        // Two passes like the vanilla name tag: a translucent dark backing first, then opaque glyphs.
        // Avoids glyph/background depth fighting and keeps the text readable against bright scenes.
        font.drawInBatch(playerName, textX, textY, plate, false,
                poseStack.last().pose(), bufferSource, Font.DisplayMode.SEE_THROUGH, plate, LightTexture.FULL_BRIGHT);
        font.drawInBatch(playerName, textX, textY, white, false,
                poseStack.last().pose(), bufferSource, Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
        poseStack.popPose();

        poseStack.popPose();
    }

    /**
     * Resolves the skin the same way Module-Shop's personal home page does: from the
     * connection's {@link PlayerInfo} entry for the owner. Building an empty GameProfile
     * has no profile properties, so the skin manager could only return the default skin.
     */
    private static PlayerSkin resolveSkin(Minecraft minecraft, UUID owner) {
        ClientPacketListener connection = minecraft.getConnection();
        PlayerInfo info = connection == null ? null : connection.getPlayerInfo(owner);
        if (info != null) return info.getSkin();
        if (minecraft.player != null && owner.equals(minecraft.player.getUUID())) return minecraft.player.getSkin();
        return DefaultPlayerSkin.get(owner);
    }

    private static void quad(VertexConsumer consumer, PoseStack poseStack, float left, float bottom, float right, float top,
                             int alpha, float uLeft, float uRight, float vTop, float vBottom, float z) {
        PoseStack.Pose pose = poseStack.last();
        consumer.addVertex(pose, left, bottom, z).setColor(255, 255, 255, alpha)
                .setUv(uLeft, vBottom).setOverlay(net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT).setNormal(pose, 0.0F, 0.0F, 1.0F);
        consumer.addVertex(pose, right, bottom, z).setColor(255, 255, 255, alpha)
                .setUv(uRight, vBottom).setOverlay(net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT).setNormal(pose, 0.0F, 0.0F, 1.0F);
        consumer.addVertex(pose, right, top, z).setColor(255, 255, 255, alpha)
                .setUv(uRight, vTop).setOverlay(net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT).setNormal(pose, 0.0F, 0.0F, 1.0F);
        consumer.addVertex(pose, left, top, z).setColor(255, 255, 255, alpha)
                .setUv(uLeft, vTop).setOverlay(net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY)
                .setLight(LightTexture.FULL_BRIGHT).setNormal(pose, 0.0F, 0.0F, 1.0F);
    }

}
