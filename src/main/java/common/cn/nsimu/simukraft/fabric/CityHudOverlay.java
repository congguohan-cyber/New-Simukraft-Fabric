package common.cn.nsimu.simukraft.fabric;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;

final class CityHudOverlay {
    static final String PREFIX = "hud.simukraft.";
    private static CityHudNetwork.State state;
    private static long entered;
    private static String banner = "";
    private static Layout layout = Layout.DEFAULT;

    private CityHudOverlay() {}

    static void register() {
        layout = load(file());
        ClientPlayNetworking.registerGlobalReceiver(CityHudNetwork.State.TYPE, (packet, context) ->
                context.client().execute(() -> accept(packet)));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> accept(null));
        HudElementRegistry.attachElementAfter(VanillaHudElements.CROSSHAIR,
                Identifier.fromNamespaceAndPath("simukraft", "city_status"), (graphics, delta) -> render(graphics));
    }

    static CityHudNetwork.State state() { return state; }
    static Layout layout() { return layout; }
    static Path file() { return FabricLoader.getInstance().getConfigDir().resolve("simukraft-hud.properties"); }

    static void accept(CityHudNetwork.State incoming) {
        String next = incoming == null ? "" : incoming.cityName()
                + (incoming.district().isEmpty() ? "" : " · " + incoming.district());
        if (!next.equals(banner)) {
            banner = next;
            entered = Util.getMillis();
        }
        state = incoming;
    }

    static int weekday(int day) { return Math.floorMod(day - 1, 7); }

    static List<String> fields(CityHudNetwork.State data, Layout settings) {
        var fields = new ArrayList<String>();
        if (settings.calendar) fields.add(Component.translatable(PREFIX + "date", data.day(),
                Component.translatable(PREFIX + "weekday." + weekday(data.day()))).getString());
        if (!data.cityName().isEmpty()) {
            fields.add("[" + data.permission() + "] " + data.cityName()
                    + (data.district().isEmpty() ? "" : " · " + data.district()));
            if (settings.economy) fields.add(Component.translatable(PREFIX + "funds", data.funds()).getString());
            if (settings.people) fields.add(Component.translatable(PREFIX + "city_population", data.population()).getString());
        }
        if (settings.people) fields.add(Component.translatable(PREFIX + "world_population", data.worldPopulation()).getString());
        return fields;
    }

    private static void render(GuiGraphicsExtractor graphics) {
        var client = Minecraft.getInstance();
        if (client.player == null || client.screen != null || client.options.hideGui || state == null
                || client.gui.getDebugOverlay().showDebugScreen() || !layout.enabled) return;
        preview(graphics, layout);
        long elapsed = Util.getMillis() - entered;
        if (layout.banner && !banner.isEmpty() && elapsed < 3000) {
            int alpha = Math.clamp(Math.min(elapsed, 3000 - elapsed) * 255 / 450, 0, 255);
            if (alpha < 10) return;
            int y = graphics.guiHeight() / 4;
            String text = client.font.plainSubstrByWidth(banner, graphics.guiWidth() - 48);
            int half = client.font.width(text) / 2 + 7;
            int x = graphics.guiWidth() / 2;
            int color = (alpha << 24) | 0xFFE5AF;
            graphics.fill(x - half - 2, y - 3, x - half, y + 12, color);
            graphics.fill(x + half, y - 3, x + half + 2, y + 12, color);
            graphics.centeredText(client.font, text, x, y, color);
        }
    }

    static void preview(GuiGraphicsExtractor graphics, Layout settings) {
        var font = Minecraft.getInstance().font;
        int width = graphics.guiWidth(), height = graphics.guiHeight();
        int maxWidth = Math.max(64, Math.min(width - 24, 410));
        var lines = new ArrayList<String>();
        String line = "";
        var values = state == null ? List.of(Component.translatable(PREFIX + "waiting").getString()) : fields(state, settings);
        for (String part : values) {
            String combined = line.isEmpty() ? part : line + "  |  " + part;
            if (!line.isEmpty() && font.width(combined) > maxWidth) {
                lines.add(line);
                combined = part;
            }
            line = font.plainSubstrByWidth(combined, maxWidth);
        }
        if (!line.isEmpty()) lines.add(line);
        boolean status = state != null && settings.alerts && !state.status().isEmpty();
        if (status) lines.add(font.plainSubstrByWidth(state.status() + (state.unread() > 0
                ? "  " + Component.translatable(PREFIX + "alerts", state.unread()).getString() : ""), maxWidth));
        if (lines.isEmpty()) return;
        int step = font.lineHeight + 3;
        int boxWidth = lines.stream().mapToInt(font::width).max().orElse(0) + 10;
        int boxHeight = lines.size() * step + 4;
        int x = Layout.pixel(settings.x, width, boxWidth), y = Layout.pixel(settings.y, height, boxHeight);
        graphics.fill(x, y, x + boxWidth, y + boxHeight, 0x9C111B24);
        for (int i = 0; i < lines.size(); i++) {
            boolean alert = status && i == lines.size() - 1 && state.unread() > 0;
            graphics.text(font, lines.get(i), x + 5, y + 4 + step * i, alert ? 0xFFFFC577 : 0xFFEAF5FA);
        }
    }

    record Layout(int x, int y, boolean enabled, boolean calendar, boolean economy, boolean people,
                  boolean alerts, boolean banner) {
        static final Layout DEFAULT = new Layout(0, 0, true, true, true, true, true, true);

        Layout {
            x = Math.clamp(x, 0, 100);
            y = Math.clamp(y, 0, 100);
        }

        static int pixel(int percent, int available, int size) {
            return 5 + Math.max(0, available - size - 10) * percent / 100;
        }

        Layout at(int x, int y) { return new Layout(x, y, enabled, calendar, economy, people, alerts, banner); }

        Layout toggle(int index) {
            return new Layout(x, y, enabled ^ (index == 0), calendar ^ (index == 1), economy ^ (index == 2),
                    people ^ (index == 3), alerts ^ (index == 4), banner ^ (index == 5));
        }
    }

    static Layout load(Path path) {
        if (!Files.isRegularFile(path)) return Layout.DEFAULT;
        var data = new Properties();
        try (var input = Files.newInputStream(path)) {
            data.load(input);
            return new Layout(Integer.parseInt(data.getProperty("x", "0")), Integer.parseInt(data.getProperty("y", "0")),
                    flag(data, "enabled"), flag(data, "calendar"), flag(data, "economy"), flag(data, "people"),
                    flag(data, "alerts"), flag(data, "banner"));
        } catch (IOException | IllegalArgumentException failure) {
            LogUtils.getLogger().warn("Simukraft HUD settings invalid", failure);
            return Layout.DEFAULT;
        }
    }

    private static boolean flag(Properties properties, String key) {
        return Boolean.parseBoolean(properties.getProperty(key, "true"));
    }

    static boolean save(Path path, Layout value) {
        var props = new Properties();
        props.setProperty("x", Integer.toString(value.x));
        props.setProperty("y", Integer.toString(value.y));
        props.setProperty("enabled", Boolean.toString(value.enabled));
        props.setProperty("calendar", Boolean.toString(value.calendar));
        props.setProperty("economy", Boolean.toString(value.economy));
        props.setProperty("people", Boolean.toString(value.people));
        props.setProperty("alerts", Boolean.toString(value.alerts));
        props.setProperty("banner", Boolean.toString(value.banner));
        try {
            Files.createDirectories(path.getParent());
            try (var stream = Files.newOutputStream(path)) { props.store(stream, "Simukraft HUD"); }
            layout = value;
            return true;
        } catch (IOException failure) {
            LogUtils.getLogger().warn("Failed to save Simukraft HUD settings", failure);
            return false;
        }
    }
}
