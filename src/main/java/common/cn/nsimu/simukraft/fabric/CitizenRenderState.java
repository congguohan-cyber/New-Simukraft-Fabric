package common.cn.nsimu.simukraft.fabric;

import net.minecraft.client.renderer.entity.state.AvatarRenderState;

/** 市民渲染状态：皮肤序号、性别与施工动作开关。 */
final class CitizenRenderState extends AvatarRenderState {
    int skinIndex = -1;
    boolean female;
    boolean working;
}
