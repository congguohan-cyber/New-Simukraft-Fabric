package common.cn.nsimu.simukraft.city;

import common.cn.nsimu.simukraft.medical.DiseaseType;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;

/** Identity is the existing resident UUID. Missing profiles in older cities describe adults. */
public final class CitizenLife {
    /** 官方 2.3.1 皮肤库数量：男 127 张（0-126）、女 123 张（0-122），分配规则与资源同名。 */
    public static final int MALE_SKIN_COUNT = 127;
    public static final int FEMALE_SKIN_COUNT = 123;

    private final UUID id;
    private boolean female;
    private int skin = -1;
    private UUID partner, mother, father, expectingWith;
    private int age, hunger = 20, treatment;
    private long aged = -1, lastDay = -1, pregnancy = -1, recoveringUntil = -1, lastCare = -1, lastMeal = -1;
    private BlockPos nursery, ward;
    private boolean injured;
    private DiseaseType disease = DiseaseType.NONE;

    CitizenLife(UUID id) {
        this.id = id;
        female = (id.getLeastSignificantBits() & 1) != 0;
        age = 18 + Math.floorMod(id.hashCode(), 18);
    }

    static CitizenLife baby(UUID id, CitizenLife parent, long day) {
        var child = new CitizenLife(id);
        child.mother = parent.id;
        child.father = parent.expectingWith;
        child.aged = child.lastDay = day;
        child.age = 1;
        return child;
    }

    public UUID id() { return id; }
    public UUID partner() { return partner; }
    public UUID mother() { return mother; }
    public UUID father() { return father; }
    public int age() { return age; }
    public boolean female() { return female; }
    public boolean child() { return age < 18; }

    /** 皮肤序号：沿用官方规则 uuid.hashCode 取模，UUID 与性别稳定时重进不变；旧档缺数据时按此派生。 */
    public int skinIndex() {
        return skin >= 0 ? skin : Math.floorMod(id.hashCode(), female ? FEMALE_SKIN_COUNT : MALE_SKIN_COUNT);
    }

    /** 官方皮肤资源路径，序号越界时兜底取模，保证任何输入都能渲染。 */
    public static Identifier texture(int index, boolean female) {
        int count = female ? FEMALE_SKIN_COUNT : MALE_SKIN_COUNT;
        String gender = female ? "female" : "male";
        return Identifier.fromNamespaceAndPath("simukraft",
                "textures/entity/" + gender + "/custom_" + gender + "_entity_" + Math.floorMod(index, count) + ".png");
    }
    public boolean pregnant() { return pregnancy >= 0; }
    public boolean recovering() { return recoveringUntil >= 0; }
    public boolean due(long day) { return pregnant() && day >= pregnancy + 3; }
    public BlockPos nursery() { return nursery; }
    public BlockPos ward() { return ward; }
    public int hunger() { return hunger; }
    public int treatment() { return treatment; }
    public DiseaseType disease() { return disease; }
    public boolean needsCare() { return injured || disease.isActive() || pregnant() || recovering(); }
    public boolean onLeave() { return needsCare() || ward != null; }
    public void health(float health, float max) {
        if (health <= 8) injured = true;
        if (health >= max - 0.05F) injured = false;
    }

    public boolean closeKin(CitizenLife other) {
        return other != null && (id.equals(other.id) || id.equals(other.mother) || id.equals(other.father)
                || other.id.equals(mother) || other.id.equals(father)
                || mother != null && mother.equals(other.mother) || father != null && father.equals(other.father));
    }

    public boolean family(CitizenLife other) {
        return other != null && (other.id.equals(partner) || closeKin(other));
    }

    public boolean marry(CitizenLife other) {
        if (other == null || child() || other.child() || partner != null || other.partner != null || closeKin(other)
                || female == other.female || pregnant() || other.pregnant()) return false;
        partner = other.id;
        other.partner = id;
        return true;
    }

    void widowed() { partner = null; }

    public boolean expect(long day, BlockPos bed) {
        if (day < 0 || !female || child() || onLeave() || partner == null || bed == null) return false;
        pregnancy = day;
        expectingWith = partner;
        nursery = bed.immutable();
        return true;
    }

    void deliver(long day) {
        expectingWith = null;
        pregnancy = -1;
        nursery = null;
        recoveringUntil = day + 1;
    }

