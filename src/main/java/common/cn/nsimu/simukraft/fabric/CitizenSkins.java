package common.cn.nsimu.simukraft.fabric;

import net.minecraft.world.entity.Entity;

/** 市民外观的对外只读/调试入口：游戏测试通过实体（而非包私有类型）核对与指定皮肤。 */
public final class CitizenSkins {
    private CitizenSkins() {}

    /** 读取已同步的皮肤序号；-1 表示服务端尚未分配或实体不是市民。 */
    public static int skinIndexOf(Entity entity) {
        return entity instanceof CitizenEntity citizen ? citizen.skinIndex() : -1;
    }

    public static boolean femaleOf(Entity entity) {
        return entity instanceof CitizenEntity citizen && citizen.female();
    }

    /** 仅测试与调试：直接指定外观；分配后 tick 不会再次覆盖。 */
    public static void display(Entity entity, int index, boolean female) {
        if (entity instanceof CitizenEntity citizen) citizen.display(index, female);
    }
}
