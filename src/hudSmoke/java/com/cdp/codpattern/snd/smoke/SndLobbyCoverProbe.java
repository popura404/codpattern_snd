package com.cdp.codpattern.snd.smoke;

import com.cdp.codpattern.app.match.model.ClientModePresentationRegistry;
import com.cdp.codpattern.client.gui.screen.ModeSelectScreen;
import com.cdp.codpattern.client.gui.screen.match.ModeSelectButton;
import com.cdp.codpattern.snd.SndAddon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** The normal mode selector with a simulated hover, without moving the user's mouse. */
final class SndLobbyCoverProbe extends ModeSelectScreen {
    private long hoverStarted;
    private boolean rendered;

    SndLobbyCoverProbe() { super(null); }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        List<ModeSelectButton> cards = children().stream().filter(ModeSelectButton.class::isInstance)
                .map(ModeSelectButton.class::cast).toList();
        var card = cards.stream().filter(button -> SndAddon.GAME_TYPE.equals(button.descriptor().gameType()))
                .findFirst().orElse(null);
        if (card != null) {
            mouseX = card.getX() + card.getWidth() / 2;
            mouseY = card.getY() + card.getHeight() / 2;
            if (hoverStarted == 0) hoverStarted = System.nanoTime();
        } else if (!cards.isEmpty()) {
            var first = cards.get(0);
            mouseScrolled(first.getX(), first.getY() + first.getHeight() / 2.0, -1.0);
        }
        // The real selector blends the newly hovered mode for 220 ms.
        rendered = card != null && System.nanoTime() - hoverStarted >= TimeUnit.MILLISECONDS.toNanos(350);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    boolean coverRendered() { return rendered; }

    Map<String, Object> evidence(Minecraft mc) throws Exception {
        var presentation = ClientModePresentationRegistry.find(SndAddon.GAME_TYPE).orElseThrow();
        var texture = presentation.previewTexture();
        if (texture == null) throw new IllegalStateException("S&D uses the default lobby background");
        try (var stream = mc.getResourceManager().getResourceOrThrow(texture).open()) {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(stream.readAllBytes());
            return Map.of("mode", SndAddon.GAME_TYPE, "texture", texture.toString(),
                    "dimensions", List.of(presentation.textureWidth(), presentation.textureHeight()),
                    "sha256", HexFormat.of().formatHex(hash));
        }
    }
}
