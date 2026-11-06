package com.cdp.codpattern.snd.smoke;

import com.cdp.codpattern.app.match.service.ModeRoomInteractionService;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.ClientModeRuntimeState;
import com.cdp.codpattern.client.gui.screen.ModeRoomScreen;
import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.room.SndMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** Drive the real client's room controls and consent dialog; only synthetic participants vote on the server. */
final class SmokeStartVote {
    private boolean readyClicked, requested;
    private int readyTicks, dialogTicks;
    private CompletableFuture<Void> responses;

    boolean poll(Minecraft mc, SndMap room, List<ServerPlayer> synthetic, boolean clickReady, Consumer<String> screenshot) {
        if (responses != null) {
            if (!responses.isDone()) return false;
            responses.join();
            return true;
        }
        if (mc.screen instanceof ConfirmScreen dialog && requested) {
            if (++dialogTicks < 5) return false;
            screenshot.accept("start-vote-dialog");
            if (!click(dialog, "screen.codpattern.vote_dialog.accept")) throw new IllegalStateException("No vote consent button");
            if (mc.screen instanceof ModeRoomScreen lobby) lobby.onClose();
            var server = mc.getSingleplayerServer();
            responses = CompletableFuture.runAsync(() -> {
                long id = room.activeStartVoteId().orElseThrow(() -> new IllegalStateException("Human consent prematurely closed vote"));
                synthetic.forEach(player -> ModeRoomInteractionService.submitVoteResponse(player, id, true));
            }, server);
            return false;
        }
        if (requested) return false;
        if (mc.screen == null) mc.setScreen(new ModeRoomScreen(SndAddon.GAME_TYPE));
        if (!(mc.screen instanceof ModeRoomScreen lobby)) return false;
        if (clickReady && !readyClicked) {
            readyClicked = click(lobby, "screen.codpattern.room.ready");
            return false;
        }
        var players = ClientMatchState.teamPlayersSnapshot().values().stream().flatMap(List::stream).toList();
        if (players.size() != synthetic.size() + 1 || players.stream().anyMatch(p -> !p.isReady())) return false;
        var state = ClientModeRuntimeState.snapshot(room.roomId().encode()).orElse(null);
        if (state == null) return false;
        if (!"WAITING".equals(state.phaseKey())) throw new IllegalStateException("Readiness alone started the match: " + state.phaseKey());
        if (++readyTicks < 25) return false;
        if (readyTicks == 25) screenshot.accept("all-ready-still-waiting");
        requested = click(lobby, "screen.codpattern.room.vote_start");
        return false;
    }

    static boolean click(Screen screen, String key) {
        if (screen == null) return false;
        for (var child : screen.children()) if (child instanceof AbstractWidget w && w.active && w.visible
                && w.getMessage().getContents() instanceof TranslatableContents text && key.equals(text.getKey())) {
            double x = w.getX() + w.getWidth() / 2.0, y = w.getY() + w.getHeight() / 2.0;
            if (!screen.mouseClicked(x, y, 0)) return false;
            screen.mouseReleased(x, y, 0);
            return true;
        }
        return false;
    }
}
