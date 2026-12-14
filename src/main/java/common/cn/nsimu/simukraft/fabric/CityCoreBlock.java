package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.CityPermissionLevel;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.dialog.ActionButton;
import net.minecraft.server.dialog.CommonButtonData;
import net.minecraft.server.dialog.CommonDialogData;
import net.minecraft.server.dialog.ConfirmationDialog;
import net.minecraft.server.dialog.Dialog;
import net.minecraft.server.dialog.DialogAction;
import net.minecraft.server.dialog.MultiActionDialog;
import net.minecraft.server.dialog.NoticeDialog;
import net.minecraft.server.dialog.action.StaticAction;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

final class CityCoreBlock extends Block {
    CityCoreBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return openPanel(level, pos, player);
    }

    @Override
    protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
                                          InteractionHand hand, BlockHitResult hit) {
        return openPanel(level, pos, player);
    }

    static InteractionResult openPanel(Level level, BlockPos pos, Player player) {
        if (!(level instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer serverPlayer)) {
            return InteractionResult.SUCCESS;
        }
        if (DistrictPanel.openLocal(serverPlayer, pos)) return InteractionResult.SUCCESS_SERVER;
        var visit = CityLedger.get(serverLevel).interact(serverPlayer.getUUID(), serverPlayer.getName().getString(),
                serverLevel.dimension().identifier().toString(), pos);
        var city = visit.city();
        if (city == null) {
            serverPlayer.sendOverlayMessage(Component.translatable("message.simukraft.territory.starter_overlap"));
            return InteractionResult.SUCCESS_SERVER;
        }
        String statusKey = switch (visit.status()) {
            case FOUNDED -> {
                SimukraftFabric.LOGGER.info("City core founded city {}", city.cityId());
                yield "gui.simukraft.city_core.created";
            }
            case OWNER -> "gui.simukraft.city_core.owner";
            case VISITOR -> "gui.simukraft.city_core.visitor";
            case ALREADY_FOUNDED -> "gui.simukraft.city_core.already_founded";
            case AREA_UNAVAILABLE -> "message.simukraft.territory.starter_overlap";
        };
        Component mayor = city.members().stream().filter(member -> member.permissionLevel() == CityPermissionLevel.MAYOR)
                .<Component>map(member -> Component.literal(member.playerName()))
                .findFirst().orElse(Component.translatable("gui.simukraft.city_core.unknown_mayor"));
        BlockPos core = city.cityCorePos();
        boolean hasBuilder = city.builderId() != null;
        var lines = new ArrayList<DialogBody>(List.of(
                new PlainMessage(Component.translatable(statusKey), 240),
                new PlainMessage(Component.translatable("gui.simukraft.city_core.name", city.cityName()), 240),
                new PlainMessage(Component.translatable("gui.simukraft.city_core.mayor", mayor), 240),
                new PlainMessage(Component.translatable("gui.simukraft.city_core.funds", city.funds()), 240),
                new PlainMessage(Component.translatable("gui.simukraft.city_core.population", city.population()), 240),
                new PlainMessage(Component.translatable(hasBuilder ? "gui.simukraft.city_core.builder_hired"
                        : "gui.simukraft.city_core.builder_empty"), 240),
                new PlainMessage(Component.translatable("gui.simukraft.city_core.position",
                        core.getX(), core.getY(), core.getZ()), 240)));
        boolean canHire = !hasBuilder && (visit.status() == CityLedger.Status.OWNER || visit.status() == CityLedger.Status.FOUNDED);
        var actions = new ArrayList<ActionButton>();
        if (canHire) actions.add(recruitButton());
        if (pos.equals(core)) {
            CityUpgradePanel.append(serverPlayer, city, lines, actions);
            if (city.hasPermission(serverPlayer.getUUID(), CityPermissionLevel.CITIZEN)) {
                actions.add(DistrictPanel.button(core));
            }
            if (city.hasPermission(serverPlayer.getUUID(), CityPermissionLevel.MAYOR)) {
                actions.add(CityNamingPanel.button(core));
            }
            if (city.hasPermission(serverPlayer.getUUID(), CityPermissionLevel.OFFICIAL)) {
                actions.add(CityTerritoryPanel.button(core));
                actions.add(LifePanel.rosterButton());
                actions.add(WorksPanel.button(WorksPanel.text("list"),WorksPanel.prefix(core)+"list 0"));
            }
        }
        var panel = new CommonDialogData(Component.translatable("gui.simukraft.city_core"), Optional.empty(),
                true, false, DialogAction.CLOSE, lines, List.of());
        Dialog dialog = switch (actions.size()) {
            case 0 -> new NoticeDialog(panel, NoticeDialog.DEFAULT_ACTION);
            case 1 -> new ConfirmationDialog(panel, actions.getFirst(), NoticeDialog.DEFAULT_ACTION);
            default -> new MultiActionDialog(panel, actions, Optional.of(NoticeDialog.DEFAULT_ACTION), actions.size() > 4 ? 2 : 1);
        };
        serverPlayer.openDialog(Holder.direct(dialog));
        return InteractionResult.SUCCESS_SERVER;
    }

    private static ActionButton recruitButton() {
        var button = new CommonButtonData(Component.translatable("gui.simukraft.city_core.recruit"), 150);
        return new ActionButton(button, Optional.of(new StaticAction(new ClickEvent.RunCommand("/simukraft recruit"))));
    }
}
