package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.building.ConstructionPhase;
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
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

final class CitizenEntity extends PathfinderMob {
    private static final EntityDataAccessor<Integer> SKIN = SynchedEntityData.defineId(CitizenEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> FEMALE = SynchedEntityData.defineId(CitizenEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> WORKING = SynchedEntityData.defineId(CitizenEntity.class, EntityDataSerializers.BOOLEAN);
    private final ConstructionWork construction = new ConstructionWork();
    private final ProductionWork production = new ProductionWork();
    private boolean seeking;
    private long directedUntil;
    private BlockPos directedTarget;
    private final CitizenRest rest = new CitizenRest();

    CitizenEntity(EntityType<? extends CitizenEntity> type, Level level) {
        super(type, level);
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
            tickVoice(level);
        }
    }

    private void tickVoice(ServerLevel level) {
        if (isSleeping()) return;
        int stagger = Math.floorMod(getUUID().hashCode(), 80);
        int phase = tickCount + stagger;
        boolean builderScan = phase % 20 == 0;
        boolean zombieScan = phase % 60 == 0;
        boolean talkScan = phase % 80 == 0;
        if (!builderScan && !talkScan) return;
        var city = CityLedger.get(level).cityForCitizen(level.dimension().identifier().toString(), getUUID());
        if (city == null) return;
        var data = city.life(getUUID());
        AABB around = zombieScan || talkScan ? getBoundingBox().inflate(8.0D, 3.0D, 8.0D) : null;
        if (zombieScan && !level.getEntitiesOfClass(Zombie.class, around,
                zombie -> zombie.isAlive() && !zombie.isBaby()).isEmpty()) {
            CitizenVoice.play(level, this, data, CitizenVoice.Cue.FLEE);
            return;
        }
        if (builderScan && CitizenVoice.hasActiveBuildTask(level, getUUID())) {
            CitizenVoice.tryBuilderApproach(level, this, data);
            return;
        }
        if (!talkScan) return;
        if (!level.getEntitiesOfClass(Player.class, around, player -> player.isAlive() && !player.isSpectator()).isEmpty()) {
            CitizenVoice.play(level, this, data, CitizenVoice.nearbyTalkCue(getUUID(), level.getGameTime()));
        }
    }

    @Override
    protected net.minecraft.world.InteractionResult mobInteract(Player player, net.minecraft.world.InteractionHand hand) {
        if (!player.getItemInHand(hand).isEmpty()) return super.mobInteract(player, hand);
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer) {
            LifePanel.inspect(serverPlayer, getUUID());
            var city = CityLedger.get(serverPlayer.level()).cityForCitizen(
                    serverPlayer.level().dimension().identifier().toString(), getUUID());
            CitizenVoice.play(serverPlayer.level(), this, city == null ? null : city.life(getUUID()), CitizenVoice.Cue.PANEL);
        }
        return net.minecraft.world.InteractionResult.SUCCESS;
    }

    void releaseBed(ServerLevel level) {
        rest.wake(level, this);
    }

    boolean walkTo(ServerLevel level, BlockPos destination) {
        var path = getNavigation().createPath(destination, 0);
        if (path == null || !path.canReach() || !getNavigation().moveTo(path, 1.0)) return false;
        directedTarget = destination.immutable();
        directedUntil = level.getGameTime() + 240;
        return true;
    }

    private boolean followingOrder(ServerLevel level) {
        if (directedTarget == null) return false;
        var navigation = getNavigation();
        if (level.getGameTime() < directedUntil && !CitizenRest.isRestTime(level) && !rest.controlsMovement()
                && !isSleeping() && !blockPosition().equals(directedTarget) && level.hasChunkAt(directedTarget)) {
            // Ending the previous wander goal can stop a path just issued by an RTS command.
            if (!navigation.isDone()) return true;
            var retry = navigation.createPath(directedTarget, 0);
            if (retry != null && retry.canReach() && navigation.moveTo(retry, 1.0)) return true;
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
        boolean working = visuallyWorking(level);
        if (entityData.get(WORKING) != working) entityData.set(WORKING, working);
    }

    private void setWorking(boolean working) {
        if (entityData.get(WORKING) != working) entityData.set(WORKING, working);
    }

    /** 施工挥臂只在真正干活时播放：走路、停工、休息、夜里都不算。 */
    private boolean visuallyWorking(ServerLevel level) {
        if (isSleeping() || rest.controlsMovement() || CitizenRest.isRestTime(level)) return false;
        if (production.isWorking()) return true;
        if (!construction.isWorking()) return false;
        var city = CityLedger.get(level).cityForConstructionWorker(level.dimension().identifier().toString(), getUUID());
        if (city == null) return false;
        var job = city.jobForWorker(getUUID());
        if (job == null) return false;
        if (job.planningActive()) return true;
        var phase = job.phase();
        return phase == ConstructionPhase.QUEUED || phase == ConstructionPhase.ROUTE || phase == ConstructionPhase.WORKING;
    }
}
