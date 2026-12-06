package com.cdp.codpattern.snd.client;

import com.cdp.codpattern.app.match.management.MapNameValidation;
import com.cdp.codpattern.client.gui.GuiTextHelper;
import com.cdp.codpattern.snd.SndTheme;
import com.cdp.codpattern.snd.deploy.SndDeployNetwork;
import com.cdp.codpattern.snd.deploy.SndDeployService.Action;
import com.cdp.codpattern.snd.deploy.SndDeployService.Field;
import com.cdp.codpattern.snd.deploy.SndDeployView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

import java.util.List;

public final class SndDeployScreen extends Screen {
    private static final List<Field> EDIT_FIELDS = List.of(Field.ATTACK, Field.DEFEND, Field.PICKUP,
            Field.SITE_A, Field.SITE_B, Field.END);
    private static final int BG = 0xEA211E1B, INK = 0xFFF4EEE9, SECONDARY = 0xFFDACBC0;
    private static final int GAP = 3, PAD = 8;
    private SndDeployView view;
    private EditBox name;
    private Button load, create;
    private boolean waiting, confirmClear, restoreNameFocus, closeAfterReply;
    private int left, top, panelWidth, panelHeight, inner;

    private SndDeployScreen(SndDeployView view) {
        super(text("title"));
        this.view = view;
    }

    public static void receive(SndDeployView view, boolean open) {
        var mc = Minecraft.getInstance();
        if (view == null) {
            if (mc.screen instanceof SndDeployScreen) mc.setScreen(null);
        } else if (mc.screen instanceof SndDeployScreen screen) {
            boolean sameMap = screen.view.selected().equals(view.selected());
            screen.restoreNameFocus = sameMap && screen.name.isFocused();
            if (!sameMap) screen.name = null;
            screen.view = view;
            screen.waiting = screen.confirmClear = false;
            screen.rebuildWidgets();
            if (screen.closeAfterReply) screen.onClose();
        } else if (open) mc.setScreen(new SndDeployScreen(view));
    }

    @Override
    public void resize(Minecraft mc, int width, int height) {
        restoreNameFocus = name != null && name.isFocused();
        super.resize(mc, width, height);
    }

    @Override
    protected void init() {
        panelWidth = Math.min(248, width * 57 / 100);
        panelHeight = bound() ? 232 : 168;
        left = width < 400 ? 5 : 12;
        top = Math.max(3, (height - panelHeight) / 2);
        inner = panelWidth - 2 * PAD;
        create = null;

        button(inner - 43, 4, 43, text("close"), this::onClose, true);
        int loadWidth = 39, arrow = 17;
        int inputWidth = inner - loadWidth - 2 * arrow - 3 * GAP;
        if (name == null) {
            name = new EditBox(font, 0, 0, inputWidth, 18, text("name"));
            name.setMaxLength(100);
            name.setHint(text("name"));
            name.setValue(view.name());
            name.setResponder(ignored -> updateNameActions());
        }
        name.setWidth(inputWidth);
        name.setX(left + PAD);
        name.setY(top + 25);
        addRenderableWidget(name);
        if (restoreNameFocus) setFocused(name);
        restoreNameFocus = false;
        int pos = inputWidth + GAP;
        load = button(pos, 25, loadWidth, text("select"), () -> send(Action.SELECT, name.getValue()), false);
        pos += loadWidth + GAP;
        button(pos, 25, arrow, Component.literal("‹"), () -> send(Action.PREVIOUS, ""), !view.pending())
                .setTooltip(Tooltip.create(text("previous_map")));
        button(pos + arrow + GAP, 25, arrow, Component.literal("›"), () -> send(Action.NEXT, ""), !view.pending())
                .setTooltip(Tooltip.create(text("next_map")));
        if (bound()) buildEditor();
        else buildDraft();
        updateNameActions();
    }

    private void buildDraft() {
        int half = (inner - GAP) / 2;
        create = button(0, 111, view.pending() ? half : inner, text("create"),
                () -> send(Action.CREATE, name.getValue()), false);
        if (view.pending()) button(half + GAP, 111, inner - half - GAP, text("discard_marks"),
                () -> send(Action.DISCARD, ""), true);
    }

    private void buildEditor() {
        button(inner - 65, 46, 65, text("new"), () -> send(Action.NEW, ""), !view.pending());
        int half = (inner - GAP) / 2;
        for (int i = 0; i < EDIT_FIELDS.size(); i++) {
            Field field = EDIT_FIELDS.get(i);
            var label = Component.translatable(field.label());
            if (field == view.field()) label.withStyle(style -> style.withColor(SndTheme.LIGHT & 0xFFFFFF));
            int x = i % 2 == 0 ? 0 : half + GAP;
            Button choice = button(x, 66 + i / 2 * 18, x == 0 ? half : inner - x, label,
                    () -> send(Action.FIELD, field.name()), view.editable() && !view.pending() && view.field() != field);
            choice.setTooltip(Tooltip.create(text(view.hasStored(field) ? "configured" : "unconfigured")));
        }

        boolean canRemove = view.editable() && !view.pending() && view.hasStored(view.field());
        button(0, 157, half, text("save"), () -> send(Action.SAVE, ""), view.editable() && marksReady());
        if (view.pending() || !view.editable()) {
            button(half + GAP, 157, inner - half - GAP, text(view.pending() ? "discard_marks" : "refresh"),
                    () -> send(Action.DISCARD, ""), true);
        } else if (canRemove) {
            String key = confirmClear ? "confirm" : view.field() == Field.ATTACK || view.field() == Field.DEFEND ? "remove_last" : "clear";
            button(half + GAP, 157, inner - half - GAP, text(key), () -> {
                if (confirmClear) send(Action.CLEAR, "");
                else { confirmClear = true; rebuildWidgets(); }
            }, true);
        }
        button(0, 177, inner, text("validate"), () -> send(Action.VALIDATE, ""), true);
    }

