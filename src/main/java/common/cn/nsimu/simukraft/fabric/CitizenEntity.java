package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.building.BuildingBlockData;
import common.cn.nsimu.simukraft.city.ConstructionJob;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.CitizenLife;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.OpenDoorGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.goal.WaterAvoidingRandomStrollGoal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

final class CitizenEntity extends PathfinderMob {
    private static final EntityDataAccessor<Integer> SKIN = SynchedEntityData.defineId(CitizenEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> FEMALE = SynchedEntityData.defineId(CitizenEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> WORKING = SynchedEntityData.defineId(CitizenEntity.class, EntityDataSerializers.BOOLEAN);
    // RTS targets are still restricted to 32 blocks. Allow detours around walls and stairs.
    private static final int ORDER_PATH_LENGTH = 48;
    private final ConstructionWork construction = new ConstructionWork();
    private final ProductionWork production = new ProductionWork();
    private long workSwingUntil;
    private boolean seeking;
    private long directedUntil;
    private BlockPos directedTarget;
    private final CitizenRest rest = new CitizenRest();

    CitizenEntity(EntityType<? extends CitizenEntity> type, Level level) {
        super(type, level);
    }

    @Override
    protected CitizenNavigation createNavigation(Level level) {
        return new CitizenNavigation(this, level);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(SKIN, -1);
        builder.define(FEMALE, false);
        builder.define(WORKING, false);
    }

    int skinIndex() { return entityData.get(SKIN); }
    boolean female() { return entityData.get(FEMALE); }
    boolean working() { return entityData.get(WORKING); }
    BuildingBlockData currentBlock(ConstructionJob job) { return construction.currentBlock(job); }

    /** 服务端按市民档案补齐外观；-1 表示尚未分配，客户端回退默认皮肤。 */
    void display(CitizenLife person) {
        entityData.set(SKIN, person.skinIndex());
        entityData.set(FEMALE, person.female());
    }

    /** 测试与调试用：直接指定外观，分配后 tick 不再覆盖。 */
    void display(int index, boolean female) {
        entityData.set(SKIN, index);
        entityData.set(FEMALE, female);
    }

    static AttributeSupplier.Builder attributes() {
        return createMobAttributes().add(Attributes.MAX_HEALTH, 20.0D)
                .add(Attributes.MOVEMENT_SPEED, 0.28D).add(Attributes.FOLLOW_RANGE, 32.0D);
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        // 市民能穿过关闭的木门（回家、上班、消费、就医都要进门），经过后原版目标会把门关回。
        getNavigation().setCanOpenDoors(true);
        goalSelector.addGoal(1, new OpenDoorGoal(this, true));
        goalSelector.addGoal(4, new WaterAvoidingRandomStrollGoal(this, 0.65D) {
            @Override
            public boolean canUse() {
                return level().getGameTime() >= directedUntil && !seeking && !rest.controlsMovement() && !isSleeping() && !construction.isWorking() && !production.isWorking() && super.canUse();
            }

            @Override
            public boolean canContinueToUse() {
                return level().getGameTime() >= directedUntil && !seeking && !rest.controlsMovement() && !isSleeping() && !construction.isWorking() && !production.isWorking() && super.canContinueToUse();
            }
        });
        goalSelector.addGoal(5, new LookAtPlayerGoal(this, Player.class, 6.0F));
        goalSelector.addGoal(6, new RandomLookAroundGoal(this));
    }

    @Override
    public void tick() {
        super.tick();
        if (level() instanceof ServerLevel level && isAlive()) {
            rest.tick(level, this);
            if (entityData.get(SKIN) < 0 && level.getGameTime() % 20 == 0) {
                var city = CityLedger.get(level).cityForCitizen(level.dimension().identifier().toString(), getUUID());
                if (city != null) {
                    var person = city.life(getUUID());
                    if (person != null) display(person);
                }
            }
        }
    }

    @Override
    protected net.minecraft.world.InteractionResult mobInteract(Player player, net.minecraft.world.InteractionHand hand) {
        if (!player.getItemInHand(hand).isEmpty()) return super.mobInteract(player, hand);
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer) {
            LifePanel.inspect(serverPlayer, getUUID());
        }
        return net.minecraft.world.InteractionResult.SUCCESS;
    }

    void releaseBed(ServerLevel level) {
        rest.wake(level, this);
    }

    boolean walkTo(ServerLevel level, BlockPos destination) {
        // Ground navigation cannot plan while stepping down through the air.
        // Keep the approved order until landing instead of continuing a wander.
        if (waitingToLand()) {
            getNavigation().stop();
        } else if (!startRoute(destination)) {
            return false;
        }
        directedTarget = destination.immutable();
        directedUntil = level.getGameTime() + 240;
        return true;
    }

    private boolean waitingToLand() {
        return !onGround() && !isInLiquid() && !isPassenger();
    }

    private boolean startRoute(BlockPos destination) {
        var navigation = getNavigation();
        // Discard the old cached route before searching for another destination.
        navigation.stop();
        var path = navigation.createPath(destination, 0, ORDER_PATH_LENGTH);
        return path != null && path.canReach() && navigation.moveTo(path, 1.0);
    }

    private boolean followingOrder(ServerLevel level) {
        if (directedTarget == null) return false;
        var navigation = getNavigation();
        if (level.getGameTime() < directedUntil && !CitizenRest.isRestTime(level) && !rest.controlsMovement()
                && !isSleeping() && !blockPosition().equals(directedTarget) && level.hasChunkAt(directedTarget)) {
            // A path from an earlier goal may still be active. It must match this order.
            if (!navigation.isDone() && directedTarget.equals(navigation.getPath().getTarget())) return true;
            navigation.stop();
            if (waitingToLand() || startRoute(directedTarget)) return true;
        }
        if (!rest.controlsMovement()) navigation.stop();
        directedTarget = null;
        directedUntil = 0;
        return false;
    }

    @Override
    protected void customServerAiStep(ServerLevel level) {
        super.customServerAiStep(level);
        if (followingOrder(level)) { setWorking(false); return; }
        if (level.getGameTime() % 10 == 0) seeking = CitizenRoutine.occupied(level, this);
        if (seeking) { setWorking(false); return; }
        construction.tick(level, this);
        production.tick(level, this);
        setWorking(!isSleeping() && !rest.controlsMovement() && !CitizenRest.isRestTime(level)
                && level.getGameTime() < workSwingUntil);
    }

    private void setWorking(boolean working) {
        if (!working) workSwingUntil = 0;
        if (entityData.get(WORKING) != working) entityData.set(WORKING, working);
    }

    void swingAtWork(int ticks) {
        swing(net.minecraft.world.InteractionHand.MAIN_HAND);
        workSwingUntil = level().getGameTime() + ticks;
    }
}
