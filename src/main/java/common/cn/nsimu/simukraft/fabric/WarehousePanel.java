package common.cn.nsimu.simukraft.fabric;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import common.cn.nsimu.simukraft.advancement.CityStory;
import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.CityPermissionLevel;
import common.cn.nsimu.simukraft.city.LogisticsNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.dialog.ActionButton;
import net.minecraft.server.dialog.CommonButtonData;
import net.minecraft.server.dialog.CommonDialogData;
import net.minecraft.server.dialog.DialogAction;
import net.minecraft.server.dialog.Input;
import net.minecraft.server.dialog.MultiActionDialog;
import net.minecraft.server.dialog.NoticeDialog;
import net.minecraft.server.dialog.action.StaticAction;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.dialog.input.TextInput;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;

final class WarehousePanel {
    private static final String GUI = "gui.simukraft.warehouse.";
    private static final Map<ServerPlayer, Session> SESSIONS = new WeakHashMap<>();
    private record Session(String token, CityData city, LogisticsNode node, long revision, List<WarehouseService.Entry> stock) {}

    private WarehousePanel() {}

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return Commands.literal("warehouse").then(Commands.argument("entry", StringArgumentType.greedyString())
                .executes(ctx -> submit(ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "entry"))));
    }

    static CityData resolve(ServerPlayer player, BlockPos pos) {
        var level = player.level();
        if (!player.blockPosition().closerThan(pos, 16.0) || !level.hasChunkAt(pos)) return null;
        var ledger = CityLedger.get(level);
        var state = level.getBlockState(pos);
        boolean warehouse = ServiceBoxBlock.isServer(state);
        if (!warehouse && !ServiceBoxBlock.isClient(state)) return null;
        for (var city : ledger.citiesIn(level.dimension().identifier().toString())) {
            if (!ProductionWork.accessible(level, city, pos)
                    || !city.hasPermission(player.getUUID(), CityPermissionLevel.OFFICIAL)) continue;
            if (city.logistics(pos) == null && city.registerLogistics(new LogisticsNode(pos, warehouse))) ledger.setDirty();
            if (city.logistics(pos).warehouse() == warehouse) return city;
        }
        return null;
    }

    static void open(ServerPlayer player, BlockPos pos) {
        SESSIONS.remove(player);
        var city = resolve(player, pos);
        if (city == null) player.sendOverlayMessage(Component.translatable(GUI + "unavailable"));
        else display(player, city, city.logistics(pos), "main", 0, null);
    }

    private static int index(String text) {
        try { return Integer.parseInt(text); }
        catch (NumberFormatException invalid) { return -1; }
    }

    static int submit(ServerPlayer player, String entry) {
        var args = entry.split(" ", 3);
        var session = SESSIONS.get(player);
        if (session == null || args.length < 2 || !session.token().equals(args[0])) return 0;
        SESSIONS.remove(player);
        var node = session.node();
        var city = resolve(player, node.box());
        if (city != session.city() || city.logistics(node.box()) != node) return 0;
        if (node.revision() != session.revision()) {
            display(player, city, node, "main", 0, "failed");
            return 0;
        }
        String input = args.length == 3 ? args[2] : "";
        int i = index(input);
        var level = player.level();
        boolean success;
        String page = "main";
        switch (args[1]) {
            case "main", "choose", "routes", "bind", "stock" -> {
                if (!node.warehouse() && !args[1].equals("bind") && !args[1].equals("main")) return 0;
                display(player, city, node, args[1], Math.clamp(i, 0, 1000), null);
                return 1;
            }
            case "hire" -> {
                UUID id;
                try { id = UUID.fromString(input); }
                catch (IllegalArgumentException invalid) { return 0; }
                success = city.changeStorageWorker(node, id);
                if (success) CityStory.HIRED.grant(player);
            }
            case "fire" -> success = city.changeStorageWorker(node, null);
            case "adjacent" -> success = WarehouseService.bind(level, city, node, "");
            case "area" -> {
                success = !input.isBlank() && WarehouseService.bind(level, city, node, input);
                page = "bind";
            }
            case "unbind" -> {
                var points = node.containers();
                success = i >= 0 && i < points.size() && node.unbind(points.get(i));
                page = "bind";
            }
            case "deposit", "take" -> {
                if (!node.warehouse()) return 0;
                var stores = WarehouseService.storage(level, city, node.containers());
                List<Container> inventory = List.of(player.getInventory());
                int moved = 0;
                if ("deposit".equals(args[1])) {
                    for (var item : WarehouseService.inventory(inventory)) {
                        int left = item.count();
                        while (left > 0) {
                            int count = WarehouseService.move(inventory, stores, item.stack(), left, city, 0);
                            if (count == 0) break;
                            moved += count;
                            left -= count;
                        }
                    }
                } else if (i >= 0 && i < session.stock().size()) {
                    var item = session.stock().get(i);
                    moved = WarehouseService.move(stores, inventory, item.stack(), item.count(), city, 0);
                }
                player.inventoryMenu.broadcastChanges();
                success = moved > 0;
                page = "stock";
            }
            case "send", "receive" -> {
                success = WarehouseService.connect(level, city, node, args[1].equals("send"), input);
                page = "routes";
            }
            case "toggle", "remove" -> {
                success = node.edit(i, args[1].equals("remove"));
                page = "routes";
            }
            default -> { return 0; }
        }
        if (success) CityLedger.get(level).setDirty();
        display(player, city, node, page, 0, success ? "ok" : "failed");
        return success ? 1 : 0;
    }

    private static void display(ServerPlayer player, CityData city, LogisticsNode node, String page, int pageIndex, String result) {
        var points = node.containers();
        var storage = WarehouseService.storage(player.level(), city, points);
        var stock = "stock".equals(page) ? WarehouseService.inventory(storage) : List.<WarehouseService.Entry>of();
        var session = new Session(UUID.randomUUID().toString(), city, node, node.revision(), stock);
        SESSIONS.put(player, session);
        String prefix = "/simukraft warehouse " + session.token() + " ";
        var lines = new ArrayList<DialogBody>();
        var inputs = new ArrayList<Input>();
        var actions = new ArrayList<ActionButton>();
        var pos = node.box();
        String coords = pos.getX() + " " + pos.getY() + " " + pos.getZ();
        lines.add(line("summary", city.cityName(), coords, storage.size(), points.size()));
        if (result != null) lines.add(line(result));
        var routes = node.routes();
        int size = switch (page) {
            case "bind" -> points.size();
            case "routes" -> routes.size();
            case "stock" -> stock.size();
            default -> 0;
        };
        int perPage = page.equals("routes") ? 4 : 8;
        pageIndex = Math.min(pageIndex, Math.max(0, size - 1) / perPage);
        int first = pageIndex * perPage, last = Math.min(size, first + perPage);
        switch (page) {
            case "choose" -> {
                var candidates = BuildBoxNetwork.candidates(player.level(), city);
                if (candidates.isEmpty()) lines.add(line("vacant"));
                for (var candidate : candidates) actions.add(button(candidate.label(), prefix + "hire " + candidate.worker()));
            }
            case "bind" -> {
                lines.add(line("bounds"));
                inputs.add(input("area", coords + " " + coords));
                actions.add(CityTerritoryPanel.button(GUI + "area", CityTerritoryPanel.template(prefix + "area $(area)")));
                actions.add(button("adjacent", prefix + "adjacent"));
                for (int i = first; i < last; i++) {
                    actions.add(button(Component.translatable(GUI + "unbind", points.get(i).toShortString()), prefix + "unbind " + i));
                }
            }
            case "stock" -> {
                lines.add(line("take"));
                actions.add(button("deposit", prefix + "deposit"));
                actions.add(button("refresh", prefix + "stock " + pageIndex));
                for (int i = first; i < last; i++) {
                    var item = stock.get(i);
                    actions.add(button(item.stack().getHoverName().copy().append(" × " + item.count()), prefix + "take " + i));
                }
            }
            case "routes" -> {
                lines.add(line("hint"));
                inputs.add(input("path", coords + " * 0 0"));
                for (var direction : List.of("send", "receive")) {
                    actions.add(CityTerritoryPanel.button(GUI + direction, CityTerritoryPanel.template(prefix + direction + " $(path)")));
                }
                for (int i = first; i < last; i++) {
                    var route = routes.get(i);
                    lines.add(line("route", i + 1, Component.translatable(GUI + (route.outbound() ? "send" : "receive")),
                            route.target().toShortString(), route.filter(), route.reserve(), route.limit()));
                    actions.add(button(Component.translatable(GUI + (route.enabled() ? "pause" : "resume"), i + 1), prefix + "toggle " + i));
                    actions.add(button(Component.translatable(GUI + "remove", i + 1), prefix + "remove " + i));
                }
            }
            default -> {
                actions.add(button("adjacent", prefix + "adjacent"));
                actions.add(button("bind", prefix + "bind"));
                if (node.warehouse()) {
                    var worker = node.worker() == null ? Component.translatable(GUI + "vacant")
                            : BuildBoxNetwork.citizenName(player.level(), city, node.worker());
                    lines.add(line("worker", worker, routes.size(), BankService.amount(BankService.balance(city))));
                    lines.add(line("fee"));
                    actions.add(button("stock", prefix + "stock"));
                    actions.add(button("routes", prefix + "routes"));
                    actions.add(node.worker() == null ? button("hire", prefix + "choose") : button("fire", prefix + "fire"));
                    actions.add(button("refresh", prefix + "main"));
                } else lines.add(line("client_hint"));
            }
        }
        if (first > 0) actions.add(button("previous", prefix + page + " " + (pageIndex - 1)));
        if (last < size) actions.add(button("next", prefix + page + " " + (pageIndex + 1)));
        if (!page.equals("main")) actions.add(button("back", prefix + "main"));
        String title = page.equals("main") ? (node.warehouse() ? "warehouse" : "client") : page;
        var panel = new CommonDialogData(Component.translatable(GUI + title), Optional.empty(), true, false,
                DialogAction.CLOSE, lines, inputs);
        player.openDialog(Holder.direct(new MultiActionDialog(panel, actions, Optional.of(NoticeDialog.DEFAULT_ACTION), 2)));
    }

    private static Input input(String key, String value) {
        return new Input(key, new TextInput(280, Component.translatable(GUI + key + "_label"), true, value, 120, Optional.empty()));
    }

    private static PlainMessage line(String key, Object... args) {
        return new PlainMessage(Component.translatable(GUI + key, args), 300);
    }

    private static ActionButton button(String key, String command) {
        return button(Component.translatable(GUI + key), command);
    }

    private static ActionButton button(Component label, String command) {
        return new ActionButton(new CommonButtonData(label, 150), Optional.of(new StaticAction(new ClickEvent.RunCommand(command))));
    }
}
