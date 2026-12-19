package cn.autoforged.module_shop_elastic_demand.server;

import cn.autoforged.module_shop_elastic_demand.block.ElasticMarketCrateBlock;
import cn.autoforged.module_shop_elastic_demand.block.ElasticMarketCrateBlockEntity;
import com.mojang.brigadier.CommandDispatcher;
import java.nio.file.Path;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

public final class MarketEvents {
    private MarketEvents() {
    }

    public static void onServerStarted(ServerStartedEvent event) {
        MarketService.resetViews();
        Path catalog = FMLPaths.CONFIGDIR.get().resolve("module_shop_elastic_demand").resolve("items.json");
        ElasticCatalog.loadOrCreate(catalog);
        MinecraftServer server = event.getServer();
        ElasticMarketSavedData data = ElasticMarketSavedData.get(server);
        data.reconcile(ElasticCatalog.all(), ElasticMarketSavedData.dayOf(server));
        MarketService.publishToAll(server, "");
    }

    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        ElasticMarketSavedData data = ElasticMarketSavedData.get(server);
        long today = ElasticMarketSavedData.dayOf(server);
        if (data.advanceToDay(ElasticCatalog.all(), today)) {
            MarketService.publishToAll(server, "");
        }
    }

    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            MarketService.onLogin(player);
        }
    }

    /** Only the player who placed a crate may break it; visitors can trade but not dismantle it. */
    public static void onBlockBreak(BlockEvent.BreakEvent event) {
        BlockState state = event.getState();
        if (!(state.getBlock() instanceof ElasticMarketCrateBlock)) return;
        BlockPos pos = event.getPos();
        if (state.getValue(ElasticMarketCrateBlock.PART) == ElasticMarketCrateBlock.CratePart.SECONDARY) {
            pos = pos.relative(ElasticMarketCrateBlock.partnerDirection(state.getValue(ElasticMarketCrateBlock.FACING),
                    ElasticMarketCrateBlock.CratePart.SECONDARY));
        }
        if (event.getLevel().getBlockEntity(pos) instanceof ElasticMarketCrateBlockEntity crate
                && crate.getOwnerUuid() != null && !crate.isOwnedBy(event.getPlayer().getUUID())) {
            event.setCanceled(true);
        }
    }

    public static void onRegisterCommands(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(Commands.literal("elasticdemand")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("reload").executes(context -> reload(context.getSource()))));
    }

    private static int reload(CommandSourceStack source) {
        ElasticCatalog.reload();
        MinecraftServer server = source.getServer();
        ElasticMarketSavedData data = ElasticMarketSavedData.get(server);
        data.reconcile(ElasticCatalog.all(), ElasticMarketSavedData.dayOf(server));
        MarketService.publishToAll(server, "");
        int count = ElasticCatalog.all().size();
        source.sendSuccess(() -> Component.literal("弹性需求物资配置已重载：" + count + " 项"), true);
        return count;
    }
}
