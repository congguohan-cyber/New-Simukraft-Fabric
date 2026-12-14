package common.cn.nsimu.simukraft.fabric;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.CityLevelDefinition;
import common.cn.nsimu.simukraft.city.CityLevelDefinitionLoader;
import common.cn.nsimu.simukraft.city.CityPermissionLevel;
import common.cn.nsimu.simukraft.city.CityUpgradeService;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.dialog.ActionButton;
import net.minecraft.server.dialog.CommonButtonData;
import net.minecraft.server.dialog.action.StaticAction;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.level.ServerPlayer;

final class CityUpgradePanel {
    private CityUpgradePanel() {}

    static void append(ServerPlayer player, CityData city, List<DialogBody> lines, List<ActionButton> actions) {
        int level = city.cityLevel();
        var definitions = CityLevelDefinitionLoader.INSTANCE;
        var current = definitions.definition(level);
        line(lines, "gui.simukraft.city_upgrade.level", level, current == null ? "" : current.displayName());
        var pending = city.upgradeState();
        if (pending.active()) {
            long remaining = Math.max(0, pending.startedAt() + pending.durationTicks() - player.level().getGameTime());
            line(lines, "gui.simukraft.city_upgrade.pending", pending.targetLevel(), (remaining + 19) / 20);
            return;
        }
        if (!city.hasPermission(player.getUUID(), CityPermissionLevel.OFFICIAL)) return;
        var next = definitions.nextLevel(level);
        if (next == null) {
            line(lines, "gui.simukraft.city_upgrade.max_level");
            return;
        }
        line(lines, "gui.simukraft.city_upgrade.requirements", next.level(), next.displayName(),
                city.population(), next.requiredPopulation(), next.requiredFunds(), (next.durationTicks() + 19) / 20);
        line(lines, "gui.simukraft.city_upgrade.unlocks", capacity(next.unlockedChunks()), capacity(next.unlockedEnclaves()));
        for (var requirement : next.items()) {
            line(lines, "gui.simukraft.city_upgrade.item", itemName(requirement), requirement.count());
        }
        var core = city.cityCorePos();
        String command = "/simukraft upgrade %d %d %d %d %d"
                .formatted(core.getX(), core.getY(), core.getZ(), level, next.level());
        var button = new CommonButtonData(Component.translatable("gui.simukraft.city_upgrade.button"), 150);
        actions.add(new ActionButton(button, Optional.of(new StaticAction(new ClickEvent.RunCommand(command)))));
    }

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return Commands.literal("upgrade").then(Commands.argument("core", BlockPosArgument.blockPos())
                .then(Commands.argument("expected", IntegerArgumentType.integer(1, CityLevelDefinition.MAX_LEVEL))
                .then(Commands.argument("target", IntegerArgumentType.integer(1, CityLevelDefinition.MAX_LEVEL))
                .executes(context -> request(context.getSource().getPlayerOrException(),
                        BlockPosArgument.getBlockPos(context, "core"),
                        IntegerArgumentType.getInteger(context, "expected"),
                        IntegerArgumentType.getInteger(context, "target"))))));
    }

    private static int request(ServerPlayer player, BlockPos core, int expected, int target) {
        var level = player.level();
        if (!player.blockPosition().closerThan(core, 8.0D)
                || !level.hasChunkAt(core) || !(level.getBlockState(core).getBlock() instanceof CityCoreBlock)) {
            player.sendSystemMessage(Component.translatable("message.simukraft.city_upgrade.near_core"));
            return 0;
        }
        var city = CityLedger.get(level).at(level.dimension().identifier().toString(), core);
        var result = CityUpgradeService.start(player, city, expected, target);
        player.sendSystemMessage(Component.translatable("message.simukraft.city_upgrade."
                + result.name().toLowerCase(Locale.ROOT)));
        if (result == CityUpgradeService.Status.STARTED) {
            CityCoreBlock.openPanel(level, core, player);
            return 1;
        }
        return 0;
    }

    private static Component itemName(CityLevelDefinition.ItemRequirement requirement) {
        if (!requirement.displayName().isEmpty()) return Component.literal(requirement.displayName());
        if (requirement.isTag()) return Component.literal(requirement.serializedId());
        return BuiltInRegistries.ITEM.get(requirement.itemId())
                .map(item -> item.value().getDefaultInstance().getHoverName())
                .orElseGet(() -> Component.literal(requirement.serializedId()));
    }

    private static Component capacity(int limit) {
        return limit < 0 ? Component.translatable("gui.simukraft.territory.unlimited") : Component.literal(Integer.toString(limit));
    }

    private static void line(List<DialogBody> lines, String key, Object... arguments) {
        lines.add(new PlainMessage(Component.translatable(key, arguments), 240));
    }
}
