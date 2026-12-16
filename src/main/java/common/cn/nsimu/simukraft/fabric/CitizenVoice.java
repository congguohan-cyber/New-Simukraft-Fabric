package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.building.ConstructionPhase;
import common.cn.nsimu.simukraft.city.CitizenLife;
import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.ConstructionJob;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;

/** NPC 语音：按性别/年龄选事件，同类有冷却，避免建造和闲聊刷屏。 */
final class CitizenVoice {
    enum Cue { HURT, PANEL, GREET, MORNING, EVENING, SICK, HIRE, EAT_BURGER, EAT_BAKERY, FULL, PREGNANT, BIRTH, YAWN, SHEARS, BUILD, FLEE, CHAT }
    enum MealKind { BURGER, BAKERY, OTHER }

    static final long AMBIENT_LOCK_TICKS = 100L;
    private static final float BUILD_APPROACH_CHANCE = 0.4F;
    private static final ConcurrentMap<String, Long> COOLDOWNS = new ConcurrentHashMap<>();
    private static final ConcurrentMap<String, Long> AMBIENT_LOCKS = new ConcurrentHashMap<>();
    private static final ConcurrentMap<UUID, Set<UUID>> BUILD_NEARBY = new ConcurrentHashMap<>();
    private static final ConcurrentMap<UUID, AtomicInteger> PLAYS = new ConcurrentHashMap<>();

    private CitizenVoice() {}

    static boolean play(ServerLevel level, CitizenEntity entity, CitizenLife data, Cue cue) {
        if (level == null || entity == null || cue == null || !entity.isAlive()) return false;
        long gameTime = level.getGameTime();
        if (isCoolingDown(entity.getUUID(), cue, gameTime)) return false;
        if (isAmbientCue(cue) && !tryAmbientLock(level.dimension().identifier().toString(), gameTime)) return false;
        markCooldown(entity.getUUID(), cue, gameTime);
        SoundEvent sound = resolve(data, cue);
        if (sound == null) return false;
        level.playSound(null, entity.blockPosition(), sound, SoundSource.NEUTRAL, volume(cue), 1.0F);
        PLAYS.computeIfAbsent(entity.getUUID(), key -> new AtomicInteger()).incrementAndGet();
        return true;
    }

    static int playsOf(UUID uuid) {
        AtomicInteger count = uuid == null ? null : PLAYS.get(uuid);
        return count == null ? 0 : count.get();
    }

    /** 玩家靠近正在施工的建筑工时，有几率只播一次施工语音。 */
    static void tryBuilderApproach(ServerLevel level, CitizenEntity entity, CitizenLife data) {
        if (!hasActiveBuildTask(level, entity.getUUID())) {
            BUILD_NEARBY.remove(entity.getUUID());
            return;
        }
        AABB around = entity.getBoundingBox().inflate(8.0D, 3.0D, 8.0D);
        Set<UUID> nearby = new HashSet<>();
        for (Player player : level.getEntitiesOfClass(Player.class, around, p -> p.isAlive() && !p.isSpectator())) {
            nearby.add(player.getUUID());
        }
        Set<UUID> previous = BUILD_NEARBY.getOrDefault(entity.getUUID(), Set.of());
        boolean arrived = nearby.stream().anyMatch(id -> !previous.contains(id));
        if (nearby.isEmpty()) BUILD_NEARBY.remove(entity.getUUID());
        else BUILD_NEARBY.put(entity.getUUID(), nearby);
        if (arrived && entity.getRandom().nextFloat() < BUILD_APPROACH_CHANCE) {
            play(level, entity, data, Cue.BUILD);
        }
    }

    /** 走近先问好，问好还在冷却时才闲聊。 */
    static Cue nearbyTalkCue(UUID uuid, long gameTime) {
        if (uuid == null || isCoolingDown(uuid, Cue.GREET, gameTime)) return Cue.CHAT;
        return Cue.GREET;
    }

    static MealKind mealKind(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return MealKind.OTHER;
        var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id == null ? MealKind.OTHER : mealKind(id);
    }

    static MealKind mealKind(Identifier id) {
        if (id == null) return MealKind.OTHER;
        String path = id.getPath();
        if ("simukraft".equals(id.getNamespace())) {
            if (path.equals("hamburger") || path.equals("french_fries") || path.equals("cheese_burger")) return MealKind.BURGER;
            if (path.equals("cheese_chunk")) return MealKind.BAKERY;
            return MealKind.OTHER;
        }
        return switch (path) {
            case "bread", "cookie", "cake", "pumpkin_pie" -> MealKind.BAKERY;
            default -> MealKind.OTHER;
        };
    }

