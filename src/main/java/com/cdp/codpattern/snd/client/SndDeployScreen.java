package com.cdp.codpattern.snd.client;

import com.cdp.codpattern.snd.SndTheme;
import com.cdp.codpattern.snd.deploy.SndDeployNetwork;
import com.cdp.codpattern.snd.deploy.SndDeployService.Action;
import com.cdp.codpattern.snd.deploy.SndDeployService.Field;
import com.cdp.codpattern.snd.deploy.SndDeployView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.util.List;

public final class SndDeployScreen extends Screen {
    private SndDeployView view;
    private EditBox name;
    private boolean waiting;
    private boolean confirmClear;
    private int x, y, w;

    private SndDeployScreen(SndDeployView view) {
        super(text("title"));
        this.view = view;
    }

    public static void receive(SndDeployView view, boolean open) {
        var mc = Minecraft.getInstance();
        if (view == null) {
            if (mc.screen instanceof SndDeployScreen) mc.setScreen(null);
            return;
        }
        if (mc.screen instanceof SndDeployScreen screen) {
            screen.view = view;
            screen.waiting = false;
            screen.confirmClear = false;
            screen.rebuildWidgets();
        } else if (open) mc.setScreen(new SndDeployScreen(view));
    }

    @Override
    protected void init() {
        w = Math.min(310, width - 20);
        x = (width - w) / 2;
        y = Math.max(2, (height - 226) / 2);
        boolean bound = !view.selected().isEmpty();
        name = new EditBox(font, x + 31, y + 24, w - 62, 18, text("name"));
        name.setMaxLength(100);
        name.setHint(text("name"));
        name.setValue(view.name());
        addRenderableWidget(name);
        button(x, 23, 26, Component.literal("‹"), () -> send(Action.PREVIOUS, ""), !view.pending());
        button(x + w - 26, 23, 26, Component.literal("›"), () -> send(Action.NEXT, ""), !view.pending());
        int unit = (w - 6) / 3;
        button(x, 45, unit, text("new"), () -> send(Action.NEW, ""), !view.pending());
        button(x + unit + 3, 45, unit, text("select"), () -> send(Action.SELECT, name.getValue()), !view.pending());
        button(x + 2 * (unit + 3), 45, w - 2 * (unit + 3), text("create"), () -> send(Action.CREATE, name.getValue()), !bound);

        var fields = List.of(Field.ATTACK, Field.DEFEND, Field.PICKUP, Field.SITE_A, Field.SITE_B, Field.END);
        for (int i = 0; i < fields.size(); i++) {
            Field field = fields.get(i);
            MutableComponent label = Component.translatable(field.label());
            if (view.field() == field) label.withStyle(style -> style.withColor(SndTheme.ACCENT & 0xFFFFFF));
            button(x + (i % 3) * (unit + 3), 75 + (i / 3) * 20, i % 3 == 2 ? w - 2 * (unit + 3) : unit, label,
                    () -> send(Action.FIELD, field.name()), bound && view.editable() && !view.pending());
        }
        boolean complete = !"—".equals(view.first()) && (!view.field().paired() || !"—".equals(view.second()));
        button(x, 148, unit, text("save"), () -> send(Action.SAVE, ""), bound && complete && view.editable());
        button(x + unit + 3, 148, unit, text(confirmClear ? "confirm" : view.field() == Field.ATTACK || view.field() == Field.DEFEND
                        ? "remove_last" : "clear"), () -> {
            if (confirmClear) send(Action.CLEAR, "");
            else { confirmClear = true; rebuildWidgets(); }
        }, bound && !view.pending() && view.editable());
        button(x + 2 * (unit + 3), 148, w - 2 * (unit + 3), text("discard"), () -> send(Action.DISCARD, ""),
                view.pending() || (bound && !view.editable()));
        int half = (w - 3) / 2;
        button(x, 169, half, text("validate"), () -> send(Action.VALIDATE, ""), bound);
        button(x + half + 3, 169, w - half - 3, text("world"), this::onClose, true);
    }

    private void button(int start, int offset, int size, Component label, Runnable action, boolean enabled) {
        var button = addRenderableWidget(Button.builder(label, b -> action.run())
                .bounds(start, y + offset, size, 18).build());
        button.active = enabled && !waiting;
    }

    private void send(Action action, String value) {
        if (waiting) return;
        waiting = true;
        SndDeployNetwork.send(view.session(), action, value);
        for (var child : children()) if (child instanceof Button b) b.active = false;
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override
    public void onClose() {
        if (!waiting && view.selected().isEmpty() && !name.getValue().equals(view.name())) {
            SndDeployNetwork.send(view.session(), Action.NAME, name.getValue());
        }
        super.onClose();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        graphics.fill(x - 6, y, x + w + 6, y + 226, 0xEF201C19);
        graphics.fill(x - 6, y, x + w + 6, y + 2, SndTheme.ACCENT);
        graphics.fill(x - 3, y + 67, x + w + 3, y + 69, SndTheme.DARK);
        graphics.drawString(font, title, x, y + 7, SndTheme.ACCENT, false);
        String where = view.selected().isEmpty() ? view.dimension() : view.selected();
        int widthAvailable = Math.max(0, w - font.width(title) - 12);
        where = font.plainSubstrByWidth(where, widthAvailable);
        graphics.drawString(font, where, x + w - font.width(where), y + 7, SndTheme.LIGHT, false);
        line(graphics, view.stored(), 117, 0xFFE2DBD5);
        var hint = view.pending() ? text(view.field().site() ? "site_marks" : "marks", view.first(), view.second())
                : text(view.field().site() ? "site_hint" : view.field().paired() ? "pair_hint" : "point_hint");
        line(graphics, hint, 133, SndTheme.LIGHT);
        var lines = font.split(view.feedback(), w);
        for (int i = 0; i < Math.min(3, lines.size()); i++) {
            graphics.drawString(font, lines.get(i), x, y + 193 + 10 * i, 0xFFF4E1CB, false);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void line(GuiGraphics graphics, Component label, int offset, int color) {
        graphics.drawString(font, font.plainSubstrByWidth(label.getString(), w), x, y + offset, color, false);
    }
    private static MutableComponent text(String key, Object... args) {
        return Component.translatable("tool.codpattern_snd." + key, args);
    }
}
