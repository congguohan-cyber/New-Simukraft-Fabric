package common.cn.nsimu.simukraft.fabric;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import common.cn.nsimu.simukraft.city.CityClaimService;
import common.cn.nsimu.simukraft.city.CityData;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.server.dialog.ActionButton;
import net.minecraft.server.dialog.ConfirmationDialog;
import net.minecraft.server.dialog.MultiActionDialog;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;

final class CityTerritoryBatchPanel {
    private CityTerritoryBatchPanel() {}

    static ActionButton button(BlockPos core) {
        return CityTerritoryPanel.button("gui.simukraft.territory.batch",
                CityTerritoryPanel.run(CityTerritoryPanel.coordinates(core) + " batch"));
    }

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return Commands.literal("batch").executes(CityTerritoryBatchPanel::open)
                .then(operation("buy", true, false))
                .then(operation("release", false, false))
                .then(Commands.literal("map").executes(context -> openMap(context, false))
                        .then(Commands.argument("map_x", IntegerArgumentType.integer())
                                .then(Commands.argument("map_z", IntegerArgumentType.integer())
                                        .executes(context -> openMap(context, true))
                                        .then(operation("buy", true, true))
                                        .then(operation("release", false, true)))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> operation(String command, boolean buy, boolean map) {
        return Commands.literal(command)
                .then(Commands.argument("start_x", IntegerArgumentType.integer())
                .then(Commands.argument("start_z", IntegerArgumentType.integer())
                .then(Commands.argument("end_x", IntegerArgumentType.integer())
                .then(Commands.argument("end_z", IntegerArgumentType.integer())
                .executes(context -> process(context, buy, false, map))
                .then(Commands.literal("confirm").executes(context -> process(context, buy, true, map)))))));
    }

    private static int openMap(CommandContext<CommandSourceStack> context, boolean recentered) throws CommandSyntaxException {
        var player = context.getSource().getPlayerOrException();
        var city = CityTerritoryPanel.managedCity(player, BlockPosArgument.getBlockPos(context, "core"));
        if (city == null) return 0;
        var center = recentered ? mapCenter(context) : ChunkPos.containing(city.cityCorePos());
        return CityTerritoryMap.open(player, city, center) ? 1 : 0;
    }

    private static ChunkPos mapCenter(CommandContext<CommandSourceStack> context) {
        return new ChunkPos(IntegerArgumentType.getInteger(context, "map_x"),
                IntegerArgumentType.getInteger(context, "map_z"));
    }

    private static int open(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        var player = context.getSource().getPlayerOrException();
        var core = BlockPosArgument.getBlockPos(context, "core");
        var city = CityTerritoryPanel.managedCity(player, core);
        if (city == null) return 0;
        var center = ChunkPos.containing(core);
        open(player, city, center.x() + 2, center.z(), center.x() + 2, center.z());
        return 1;
    }

    private static void open(ServerPlayer player, CityData city, int x1, int z1, int x2, int z2) {
        var core = city.cityCorePos();
        var dialog = CityTerritoryPanel.dialog(List.of(CityTerritoryPanel.line("gui.simukraft.territory.batch_coordinates")),
                List.of(CityTerritoryPanel.input("start_x", "X1", x1), CityTerritoryPanel.input("start_z", "Z1", z1),
                        CityTerritoryPanel.input("end_x", "X2", x2), CityTerritoryPanel.input("end_z", "Z2", z2)));
        String command = "/simukraft territory " + CityTerritoryPanel.coordinates(core) + " batch ";
        String fields = " $(start_x) $(start_z) $(end_x) $(end_z)";
        player.openDialog(Holder.direct(new MultiActionDialog(dialog, List.of(
                CityTerritoryPanel.button("gui.simukraft.territory.batch_buy", CityTerritoryPanel.template(command + "buy" + fields)),
                CityTerritoryPanel.button("gui.simukraft.territory.batch_release", CityTerritoryPanel.template(command + "release" + fields))),
                Optional.of(CityTerritoryPanel.button(core)), 2)));
    }

    private static int process(CommandContext<CommandSourceStack> context, boolean buy, boolean confirmed, boolean map)
            throws CommandSyntaxException {
        var player = context.getSource().getPlayerOrException();
        var core = BlockPosArgument.getBlockPos(context, "core");
        var city = CityTerritoryPanel.managedCity(player, core);
        if (city == null) return 0;
        int x1 = IntegerArgumentType.getInteger(context, "start_x");
        int z1 = IntegerArgumentType.getInteger(context, "start_z");
        int x2 = IntegerArgumentType.getInteger(context, "end_x");
        int z2 = IntegerArgumentType.getInteger(context, "end_z");
        var center = map ? mapCenter(context) : null;
        if (center != null && !center.isValid()) {
            player.sendSystemMessage(Component.translatable("message.simukraft.territory.outside_world"));
            return 0;
        }
        var selection = CityClaimService.selection(x1, z1, x2, z2);
        if (selection.chunks().isEmpty()) {
            player.sendSystemMessage(Component.translatable("message.simukraft.territory.outside_world"));
            returnToSelection(player, city, center, x1, z1, x2, z2);
            return 0;
        }
        if (confirmed) {
            int changed = buy ? buy(player, city, selection) : release(player, city, selection);
            returnToSelection(player, city, center, x1, z1, x2, z2);
            return changed;
        }
        var lines = new ArrayList<DialogBody>();
        lines.add(CityTerritoryPanel.line("gui.simukraft.territory.batch_selection", x1, z1, x2, z2,
                selection.chunks().size()));
        if (selection.truncated()) lines.add(CityTerritoryPanel.line("gui.simukraft.territory.batch_limit"));
        lines.add(CityTerritoryPanel.line(buy ? "gui.simukraft.territory.batch_buy_note"
                : "gui.simukraft.territory.batch_release_note"));
        String selectionCommand = center == null ? CityTerritoryPanel.coordinates(core) + " batch"
                : CityTerritoryMap.command(core, center);
        String command = selectionCommand + (buy ? " buy" : " release")
                + " %d %d %d %d confirm".formatted(x1, z1, x2, z2);
        var back = center == null ? button(core) : CityTerritoryPanel.button(CityTerritoryMap.TITLE,
                CityTerritoryPanel.run(selectionCommand));
        player.openDialog(Holder.direct(new ConfirmationDialog(CityTerritoryPanel.dialog(lines, List.of()),
                CityTerritoryPanel.button(buy ? "gui.simukraft.territory.batch_confirm_buy"
                        : "gui.simukraft.territory.batch_confirm_release", CityTerritoryPanel.run(command)), back)));
        return 1;
    }

    private static void returnToSelection(ServerPlayer player, CityData city, ChunkPos center, int x1, int z1, int x2, int z2) {
        if (center == null || !CityTerritoryMap.open(player, city, center)) open(player, city, x1, z1, x2, z2);
    }

    private static int buy(ServerPlayer player, CityData city, CityClaimService.Selection selection) {
        var result = CityClaimService.buyBatch(player, city, selection);
        player.sendSystemMessage(Component.translatable("message.simukraft.territory.batch_bought",
                result.purchased(), result.failed(), result.priceCents() / 100.0));
        if (result.purchased() == 0 && result.firstFailure() != null) {
            CityTerritoryPanel.report(player, result.firstFailure(), 0, 0);
        }
        return result.purchased();
    }

    private static int release(ServerPlayer player, CityData city, CityClaimService.Selection selection) {
        var result = CityClaimService.releaseBatch(player, city, selection);
        player.sendSystemMessage(Component.translatable("message.simukraft.territory.batch_released",
                result.released(), result.skipped()));
        if (result.released() == 0 && result.firstFailure() != null) {
            CityTerritoryPanel.reportRelease(player, result.firstFailure(), 0, 0);
        }
        return result.released();
    }
}
