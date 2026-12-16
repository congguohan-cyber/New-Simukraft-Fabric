package common.cn.nsimu.simukraft.fabric;

import net.minecraft.world.entity.Entity;

/** NPC 语音的对外只读入口：游戏测试用它核对触发次数。 */
public final class CitizenVoices {
    private CitizenVoices() {}

    /** 该实体已成功播放的语音总数（含所有场景）。 */
    public static int playsOf(Entity entity) {
        return entity == null ? 0 : CitizenVoice.playsOf(entity.getUUID());
    }
}