    private void updateNameActions() {
        boolean valid = MapNameValidation.validate(name.getValue()).valid();
        if (load != null) load.active = !waiting && !view.pending() && valid && !view.selected().equals(name.getValue().trim());
        if (create != null) create.active = !waiting && valid && view.editable() && marksReady() && !view.first().equals(view.second());
    }

    private boolean marksReady() {
        return !"—".equals(view.first()) && (!view.field().paired() || !"—".equals(view.second()));
    }

    private boolean bound() { return !view.selected().isEmpty(); }

    private Button button(int x, int y, int size, Component label, Runnable action, boolean enabled) {
        Button button = addRenderableWidget(Button.builder(label, b -> action.run())
                .bounds(left + PAD + x, top + y, size, 17).build());
        button.active = enabled && !waiting;
        return button;
    }

    @Override public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (mouseX >= left && mouseX < left + panelWidth && mouseY >= top && mouseY < top + panelHeight)
            return super.mouseClicked(mouseX, mouseY, button);
        if (!waiting && view.editable() && SndDeployPicker.pick(view.session(), mouseX, mouseY, button)) {
            awaitReply();
            return true;
        }
        return false;
    }

    private void send(Action action, String value) {
        if (waiting) return;
        awaitReply();
        SndDeployNetwork.send(view.session(), action, value);
    }

    private void awaitReply() {
        waiting = true;
        for (var child : children()) if (child instanceof Button b) b.active = false;
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void onClose() {
        if (!bound() && name != null && !name.getValue().equals(view.name())) {
            if (waiting) { closeAfterReply = true; return; }
            SndDeployNetwork.send(view.session(), Action.NAME, name.getValue());
        }
        super.onClose();
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0x28000000);
        graphics.fill(left, top, left + panelWidth, top + panelHeight, BG);
        graphics.fill(left, top, left + panelWidth, top + 1, SndTheme.ACCENT);
        var heading = bound() ? text("editing", view.selected()) : title;
        graphics.drawString(font, GuiTextHelper.ellipsize(font, heading, inner - 46), left + PAD, top + 9, SndTheme.LIGHT, false);
        if (bound()) renderEditor(graphics);
        else renderDraft(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);

        if (bound()) {
            // Status marks stay outside the labels. A bright underline identifies the active field.
            int half = (inner - GAP) / 2;
            for (int i = 0; i < EDIT_FIELDS.size(); i++) {
                Field field = EDIT_FIELDS.get(i);
                int x = left + PAD + (i % 2 == 0 ? 0 : half + GAP), y = top + 66 + i / 2 * 18;
                if (view.hasStored(field)) graphics.fill(x + 2, y + 2, x + 5, y + 5, 0xFFBCD59F);
                if (field == view.field()) graphics.fill(x + 1, y + 15, x + half - 1, y + 17, SndTheme.ACCENT);
            }
            if (view.field().site() && font.width(view.stored()) > inner
                    && mouseX >= left + PAD && mouseX < left + PAD + inner
                    && mouseY >= top + 123 && mouseY < top + 123 + font.lineHeight) {
                graphics.renderTooltip(font, font.split(view.stored(), width - 24), mouseX, mouseY);
            }
        }
    }

    private void renderDraft(GuiGraphics g) {
        g.drawString(font, Component.translatable(Field.BOUNDS.label()), left + PAD, top + 49, INK, false);
        line(g, text("corner_one", view.first()), 64, SECONDARY);
        line(g, text("corner_two", view.second()), 77, SECONDARY);
        lines(g, text("pair_hint"), 91, 2, SndTheme.LIGHT);
        renderFeedback(g, 134, 3);
    }

    private void renderEditor(GuiGraphics g) {
        int configured = 0;
        for (Field field : EDIT_FIELDS) if (field != Field.END && view.hasStored(field)) configured++;
        line(g, text("required_count", configured), 51, INK);
        line(g, view.stored(), 123, SECONDARY);
        var hint = view.pending() ? (view.field().paired() ? text(view.field().site() ? "site_marks" : "marks", view.first(), view.second())
                : text("point_mark", view.first())) : text(view.field().site() ? "site_hint" : "point_hint");
        lines(g, hint, 136, 2, SndTheme.LIGHT);
        renderFeedback(g, 199, 3);
    }

    private void renderFeedback(GuiGraphics g, int y, int maxLines) {
        Component message = view.feedback();
        if (waiting) message = text("applying");
        else if (!bound() && !name.getValue().isBlank() && !MapNameValidation.validate(name.getValue()).valid())
            message = Component.translatable("screen.codpattern.map_admin.result.invalid_name");
        else if (!bound() && marksReady() && view.first().equals(view.second())) message = text("same_corners");
        else if (message.getContents() instanceof TranslatableContents contents
                && List.of("tool.codpattern_snd.draft", "tool.codpattern_snd.marked", "tool.codpattern_snd.choose").contains(contents.getKey())) return;
        lines(g, message, y, maxLines, INK);
    }

    private void line(GuiGraphics g, Component label, int y, int color) {
        g.drawString(font, font.plainSubstrByWidth(label.getString(), inner), left + PAD, top + y, color, false);
    }

    private void lines(GuiGraphics g, Component label, int y, int maxLines, int color) {
        var lines = font.split(label, inner);
        for (int i = 0; i < Math.min(lines.size(), maxLines); i++)
            g.drawString(font, lines.get(i), left + PAD, top + y + i * (font.lineHeight + 1), color, false);
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("tool.codpattern_snd." + key, args);
    }
}
