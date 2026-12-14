package common.cn.nsimu.simukraft.fabric;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import common.cn.nsimu.simukraft.advancement.CityStory;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.CityPermissionLevel;
import java.util.ArrayList;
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

final class BankPanel {
    private static final String GUI = "gui.simukraft.bank.";
    private static final String MESSAGE = "message.simukraft.bank.";
    private static final Map<ServerPlayer, Session> SESSIONS = new WeakHashMap<>();
    private record Session(String token, BankService.Desk desk) {}

    private BankPanel() {}

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return Commands.literal("bank").then(Commands.argument("entry", StringArgumentType.greedyString())
                .executes(ctx -> submit(ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "entry"))));
    }

    static void open(ServerPlayer player, BlockPos pos) {
        SESSIONS.remove(player);
        var desk = BankService.resolve(player, pos);
        if (desk == null) {
            player.sendOverlayMessage(Component.translatable(MESSAGE + "no_building"));
            return;
        }
        if (!desk.city().hasPermission(player.getUUID(), CityPermissionLevel.OFFICIAL)) {
            player.sendOverlayMessage(Component.translatable(MESSAGE + "no_permission"));
            return;
        }
        display(player, desk, false, null);
    }

    private static int submit(ServerPlayer player, String entry) {
        var args = entry.split(" ", 3);
        var session = SESSIONS.get(player);
        if (session == null || args.length < 2 || !session.token().equals(args[0])) return 0;
        SESSIONS.remove(player);
        var desk = session.desk();
        var pos = desk.branch().box();
        if (!desk.equals(BankService.resolve(player, pos))
                || !desk.city().hasPermission(player.getUUID(), CityPermissionLevel.OFFICIAL)) {
            open(player, pos);
            return 0;
        }
        var ledger = CityLedger.get(player.level());
        var action = args[1];
        String input = args.length == 3 ? args[2] : "";
        Component result = null;
        switch (action) {
            case "choose", "back" -> {
                display(player, desk, action.equals("choose") && desk.branch().teller() == null, null);
                return 1;
            }
            case "hire", "fire" -> {
                UUID next = null;
                if (action.equals("hire")) {
                    try { next = UUID.fromString(input); }
                    catch (IllegalArgumentException invalid) { return 0; }
                }
                if (!ledger.changeTeller(desk.city(), desk.branch(), next)) {
                    result = Component.translatable(MESSAGE + "staff_changed");
                } else if (next != null) {
                    CityStory.HIRED.grant(player);
                }
            }
            default -> {
                int split = input.indexOf('|');
                String amount = split < 0 ? input : input.substring(0, split);
                String target = split < 0 ? "" : input.substring(split + 1);
                var response = BankService.execute(player, desk, action, amount, target);
                result = Component.translatable(response.key(), response.argument());
                player.inventoryMenu.broadcastChanges();
            }
        }
        var updated = BankService.resolve(player, pos);
        if (updated != null) display(player, updated, false, result);
        return 1;
    }

    private static void display(ServerPlayer player, BankService.Desk desk, boolean choose, Component result) {
        var session = new Session(UUID.randomUUID().toString(), desk);
        SESSIONS.put(player, session);
        String prefix = "/simukraft bank " + session.token() + " ";
        var branch = desk.branch();
        var city = desk.city();
        var lines = new ArrayList<DialogBody>();
        var inputs = new ArrayList<Input>();
        var actions = new ArrayList<ActionButton>();
        lines.add(line("building_line", city.cityName() + " · " + branch.name()));
        boolean staffed = branch.teller() != null;
        if (choose) {
            var candidates = BuildBoxNetwork.candidates(player.level(), city);
            if (candidates.isEmpty()) lines.add(line("no_candidates"));
            actions.add(button("back", prefix + "back"));
            for (var candidate : candidates) {
                actions.add(new ActionButton(new CommonButtonData(candidate.label(), 150),
                        Optional.of(run(prefix + "hire " + candidate.worker()))));
            }
        } else {
            var status = Component.translatable(GUI + "status_line",
                    Component.translatable(GUI + (staffed ? "status.open" : "status.no_teller")));
            if (staffed) status.append("    ").append(Component.translatable(GUI + "teller_line",
                    BuildBoxNetwork.citizenName(player.level(), city, branch.teller())));
            lines.add(new PlainMessage(status, 280));
            var account = Component.translatable(GUI + "virtual_line", BankService.amount(BankService.balance(city)));
            var cash = Component.translatable(GUI + "cash_line", BankService.amount(BankCash.count(player.getInventory())));
            lines.add(new PlainMessage(account.append("    ").append(cash), 280));
            if (result != null) lines.add(new PlainMessage(result, 280));
            if (!staffed) {
                actions.add(button("hire", prefix + "choose"));
            } else {
                inputs.add(input("amount", "amount", "1.00", 12));
                inputs.add(input("target", "transfer_target", "", CityLedger.MAX_CITY_NAME_LENGTH));
                actions.add(CityTerritoryPanel.button(GUI + "deposit", CityTerritoryPanel.template(prefix + "deposit $(amount)")));
                actions.add(CityTerritoryPanel.button(GUI + "withdraw", CityTerritoryPanel.template(prefix + "withdraw $(amount)")));
                actions.add(button("all", prefix + "all"));
                actions.add(CityTerritoryPanel.button(GUI + "transfer",
                        CityTerritoryPanel.template(prefix + "transfer $(amount)|$(target)")));
                actions.add(button("fire", prefix + "fire"));
            }
        }
        var panel = new CommonDialogData(Component.translatable(GUI + (choose ? "hire" : "title")), Optional.empty(),
                true, false, DialogAction.CLOSE, lines, inputs);
        player.openDialog(Holder.direct(new MultiActionDialog(panel, actions, Optional.of(NoticeDialog.DEFAULT_ACTION), 2)));
    }

    private static PlainMessage line(String key, Object... args) {
        return new PlainMessage(Component.translatable(GUI + key, args), 280);
    }

    private static Input input(String key, String label, String value, int limit) {
        return new Input(key, new TextInput(190, Component.translatable(GUI + label), true, value, limit, Optional.empty()));
    }

    private static ActionButton button(String key, String command) {
        return CityTerritoryPanel.button(GUI + key, run(command));
    }

    private static StaticAction run(String command) { return new StaticAction(new ClickEvent.RunCommand(command)); }
}
