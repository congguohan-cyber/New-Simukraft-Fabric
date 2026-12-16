package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.CityLedger;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class CitizenRest {
    private boolean returningHome;
    private BlockPos bedside;

    static boolean isRestTime(ServerLevel level) {
        return Math.floorMod(level.getOverworldClockTime(), 24000L) >= 13000L;
    }

    boolean controlsMovement() {
        return returningHome;
    }

    void tick(ServerLevel level, CitizenEntity citizen) {
        if (level.getGameTime() % 20 != 0) {
            return;
        }
        var ledger = CityLedger.get(level);
        var city = ledger.cityForCitizen(level.dimension().identifier().toString(), citizen.getUUID());
        BlockPos home = city == null ? null : city.homeOf(citizen.getUUID());
        var life = city == null ? null : city.life(citizen.getUUID());
        boolean clinic = life != null && life.ward() != null;
        if (clinic) home = life.ward();
        if ((!clinic && !isRestTime(level) && (life == null || !life.onLeave())) || home == null) {
            if (returningHome) {
                citizen.getNavigation().stop();
            }
            boolean wasSleeping = citizen.getSleepingPos().isPresent();
            returningHome = false;
            wake(level, citizen);
            if (wasSleeping) CitizenVoice.play(level, citizen, life, CitizenVoice.Cue.MORNING);
            bedside = null;
            return;
        }

        if (!returningHome) {
            // Stop the previous work or wander path once, then let the home path run normally.
            citizen.getNavigation().stop();
            returningHome = true;
            CitizenVoice.play(level, citizen, life, CitizenVoice.Cue.EVENING);
        }
        var availability = ResidentialHousing.bedAvailability(level, home, clinic);
        if (citizen.isSleeping()) {
            if (!citizen.getSleepingPos().filter(home::equals).isPresent()
                    || availability == ResidentialHousing.BedAvailability.INVALID) {
                wake(level, citizen);
            }
            return;
        }
        if (availability != ResidentialHousing.BedAvailability.VALID) {
            citizen.getNavigation().stop();
            return;
        }

        var state = level.getBlockState(home);
        if (state.getValue(BlockStateProperties.OCCUPIED) || anotherSleeper(level, citizen, home)) {
            citizen.getNavigation().stop();
            return;
        }
        BlockPos foot = home.relative(state.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite());
        Set<BlockPos> candidates = bedsideCandidates(level, citizen, home, foot);
        if (candidates.contains(citizen.blockPosition())) {
            CitizenVoice.play(level, citizen, life, CitizenVoice.Cue.YAWN);
            sleep(citizen, home, citizen.blockPosition());
            return;
        }
        var navigation = citizen.getNavigation();
        if (!navigation.isDone()) {
            return;
        }
        if (candidates.isEmpty()) {
            return;
        }
        var path = navigation.createPath(candidates, 0);
        if (path != null && path.canReach() && navigation.moveTo(path, 1.0D)) {
            return;
        }
        // The original resident can return directly when there is no route. Limit the fallback
        // to a nearby, collision-free bedside in a loaded chunk.
        for (BlockPos point : candidates) {
            if (citizen.distanceToSqr(Vec3.atBottomCenterOf(point)) <= 32.0D * 32.0D) {
                CitizenVoice.play(level, citizen, life, CitizenVoice.Cue.YAWN);
                sleep(citizen, home, point);
                return;
            }
        }
    }

    private void sleep(CitizenEntity citizen, BlockPos bed, BlockPos stand) {
        bedside = stand.immutable();
        citizen.getNavigation().stop();
        citizen.startSleeping(bed);
    }

    void wake(ServerLevel level, CitizenEntity citizen) {
        BlockPos bed = citizen.getSleepingPos().orElse(null);
        if (bed == null) {
            return;
        }
        if (anotherSleeper(level, citizen, bed)) {
            // A different sleeper owns the native occupied flag.
            citizen.setPose(Pose.STANDING);
            citizen.clearSleepingPos();
        } else {
            citizen.stopSleeping();
        }
        if (bedside != null && canStand(level, citizen, bedside)) {
            citizen.snapTo(Vec3.atBottomCenterOf(bedside));
            citizen.setDeltaMovement(Vec3.ZERO);
        }
    }

    private static boolean anotherSleeper(ServerLevel level, CitizenEntity citizen, BlockPos bed) {
        return !level.getEntitiesOfClass(LivingEntity.class, new AABB(bed).inflate(2.0D),
                entity -> entity != citizen && entity.getSleepingPos().filter(bed::equals).isPresent()).isEmpty();
    }

    private static Set<BlockPos> bedsideCandidates(ServerLevel level, CitizenEntity citizen, BlockPos head, BlockPos foot) {
        Set<BlockPos> positions = new LinkedHashSet<>();
        for (BlockPos part : new BlockPos[] {foot, head}) {
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos candidate = part.relative(side);
                if (!candidate.equals(head) && !candidate.equals(foot) && canStand(level, citizen, candidate)) {
                    positions.add(candidate);
                }
            }
        }
        return positions;
    }

    static boolean canStand(ServerLevel level, CitizenEntity citizen, BlockPos pos) {
        if (!level.hasChunkAt(pos) || level.isOutsideBuildHeight(pos.above())
                || !level.getWorldBorder().isWithinBounds(pos)
                || !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)
                || !level.getBlockState(pos).getFluidState().isEmpty()
                || !level.getBlockState(pos.above()).getFluidState().isEmpty()) {
            return false;
        }
        var space = AABB.ofSize(Vec3.atBottomCenterOf(pos).add(0.0D, 0.9D, 0.0D), 0.6D, 1.8D, 0.6D);
        return level.noCollision(citizen, space) && level.getEntitiesOfClass(LivingEntity.class, space,
                entity -> entity != citizen && !entity.isSpectator()).isEmpty();
    }
}
