package appeng.playtest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import com.terraformersmc.modmenu.ModMenu;

import dev.isxander.yacl3.api.Option;
import dev.isxander.yacl3.gui.YACLScreen;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;

import appeng.api.networking.pathing.ChannelMode;
import appeng.core.AEConfig;
import appeng.core.AppEng;
import appeng.core.definitions.AEBlocks;
import appeng.hooks.ticking.TickHandler;

public class Ae2ConfigPlaytest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        if (!"config".equals(System.getProperty("ae2.playtest.suite"))) {
            return;
        }

        openConfigScreen(context);
        context.takeScreenshot("config_client");
        context.runOnClient(mc -> screen(mc).tabNavigationBar.selectTab(1, false));
        context.waitTicks(10);
        context.takeScreenshot("config_common");
        context.setScreen(() -> null);

        var commonFile = AEConfig.instance().getCommonSpec().getFile();
        var original = read(commonFile);
        check(original.contains("channels = \"DEFAULT\""), "common config does not contain the default channel mode");
        write(commonFile, original.replace("channels = \"DEFAULT\"", "channels = \"X4\""));
        context.waitFor(mc -> AEConfig.instance().getChannelMode() == ChannelMode.X4, 200);
        write(commonFile, original);
        context.waitFor(mc -> AEConfig.instance().getChannelMode() == ChannelMode.DEFAULT, 200);

        try (TestSingleplayerContext singleplayer = context.worldBuilder()
                .adjustSettings(s -> s.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE))
                .create()) {
            var server = singleplayer.getServer();
            onServer(server, srv -> {
                var level = srv.overworld();
                level.setBlockAndUpdate(new BlockPos(0, level.getMinY() + 4, 0),
                        AEBlocks.CONTROLLER.block().defaultBlockState());
                return null;
            });
            context.waitTicks(40);
            check(gridModes(server).equals(Set.of(ChannelMode.DEFAULT)), "grid did not start in DEFAULT mode");

            setChannelsThroughScreen(context, ChannelMode.INFINITE);
            check(read(commonFile).contains("channels = \"INFINITE\""), "screen did not save the channel mode");
            waitForGridModes(context, server, ChannelMode.INFINITE);

            setChannelsThroughScreen(context, ChannelMode.DEFAULT);
            waitForGridModes(context, server, ChannelMode.DEFAULT);
            context.setScreen(() -> null);
        }

        switchLanguage(context, "ru_ru");
        openConfigScreen(context);
        context.takeScreenshot("config_client_ru_ru");
        context.runOnClient(mc -> screen(mc).tabNavigationBar.selectTab(1, false));
        context.waitTicks(10);
        context.takeScreenshot("config_common_ru_ru");
        context.setScreen(() -> null);
        switchLanguage(context, "en_us");
    }

    private static void switchLanguage(ClientGameTestContext context, String code) {
        var reload = context.computeOnClient(mc -> {
            mc.options.languageCode = code;
            mc.getLanguageManager().setSelected(code);
            return mc.reloadResourcePacks();
        });
        context.waitFor(mc -> reload.isDone() && mc.gui.overlay() == null, 1200);
        context.waitTicks(20);
    }

    private static void openConfigScreen(ClientGameTestContext context) {
        context.setScreen(() -> ModMenu.getConfigScreen(AppEng.MOD_ID, Minecraft.getInstance().gui.screen()));
        context.waitForScreen(YACLScreen.class);
        context.waitTicks(10);
    }

    @SuppressWarnings("unchecked")
    private static void setChannelsThroughScreen(ClientGameTestContext context, ChannelMode mode) {
        openConfigScreen(context);
        context.runOnClient(mc -> {
            var screen = screen(mc);
            var found = new AtomicReference<Option<ChannelMode>>();
            for (var category : screen.config.categories()) {
                for (var group : category.groups()) {
                    for (var option : group.options()) {
                        if (option.name().getContents() instanceof TranslatableContents contents
                                && contents.getKey().equals("ae2.configuration.channels")) {
                            found.set((Option<ChannelMode>) option);
                        }
                    }
                }
            }
            check(found.get() != null, "channels option not found");
            check(found.get().available(), "channels option is not editable in singleplayer");
            found.get().requestSet(mode);
            screen.finishOrSave();
        });
        context.waitTicks(5);
        context.setScreen(() -> null);
    }

    private static void waitForGridModes(ClientGameTestContext context, TestServerContext server,
            ChannelMode mode) {
        for (int i = 0; i < 40; i++) {
            context.waitTicks(5);
            if (gridModes(server).equals(Set.of(mode))) {
                return;
            }
        }
        throw new AssertionError("grids did not switch to " + mode + ": " + gridModes(server));
    }

    private static Set<ChannelMode> gridModes(TestServerContext server) {
        return onServer(server, srv -> {
            var modes = new HashSet<ChannelMode>();
            for (var grid : TickHandler.instance().getGridList()) {
                modes.add(grid.getPathingService().getChannelMode());
            }
            return modes;
        });
    }

    private static YACLScreen screen(Minecraft minecraft) {
        if (minecraft.gui.screen() instanceof YACLScreen screen) {
            return screen;
        }
        throw new AssertionError("expected the config screen, got " + minecraft.gui.screen());
    }

    private static <T> T onServer(TestServerContext server, java.util.function.Function<MinecraftServer, T> action) {
        var result = new AtomicReference<T>();
        server.waitFor(srv -> {
            result.set(action.apply(srv));
            return true;
        });
        return result.get();
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static String read(java.nio.file.Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void write(java.nio.file.Path file, String content) {
        try {
            Files.writeString(file, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
