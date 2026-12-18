package common.cn.nsimu.simukraft.fabric;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

/** 模组声音事件注册，仅保留方块、界面和游戏事件音效。 */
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

    private static SoundEvent sound(String path) {
        Identifier id = Identifier.fromNamespaceAndPath("simukraft", path);
        return Registry.register(BuiltInRegistries.SOUND_EVENT, id, SoundEvent.createVariableRangeEvent(id));
    }
}
