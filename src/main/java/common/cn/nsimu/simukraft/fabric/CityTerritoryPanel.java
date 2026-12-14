package common.cn.nsimu.simukraft.fabric;

import com.google.gson.JsonPrimitive;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.JsonOps;
import common.cn.nsimu.simukraft.city.CityClaimService;
import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.CityLevelDefinition;
import common.cn.nsimu.simukraft.city.CityLevelDefinitionLoader;
import common.cn.nsimu.simukraft.city.CityPermissionLevel;
import java.util.ArrayList;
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
import net.minecraft.server.dialog.CommonButtonData;
import net.minecraft.server.dialog.CommonDialogData;
import net.minecraft.server.dialog.ConfirmationDialog;
import net.minecraft.server.dialog.DialogAction;
import net.minecraft.server.dialog.Input;
import net.minecraft.server.dialog.MultiActionDialog;
import net.minecraft.server.dialog.NoticeDialog;
import net.minecraft.server.dialog.action.Action;
import net.minecraft.server.dialog.action.CommandTemplate;
import net.minecraft.server.dialog.action.ParsedTemplate;
import net.minecraft.server.dialog.action.StaticAction;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.dialog.input.TextInput;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;

final class CityTerritoryPanel {
    private CityTerritoryPanel() {}

    static ActionButton button(BlockPos core) {
        return button("gui.simukraft.territory.title", run(coordinates(core) + " open"));
    }

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return Commands.literal("territory").then(Commands.argument("core", BlockPosArgument.blockPos())
                .then(Commands.literal("open").executes(context -> handle(context, Request.OPEN)))
                .then(CityTerritoryBatchPanel.command())
                .then(Commands.argument("chunk_x", IntegerArgumentType.integer())
                .then(Commands.argument("chunk_z", IntegerArgumentType.integer())
                .executes(context -> handle(context, Request.QUOTE))
                .then(Commands.literal("release")
                    .executes(context -> handle(context, Request.RELEASE_PREVIEW))
                    .then(Commands.literal("confirm").executes(context -> handle(context, Request.RELEASE))))
                .then(Commands.argument("price", IntegerArgumentType.integer(1))
                .executes(context -> handle(context, Request.BUY))))));
    }

    private static int handle(CommandContext<CommandSourceStack> context, Request request) throws CommandSyntaxException {
        var player = context.getSource().getPlayerOrException();
        var core = BlockPosArgument.getBlockPos(context, "core");
        var city = managedCity(player, core);
        if (city == null) return 0;
        if (request == Request.OPEN) {
            var center = ChunkPos.containing(core);
            open(player, city, center.x() + 2, center.z());
            return 1;
        }
        int x = IntegerArgumentType.getInteger(context, "chunk_x");
        int z = IntegerArgumentType.getInteger(context, "chunk_z");
        if (request == Request.RELEASE_PREVIEW || request == Request.RELEASE) {
            return handleRelease(player, city, x, z, request == Request.RELEASE);
        }
        if (request == Request.QUOTE) {
            var quote = CityClaimService.quote(player, city, x, z);
            if (quote.status() == CityClaimService.Status.AVAILABLE) {
                confirm(player, city, x, z, quote.priceCents());
                return 1;
            }
            report(player, quote, x, z);
            open(player, city, x, z);
            return 0;
        }
        var quote = CityClaimService.buy(player, city, x, z, IntegerArgumentType.getInteger(context, "price"));
        report(player, quote, x, z);
        open(player, city, x, z);
        return quote.status() == CityClaimService.Status.PURCHASED ? 1 : 0;
    }

    static CityData managedCity(ServerPlayer player, BlockPos core) {
        var level = player.level();
        if (!player.blockPosition().closerThan(core, 8.0D) || !level.hasChunkAt(core)
                || !(level.getBlockState(core).getBlock() instanceof CityCoreBlock)) {
            player.sendSystemMessage(Component.translatable("message.simukraft.city_upgrade.near_core"));
            return null;
        }
        var city = CityLedger.get(level).at(level.dimension().identifier().toString(), core);
        if (city == null || !city.hasPermission(player.getUUID(), CityPermissionLevel.OFFICIAL)) {
            player.sendSystemMessage(Component.translatable("message.simukraft.territory.no_permission"));
            return null;
        }
        return city;
    }

    private static int handleRelease(ServerPlayer player, CityData city, int x, int z, boolean confirmed) {
        var status = confirmed ? CityClaimService.release(player, city, x, z)
                : CityClaimService.checkRelease(player, city, x, z);
        if (status == CityClaimService.ReleaseStatus.AVAILABLE) {
            var panel = dialog(List.of(line("gui.simukraft.territory.release_confirm", x, z)), List.of());
            String command = coordinates(city.cityCorePos()) + " " + x + " " + z + " release confirm";
            player.openDialog(Holder.direct(new ConfirmationDialog(panel,
                    button("gui.simukraft.territory.release_confirm_button", run(command)), button(city.cityCorePos()))));
            return 1;
        }
        reportRelease(player, status, x, z);
        open(player, city, x, z);
        return status == CityClaimService.ReleaseStatus.RELEASED ? 1 : 0;
    }

    private static void open(ServerPlayer player, CityData city, int x, int z) {
        var definition = CityLevelDefinitionLoader.INSTANCE.definition(city.cityLevel());
        int limit = definition == null ? CityLevelDefinition.UNLIMITED : definition.unlockedChunks();
        Object capacity = limit < 0 ? Component.translatable("gui.simukraft.territory.unlimited") : limit;
        var panel = dialog(List.of(
                line("gui.simukraft.territory.capacity", city.claimedChunkCount(), capacity, city.funds()),
                line("gui.simukraft.territory.coordinates")),
                List.of(input("chunk_x", "Chunk X", x), input("chunk_z", "Chunk Z", z)));
        String command = "/simukraft territory " + coordinates(city.cityCorePos()) + " $(chunk_x) $(chunk_z)";
        var actions = new ArrayList<>(List.of(
                button("gui.simukraft.territory.quote", template(command)),
                button("gui.simukraft.territory.release", template(command + " release")),
                CityTerritoryBatchPanel.button(city.cityCorePos())));
        if (CityTerritoryMap.canOpen(player)) {
            actions.add(button(CityTerritoryMap.TITLE, run(coordinates(city.cityCorePos()) + " batch map")));
        }
        player.openDialog(Holder.direct(new MultiActionDialog(panel, actions, Optional.of(NoticeDialog.DEFAULT_ACTION), 2)));
    }

    private static void confirm(ServerPlayer player, CityData city, int x, int z, int price) {
        var panel = dialog(List.of(line("gui.simukraft.territory.confirm", x, z, price / 100.0)), List.of());
        String command = coordinates(city.cityCorePos()) + " " + x + " " + z + " " + price;
        player.openDialog(Holder.direct(new ConfirmationDialog(panel,
                button("gui.simukraft.territory.buy", run(command)), button(city.cityCorePos()))));
    }

    static void reportRelease(ServerPlayer player, CityClaimService.ReleaseStatus status, int x, int z) {
        player.sendSystemMessage(Component.translatable("message.simukraft.territory.release_"
                + status.name().toLowerCase(Locale.ROOT), x, z));
    }

    static void report(ServerPlayer player, CityClaimService.Quote quote, int x, int z) {
        Object[] arguments = switch (quote.status()) {
            case PURCHASED -> new Object[] {x, z, quote.priceCents() / 100.0};
            case CHUNK_LIMIT, ENCLAVE_LIMIT -> new Object[] {quote.limit()};
            case NOT_ENOUGH_FUNDS -> new Object[] {quote.priceCents() / 100.0};
            default -> new Object[0];
        };
        player.sendSystemMessage(Component.translatable("message.simukraft.territory."
                + quote.status().name().toLowerCase(Locale.ROOT), arguments));
    }

    static String coordinates(BlockPos core) {
        return "%d %d %d".formatted(core.getX(), core.getY(), core.getZ());
    }

    static Action run(String arguments) {
        return new StaticAction(new ClickEvent.RunCommand("/simukraft territory " + arguments));
    }

    static CommandTemplate template(String command) {
        return new CommandTemplate(ParsedTemplate.CODEC.parse(JsonOps.INSTANCE, new JsonPrimitive(command)).getOrThrow());
    }

    static ActionButton button(String key, Action action) {
        return new ActionButton(new CommonButtonData(Component.translatable(key), 150), Optional.of(action));
    }

    static Input input(String key, String label, int value) {
        return new Input(key, new TextInput(150, Component.literal(label), true,
                Integer.toString(value), 11, Optional.empty()));
    }

    static PlainMessage line(String key, Object... arguments) {
        return new PlainMessage(Component.translatable(key, arguments), 240);
    }

    static CommonDialogData dialog(List<DialogBody> lines, List<Input> inputs) {
        return new CommonDialogData(Component.translatable("gui.simukraft.territory.title"), Optional.empty(),
                true, false, DialogAction.CLOSE, lines, inputs);
    }

    private enum Request { OPEN, QUOTE, BUY, RELEASE_PREVIEW, RELEASE }
}
