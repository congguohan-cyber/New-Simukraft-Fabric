package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.CityLedger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

final class CitizenRecruitment {
    private CitizenRecruitment() {}

    static int hire(ServerPlayer player) {
        ServerLevel level = player.level();
        CityLedger ledger = CityLedger.get(level);
        var city = ledger.ownedBy(player.getUUID());
        if (city == null || !city.dimensionId().equals(level.dimension().identifier().toString())
                || player.distanceToSqr(Vec3.atCenterOf(city.cityCorePos())) > 36.0D
                || !(level.getBlockState(city.cityCorePos()).getBlock() instanceof CityCoreBlock)) {
            return showResult(player, "near_core", 0);
        }
        if (city.builderId() != null) {
            return showResult(player, "already_hired", 0);
        }

        CitizenEntity builder = spawn(level, city.cityCorePos(), "entity.simukraft.citizen");
        if (builder == null) {
            return showResult(player, "no_space", 0);
        }
        ledger.recordBuilder(city, builder.getUUID());
        var person = city.life(builder.getUUID());
        if (person != null) builder.display(person);
        CitizenVoice.play(level, builder, person, CitizenVoice.Cue.HIRE);
        ResidentialHousing.assignAvailableHome(level, ledger, city);
        SimukraftFabric.LOGGER.info("City {} recruited builder {}", city.cityId(), builder.getUUID());
        return showResult(player, "hired", 1);
    }

    static CitizenEntity spawn(ServerLevel level, BlockPos anchor, String name) {
        CitizenEntity builder = SimukraftFabric.CITIZEN.create(level, EntitySpawnReason.TRIGGERED);
        if (builder == null || !findStandingSpace(level, anchor, builder)) {
            return null;
        }
        builder.setHomeTo(builder.blockPosition(), 6);
        builder.setPersistenceRequired();
        builder.setCustomName(Component.translatable(name));
        builder.setCustomNameVisible(true);
        return level.addFreshEntity(builder) ? builder : null;
    }

    private static boolean findStandingSpace(ServerLevel level, BlockPos core, CitizenEntity builder) {
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos side = core.relative(direction, 2);
            for (int offset = -2; offset <= 1; offset++) {
                BlockPos feet = side.above(offset);
                if (!level.hasChunkAt(feet) || !level.getWorldBorder().isWithinBounds(feet)
                        || level.isOutsideBuildHeight(feet.above())) {
                    continue;
                }
                var floor = level.getBlockState(feet.below());
                if (!level.isEmptyBlock(feet) || !level.isEmptyBlock(feet.above()) || floor.is(Blocks.MAGMA_BLOCK)
                        || !floor.isFaceSturdy(level, feet.below(), Direction.UP)) {
                    continue;
                }
                builder.snapTo(Vec3.atBottomCenterOf(feet));
                if (level.noCollision(builder) && level.isUnobstructed(builder)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static int showResult(ServerPlayer player, String key, int result) {
        player.sendOverlayMessage(Component.translatable("message.simukraft.recruit." + key));
        return result;
    }
}
