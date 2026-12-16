package common.cn.nsimu.simukraft.fabric;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

/** 模组声音事件注册，与官方 sounds.json 的 41 个事件一一对应。 */
final class SimukraftSounds {
    private SimukraftSounds() {}

    static final SoundEvent BUILD_BOX_PLACE = sound("block.build_box.place");
    static final SoundEvent BUILD_BOX_BREAK = sound("block.build_box.break");
    static final SoundEvent BUILD_BOX_OPEN = sound("ui.build_box.open");
    static final SoundEvent CITY_CORE_OPEN = sound("ui.city_core.open");
    static final SoundEvent FARMLAND_BOX_PLACE = sound("block.farmland_box.place");
    static final SoundEvent FARMLAND_BOX_BREAK = sound("block.farmland_box.break");
    static final SoundEvent PLAYER_WAKE_UP = sound("player.wake_up");
    static final SoundEvent MUSIC_FIRST_DREAM = sound("music.first_dream");
    static final SoundEvent MONEY_COLLECT = sound("money.collect");
    static final SoundEvent CONSTRUCTION_COMPLETE = sound("construction.complete");
    static final SoundEvent LIGHT_USE = sound("block.light.use");
    static final SoundEvent CHEESE_MACHINE_START = sound("block.cheese_machine.start");

    static final SoundEvent NPC_HURT_MALE = sound("npc.hurt.male");
    static final SoundEvent NPC_HURT_FEMALE = sound("npc.hurt.female");
    static final SoundEvent NPC_PANEL_MALE = sound("npc.panel.male");
    static final SoundEvent NPC_PANEL_FEMALE = sound("npc.panel.female");
    static final SoundEvent NPC_GREET_MALE = sound("npc.greet.male");
    static final SoundEvent NPC_GREET_FEMALE = sound("npc.greet.female");
    static final SoundEvent NPC_MORNING_MALE = sound("npc.morning.male");
    static final SoundEvent NPC_MORNING_FEMALE = sound("npc.morning.female");
    static final SoundEvent NPC_EVENING_MALE = sound("npc.evening.male");
    static final SoundEvent NPC_EVENING_FEMALE = sound("npc.evening.female");
    static final SoundEvent NPC_SICK_MALE = sound("npc.sick.male");
    static final SoundEvent NPC_SICK_FEMALE = sound("npc.sick.female");
    static final SoundEvent NPC_HIRE_MALE = sound("npc.hire.male");
    static final SoundEvent NPC_HIRE_FEMALE = sound("npc.hire.female");
    static final SoundEvent NPC_EAT_BURGER_MALE = sound("npc.eat.burger.male");
    static final SoundEvent NPC_EAT_BURGER_FEMALE = sound("npc.eat.burger.female");
    static final SoundEvent NPC_EAT_BAKERY_MALE = sound("npc.eat.bakery.male");
    static final SoundEvent NPC_EAT_BAKERY_FEMALE = sound("npc.eat.bakery.female");
    static final SoundEvent NPC_FULL_MALE = sound("npc.full.male");
    static final SoundEvent NPC_PREGNANT = sound("npc.pregnant");
    static final SoundEvent NPC_BIRTH = sound("npc.birth");
    static final SoundEvent NPC_INFANT_SICK = sound("npc.infant.sick");
    static final SoundEvent NPC_YAWN = sound("npc.yawn");
    static final SoundEvent NPC_SHEARS = sound("npc.shears");
    static final SoundEvent NPC_BUILD = sound("npc.build");
    static final SoundEvent NPC_FLEE = sound("npc.flee");
    static final SoundEvent NPC_CHAT_MALE = sound("npc.chat.male");
    static final SoundEvent NPC_CHAT_FEMALE = sound("npc.chat.female");
    static final SoundEvent NPC_CHAT_INFANT = sound("npc.chat.infant");

    private static SoundEvent sound(String path) {
        Identifier id = Identifier.fromNamespaceAndPath("simukraft", path);
        return Registry.register(BuiltInRegistries.SOUND_EVENT, id, SoundEvent.createVariableRangeEvent(id));
    }
}