    /** Only one set of random decisions per day. Clock rewinds cannot repeat a birthday or birth. */
    public boolean nextDay(long day) {
        if (day < 0 || day <= lastDay) return false;
        boolean roll = lastDay >= 0;
        lastDay = day;
        if (aged < 0) aged = day;
        if (child()) {
            int years = (int) Math.min(day - aged, 18 - age);
            age += years;
            aged += years;
        }
        if (!child()) {
            long years = (day - aged) / 4;
            age = (int) Math.min(999, age + years);
            aged += 4 * years;
        }
        if (day >= recoveringUntil) recoveringUntil = -1;
        return roll;
    }

    // A random illness must not strand a settlement without anyone to build or staff a clinic.
    public boolean susceptible(long availableAdults) {
        return !disease.isActive() && (child() || onLeave() || availableAdults > 1);
    }

    public void sicken(DiseaseType type) {
        if (!disease.isActive() && type.isActive()) { disease = type; treatment = 0; }
    }

    public void admit(BlockPos bed) {
        if (!java.util.Objects.equals(ward, bed)) {
            ward = bed == null ? null : bed.immutable();
            lastCare = -1;
        }
    }

    /** Count world time only while the patient is resting in an operational hospital. */
    public int care(long time, boolean resting) {
        long previous = lastCare;
        lastCare = ward != null && resting ? time : -1;
        if (previous < 0 || time <= previous || lastCare < 0) return 0;
        if (disease.isActive()) {
            treatment += (int) Math.min(24000, time - previous);
            if (treatment >= 24000) { disease = DiseaseType.NONE; treatment = 0; }
        }
        return (int) Math.min(1000, time / 100 - previous / 100);
    }

    public void metabolize(long gameTime) {
        if (lastMeal < 0 || gameTime < lastMeal) lastMeal = gameTime;
        long intervals = (gameTime - lastMeal) / 7200;
        hunger = (int) Math.max(0, hunger - intervals);
        lastMeal += intervals * 7200;
    }

    public void eat(int nutrition) { hunger = Math.min(20, hunger + Math.max(0, nutrition)); }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.store("Id", UUIDUtil.CODEC, id);
        if (partner != null) tag.store("Partner", UUIDUtil.CODEC, partner);
        if (mother != null) tag.store("Mother", UUIDUtil.CODEC, mother);
        if (father != null) tag.store("Father", UUIDUtil.CODEC, father);
        if (expectingWith != null) tag.store("ExpectingWith", UUIDUtil.CODEC, expectingWith);
        if (nursery != null) tag.store("Nursery", BlockPos.CODEC, nursery);
        if (ward != null) tag.store("Ward", BlockPos.CODEC, ward);
        tag.putBoolean("Female", female);
        tag.putInt("Skin", skinIndex());
        tag.putBoolean("Injured", injured);
        tag.putInt("Age", age);
        tag.putInt("Hunger", hunger);
        tag.putInt("Treatment", treatment);
        tag.putString("Disease", disease.name());
        tag.putLong("LastDay", lastDay);
        tag.putLong("Aged", aged);
        tag.putLong("Pregnancy", pregnancy);
        tag.putLong("Recovery", recoveringUntil);
        tag.putLong("LastCare", lastCare);
        tag.putLong("LastMeal", lastMeal);
        return tag;
    }

    static CitizenLife read(UUID id, CompoundTag tag) {
        var life = new CitizenLife(id);
        life.partner = tag.read("Partner", UUIDUtil.CODEC).orElse(null);
        life.mother = tag.read("Mother", UUIDUtil.CODEC).orElse(null);
        life.father = tag.read("Father", UUIDUtil.CODEC).orElse(null);
        life.expectingWith = tag.read("ExpectingWith", UUIDUtil.CODEC).orElse(null);
        life.nursery = tag.read("Nursery", BlockPos.CODEC).orElse(null);
        life.ward = tag.read("Ward", BlockPos.CODEC).orElse(null);
        life.female = tag.getBooleanOr("Female", life.female);
        life.skin = tag.getIntOr("Skin", -1);
        life.injured = tag.getBooleanOr("Injured", false);
        life.age = Math.clamp(tag.getIntOr("Age", life.age), 1, 999);
        life.hunger = Math.clamp(tag.getIntOr("Hunger", 20), 0, 20);
        life.treatment = Math.clamp(tag.getIntOr("Treatment", 0), 0, 24000);
        life.disease = DiseaseType.fromName(tag.getStringOr("Disease", ""));
        life.lastDay = tag.getLongOr("LastDay", -1);
        life.aged = tag.getLongOr("Aged", -1);
        life.pregnancy = tag.getLongOr("Pregnancy", -1);
        life.recoveringUntil = tag.getLongOr("Recovery", -1);
        life.lastCare = tag.getLongOr("LastCare", -1);
        life.lastMeal = tag.getLongOr("LastMeal", -1);
        return life;
    }
}
