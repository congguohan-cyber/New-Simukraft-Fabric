package common.cn.nsimu.simukraft.fabric;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.CityPermissionLevel;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.dialog.ActionButton;
import net.minecraft.server.dialog.CommonDialogData;
import net.minecraft.server.dialog.ConfirmationDialog;
import net.minecraft.server.dialog.DialogAction;
import net.minecraft.server.dialog.Input;
import net.minecraft.server.dialog.action.StaticAction;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.dialog.input.TextInput;
import net.minecraft.server.level.ServerPlayer;

final class CityNamingPanel {
    private static final String TITLE = "gui.simukraft.city_name";

    private CityNamingPanel() {}

    static ActionButton button(BlockPos core) {
        return CityTerritoryPanel.button(TITLE, action(commandPrefix(core)));
    }

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return Commands.literal("cityname").then(Commands.argument("core", BlockPosArgument.blockPos())
                .executes(context -> request(context.getSource().getPlayerOrException(),
                        BlockPosArgument.getBlockPos(context, "core"), null, false))
                .then(Commands.literal("back").executes(context -> request(context.getSource().getPlayerOrException(),
                        BlockPosArgument.getBlockPos(context, "core"), null, true)))
                .then(Commands.literal("save").executes(context -> request(context.getSource().getPlayerOrException(),
                        BlockPosArgument.getBlockPos(context, "core"), "", false))
                        .then(Commands.argument("name", StringArgumentType.greedyString())
                        .executes(context -> request(context.getSource().getPlayerOrException(),
                                BlockPosArgument.getBlockPos(context, "core"),
                                StringArgumentType.getString(context, "name"), false)))));
    }

    private static int request(ServerPlayer player, BlockPos core, String name, boolean back) {
        var city = CityTerritoryPanel.managedCity(player, core);
        if (city == null) return 0;
        if (!city.hasPermission(player.getUUID(), CityPermissionLevel.MAYOR)) {
            message(player, CityLedger.RenameStatus.NO_PERMISSION, city);
            return 0;
        }
        if (back) {
            CityCoreBlock.openPanel(player.level(), core, player);
            return 1;
        }
        if (name == null) {
            open(player, city);
            return 1;
        }
        var result = CityLedger.get(player.level()).renameCity(city, player.getUUID(), name);
        message(player, result, city);
        if (result == CityLedger.RenameStatus.RENAMED || result == CityLedger.RenameStatus.UNCHANGED) {
            CityCoreBlock.openPanel(player.level(), core, player);
            return 1;
        }
        open(player, city);
        return 0;
    }

    private static void message(ServerPlayer player, CityLedger.RenameStatus status, CityData city) {
        player.sendSystemMessage(Component.translatable("message.simukraft.city_name."
                + status.name().toLowerCase(Locale.ROOT), city.cityName()));
    }

    private static void open(ServerPlayer player, CityData city) {
        var core = city.cityCorePos();
        var name = new Input("name", new TextInput(180, Component.translatable(TITLE + ".field"), true,
                city.cityName(), CityLedger.MAX_CITY_NAME_LENGTH, Optional.empty()));
        var dialog = new CommonDialogData(Component.translatable(TITLE), Optional.empty(), true, false,
                DialogAction.CLOSE, List.of(new PlainMessage(Component.translatable(TITLE + ".rules"), 240)),
                List.of(name));
        String command = commandPrefix(core);
        player.openDialog(Holder.direct(new ConfirmationDialog(dialog,
                CityTerritoryPanel.button(TITLE + ".save", CityTerritoryPanel.template(command + " save $(name)")),
                CityTerritoryPanel.button(TITLE + ".back", action(command + " back")))));
    }

    private static String commandPrefix(BlockPos core) {
        return "/simukraft cityname " + CityTerritoryPanel.coordinates(core);
    }

    private static StaticAction action(String command) {
        return new StaticAction(new ClickEvent.RunCommand(command));
    }
}
