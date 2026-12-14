package common.cn.nsimu.simukraft.fabric;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Click or drag to choose a relative HUD anchor. Esc discards the preview. */
final class CityHudScreen extends Screen {
    private CityHudOverlay.Layout draft = CityHudOverlay.layout();
    private boolean dragging, failed;

    CityHudScreen() { super(Component.translatable(CityHudOverlay.PREFIX + "editor")); }

    @Override
    protected void init() {
        int x = width / 2 - 144, y = height / 2 - 30;
        boolean[] values = {draft.enabled(), draft.calendar(), draft.economy(), draft.people(), draft.alerts(), draft.banner()};
        for (int i = 0; i < values.length; i++) {
            int index = i;
            var text = Component.literal(values[i] ? "✓ " : "– ").append(Component.translatable(CityHudOverlay.PREFIX + "toggle." + i));
            action(x + 97 * (i % 3), y + 23 * (i / 3), text, () -> {
                draft = draft.toggle(index);
                rebuildWidgets();
            });
        }
        action(x, y + 46, Component.translatable("controls.reset"), () -> {
            draft = CityHudOverlay.Layout.DEFAULT;
            rebuildWidgets();
        });
        action(x + 97, y + 46, Component.translatable("gui.cancel"), this::onClose);
        action(x + 194, y + 46, Component.translatable("gui.done"), () -> {
            if (CityHudOverlay.save(CityHudOverlay.file(), draft)) onClose();
            else failed = true;
        });
    }

    private void action(int x, int y, Component label, Runnable action) {
        addRenderableWidget(Button.builder(label, ignored -> action.run()).bounds(x, y, 94, 20).build());
    }

    private void position(MouseButtonEvent event) {
        draft = draft.at((int) Math.round(event.x() * 100 / width), (int) Math.round(event.y() * 100 / height));
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        if (super.mouseClicked(event, twice)) return true;
        if (event.button() != 0) return false;
        dragging = true;
        position(event);
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (!dragging) return super.mouseDragged(event, dx, dy);
        position(event);
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (!dragging) return super.mouseReleased(event);
        dragging = false;
        return true;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0x76132028);
        CityHudOverlay.preview(graphics, draft);
        if (dragging) return;
        int x = width / 2, y = height / 2;
        graphics.fill(x - 150, y - 62, x + 150, y + 44, 0xF321303D);
        graphics.centeredText(font, title, x, y - 57, -1);
        graphics.centeredText(font, Component.translatable(CityHudOverlay.PREFIX + (failed ? "error" : "help")),
                x, y - 44, failed ? 0xFFFFB581 : 0xFFB6DACF);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
