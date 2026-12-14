package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.CityLedger;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.dialog.CommonDialogData;
import net.minecraft.server.dialog.DialogAction;
import net.minecraft.server.dialog.NoticeDialog;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.BlockHitResult;

final class ResidentialControlBoxBlock extends Block {
    static final Identifier ID = Identifier.fromNamespaceAndPath("simukraft", "residential_control_box");

    ResidentialControlBoxBlock(Properties properties) {
        super(properties.mapColor(MapColor.METAL).strength(1.0F).sound(SoundType.METAL).pushReaction(PushReaction.BLOCK));
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return InteractionResult.SUCCESS;
        }
        var serverLevel = serverPlayer.level();
        var ledger = CityLedger.get(serverLevel);
        var city = ledger.cityForResidence(serverLevel.dimension().identifier().toString(), pos);
        var house = city == null ? null : city.residences().stream()
                .filter(residence -> residence.controlBoxes().contains(pos)).findFirst().orElse(null);
        var name = house == null ? Component.translatable("gui.residential_control_box.unknown_building")
                : Component.literal(house.name());
        var beds = house == null ? List.<BlockPos>of() : house.beds().stream()
                .filter(bed -> ResidentialHousing.bedAvailability(serverLevel, bed)
                        != ResidentialHousing.BedAvailability.INVALID).toList();
        var occupants = new ArrayList<Component>();
        if (city != null && city.builderHome() != null && beds.contains(city.builderHome())) {
            var builder = serverLevel.getEntity(city.builderId());
            occupants.add(builder == null ? Component.translatable("entity.simukraft.citizen") : builder.getName());
        }
        if (city != null) {
            for (var resident : city.residents()) {
                var home = city.homeOf(resident);
                if (home != null && beds.contains(home)) {
                    var entity = serverLevel.getEntity(resident);
                    occupants.add(entity == null ? Component.translatable("entity.simukraft.resident") : entity.getName());
                }
            }
        }
        var residents = occupants.isEmpty() ? Component.translatable("gui.residential_control_box.no_resident")
                : Component.empty();
        for (int index = 0; index < occupants.size(); index++) {
            if (index > 0) {
                residents.append(", ");
            }
            residents.append(occupants.get(index));
        }
        residents.append(" ").append(Component.translatable("gui.residential_control_box.capacity", occupants.size(), beds.size()));
        var lines = new ArrayList<PlainMessage>();
        lines.add(new PlainMessage(Component.translatable("gui.residential_control_box.building_line", name), 240));
        lines.add(new PlainMessage(Component.translatable("gui.residential_control_box.resident_line", residents), 240));
        if (house == null) {
            lines.add(new PlainMessage(Component.translatable("message.simukraft.residential_control_box.no_building"), 240));
        } else {
            lines.add(new PlainMessage(Component.translatable("gui.residential_control_box.households", house.households().size()), 240));
        }
        var panel = new CommonDialogData(Component.translatable("gui.residential_control_box.title"), Optional.empty(),
                true, false, DialogAction.CLOSE, List.copyOf(lines), List.of());
        serverPlayer.openDialog(Holder.direct(new NoticeDialog(panel, NoticeDialog.DEFAULT_ACTION)));
        return InteractionResult.SUCCESS_SERVER;
    }

    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        super.affectNeighborsAfterRemoval(state, level, pos, moved);
        if (!(level.getBlockState(pos).getBlock() instanceof ResidentialControlBoxBlock)) {
            CityLedger.get(level).removeResidence(level.dimension().identifier().toString(), pos);
        }
    }
}
