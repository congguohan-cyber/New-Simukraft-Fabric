package common.cn.nsimu.simukraft.fabric;

import net.minecraft.world.entity.Entity;

/** 市民外观状态的对外只读入口：游戏测试用它核对施工动作开关。 */
public final class CitizenVisuals {
    private CitizenVisuals() {}

    /** 该市民是否正在播放施工/工作动作（服务端同步值）。 */
    public static boolean working(Entity entity) {
        return entity instanceof CitizenEntity citizen && citizen.working();
    }
}