    static SoundEvent resolve(CitizenLife data, Cue cue) {
        return resolve(data != null && data.female(), data != null && data.child(), cue);
    }

    static SoundEvent resolve(boolean female, boolean infant, Cue cue) {
        return switch (cue) {
            case HURT -> pick(female, SimukraftSounds.NPC_HURT_FEMALE, SimukraftSounds.NPC_HURT_MALE);
            case PANEL -> pick(female, SimukraftSounds.NPC_PANEL_FEMALE, SimukraftSounds.NPC_PANEL_MALE);
            case GREET -> pick(female, SimukraftSounds.NPC_GREET_FEMALE, SimukraftSounds.NPC_GREET_MALE);
            case MORNING -> pick(female, SimukraftSounds.NPC_MORNING_FEMALE, SimukraftSounds.NPC_MORNING_MALE);
            case EVENING -> pick(female, SimukraftSounds.NPC_EVENING_FEMALE, SimukraftSounds.NPC_EVENING_MALE);
            case SICK -> infant ? SimukraftSounds.NPC_INFANT_SICK
                    : pick(female, SimukraftSounds.NPC_SICK_FEMALE, SimukraftSounds.NPC_SICK_MALE);
            case HIRE -> pick(female, SimukraftSounds.NPC_HIRE_FEMALE, SimukraftSounds.NPC_HIRE_MALE);
            case EAT_BURGER -> pick(female, SimukraftSounds.NPC_EAT_BURGER_FEMALE, SimukraftSounds.NPC_EAT_BURGER_MALE);
            case EAT_BAKERY -> pick(female, SimukraftSounds.NPC_EAT_BAKERY_FEMALE, SimukraftSounds.NPC_EAT_BAKERY_MALE);
            case FULL -> female ? null : SimukraftSounds.NPC_FULL_MALE;
            case PREGNANT -> SimukraftSounds.NPC_PREGNANT;
            case BIRTH -> SimukraftSounds.NPC_BIRTH;
            case YAWN -> SimukraftSounds.NPC_YAWN;
            case SHEARS -> SimukraftSounds.NPC_SHEARS;
            case BUILD -> SimukraftSounds.NPC_BUILD;
            case FLEE -> SimukraftSounds.NPC_FLEE;
            case CHAT -> infant ? SimukraftSounds.NPC_CHAT_INFANT
                    : pick(female, SimukraftSounds.NPC_CHAT_FEMALE, SimukraftSounds.NPC_CHAT_MALE);
        };
    }

    private static SoundEvent pick(boolean female, SoundEvent femaleSound, SoundEvent maleSound) {
        return female ? femaleSound : maleSound;
    }

    static boolean isAmbientCue(Cue cue) {
        return cue == Cue.CHAT || cue == Cue.GREET || cue == Cue.FLEE || cue == Cue.MORNING || cue == Cue.EVENING;
    }

    static boolean tryAmbientLock(String levelKey, long gameTime) {
        if (levelKey == null || levelKey.isBlank()) return false;
        Long until = AMBIENT_LOCKS.get(levelKey);
        if (until != null && gameTime < until) return false;
        AMBIENT_LOCKS.put(levelKey, gameTime + AMBIENT_LOCK_TICKS);
        return true;
    }

    static void clearLocksForTest() {
        COOLDOWNS.clear();
        AMBIENT_LOCKS.clear();
        BUILD_NEARBY.clear();
        PLAYS.clear();
    }

    static boolean isCoolingDown(UUID uuid, Cue cue, long gameTime) {
        Long until = COOLDOWNS.get(uuid + ":" + cue.name());
        return until != null && gameTime < until;
    }

    static void markCooldown(UUID uuid, Cue cue, long gameTime) {
        long duration = switch (cue) {
            case BUILD -> 200L;
            case CHAT, GREET -> 400L;
            case FLEE, SICK -> 80L;
            case PANEL, MORNING, EVENING -> 40L;
            default -> 20L;
        };
        COOLDOWNS.put(uuid + ":" + cue.name(), gameTime + duration);
    }

    private static float volume(Cue cue) {
        return switch (cue) {
            case BUILD, SHEARS -> 0.55F;
            case CHAT, GREET -> 0.7F;
            default -> 1.0F;
        };
    }

    static boolean hasActiveBuildTask(ServerLevel level, UUID uuid) {
        CityData city = CityLedger.get(level).cityForConstructionWorker(level.dimension().identifier().toString(), uuid);
        if (city == null) return false;
        ConstructionJob job = city.jobForWorker(uuid);
        return job != null && job.site() != null && job.phase() != ConstructionPhase.COMPLETE;
    }
}
