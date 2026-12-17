package common.cn.nsimu.simukraft.fabric;

import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Util;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** NPC 语音：冷却、环境锁与餐点分类（声音注册与映射在游戏内冒烟测试覆盖）。 */
public final class CitizenVoiceTest {
    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        try {
            // 与 ProductionTest 一致：无注册表加载流程时手动绑定物品数据组件，才能构造 ItemStack。
            var lookup = net.minecraft.data.registries.VanillaRegistries.createLookup();
            if (!Items.BREAD.builtInRegistryHolder().areComponentsBound()) {
                net.minecraft.core.registries.BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(lookup)
                        .forEach(pending -> pending.apply());
            }
            CitizenVoice.clearSession();
            UUID id = new UUID(0, 2);
            assert CitizenVoice.nearbyTalkCue(id, 0L) == CitizenVoice.Cue.GREET : "First contact should greet";
            CitizenVoice.markCooldown(id, CitizenVoice.Cue.GREET, 0L);
            assert CitizenVoice.isCoolingDown(id, CitizenVoice.Cue.GREET, 399L) : "Greet cooldown is 400 ticks";
            assert CitizenVoice.nearbyTalkCue(id, 399L) == CitizenVoice.Cue.CHAT : "Repeated contact should chat";
            assert !CitizenVoice.isCoolingDown(id, CitizenVoice.Cue.GREET, 400L) : "Greet cooldown should expire";
            assert CitizenVoice.nearbyTalkCue(id, 400L) == CitizenVoice.Cue.GREET;
            assert !CitizenVoice.isCoolingDown(id, CitizenVoice.Cue.HURT, 0L) : "Different cues have separate cooldowns";

            assert CitizenVoice.isAmbientCue(CitizenVoice.Cue.CHAT);
            assert CitizenVoice.isAmbientCue(CitizenVoice.Cue.GREET);
            assert CitizenVoice.isAmbientCue(CitizenVoice.Cue.FLEE);
            assert CitizenVoice.isAmbientCue(CitizenVoice.Cue.MORNING);
            assert CitizenVoice.isAmbientCue(CitizenVoice.Cue.EVENING);
            assert !CitizenVoice.isAmbientCue(CitizenVoice.Cue.PANEL);
            assert !CitizenVoice.isAmbientCue(CitizenVoice.Cue.HURT);
            assert CitizenVoice.tryAmbientLock("overworld", 0L);
            assert !CitizenVoice.tryAmbientLock("overworld", 10L) : "Only one ambient speaker per level";
            assert CitizenVoice.tryAmbientLock("the_nether", 10L);
            assert CitizenVoice.tryAmbientLock("overworld", CitizenVoice.AMBIENT_LOCK_TICKS);

            assert CitizenVoice.tryAmbientLock("overworld", 100000L);
            CitizenVoice.markCooldown(id, CitizenVoice.Cue.GREET, 100000L);
            CitizenVoice.clearSession();
            assert CitizenVoice.tryAmbientLock("overworld", 10L) : "A new world inherited an ambient lock";
            assert !CitizenVoice.isCoolingDown(id, CitizenVoice.Cue.GREET, 10L);

            assert CitizenVoice.mealKind(new ItemStack(Items.BREAD)) == CitizenVoice.MealKind.BAKERY;
            assert CitizenVoice.mealKind(new ItemStack(Items.COOKIE)) == CitizenVoice.MealKind.BAKERY;
            assert CitizenVoice.mealKind(new ItemStack(Items.CAKE)) == CitizenVoice.MealKind.BAKERY;
            assert CitizenVoice.mealKind(new ItemStack(Items.PUMPKIN_PIE)) == CitizenVoice.MealKind.BAKERY;
            assert CitizenVoice.mealKind(new ItemStack(Items.APPLE)) == CitizenVoice.MealKind.OTHER;
            assert CitizenVoice.mealKind(ItemStack.EMPTY) == CitizenVoice.MealKind.OTHER;
            assert CitizenVoice.mealKind(Identifier.parse("simukraft:hamburger")) == CitizenVoice.MealKind.BURGER;
            assert CitizenVoice.mealKind(Identifier.parse("simukraft:french_fries")) == CitizenVoice.MealKind.BURGER;
            assert CitizenVoice.mealKind(Identifier.parse("simukraft:cheese_burger")) == CitizenVoice.MealKind.BURGER;
            assert CitizenVoice.mealKind(Identifier.parse("simukraft:cheese_chunk")) == CitizenVoice.MealKind.BAKERY;
            assert CitizenVoice.mealKind(Identifier.parse("simukraft:guide_book")) == CitizenVoice.MealKind.OTHER;
            System.out.println("Voice cooldowns, ambient lock and meal kinds passed");
        } finally {
            Util.shutdownExecutors();
        }
    }
}
