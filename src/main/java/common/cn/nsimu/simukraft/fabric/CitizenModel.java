package common.cn.nsimu.simukraft.fabric;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.util.Mth;

/** 市民模型：细臂玩家模型 + 官方建筑工施工挥臂。 */
final class CitizenModel extends PlayerModel {
    private static final float ADULT_ARM_SPEED = 0.05F;

    CitizenModel(ModelPart root) {
        super(root, true);
    }

    @Override
    public void setupAnim(AvatarRenderState state) {
        boolean working = state instanceof CitizenRenderState citizen && citizen.working;
        if (working) state.attackTime = 0.0F;
        super.setupAnim(state);
        if (working) applyBuilderWorkSwing(state.ageInTicks);
    }

    /** 照搬官方旧版施工曲线，把挥臂固定应用到右手；外层袖子跟随手臂。 */
    private void applyBuilderWorkSwing(float ageInTicks) {
        float attackTime = builderWorkSwingCurve(ageInTicks);
        ModelPart arm = rightArm;
        body.yRot = Mth.sin(Mth.sqrt(attackTime) * (float) (Math.PI * 2.0)) * 0.2F;
        rightArm.z = Mth.sin(body.yRot) * 5.0F;
        rightArm.x = -Mth.cos(body.yRot) * 5.0F;
        leftArm.z = -Mth.sin(body.yRot) * 5.0F;
        leftArm.x = Mth.cos(body.yRot) * 5.0F;
        rightArm.yRot += body.yRot;
        leftArm.yRot += body.yRot;
        leftArm.xRot += body.yRot;
        float easedAttackTime = 1.0F - attackTime;
        easedAttackTime *= easedAttackTime;
        easedAttackTime *= easedAttackTime;
        easedAttackTime = 1.0F - easedAttackTime;
        float swing = Mth.sin(easedAttackTime * (float) Math.PI);
        float headOffset = Mth.sin(attackTime * (float) Math.PI) * -(head.xRot - 0.7F) * 0.75F;
        arm.xRot -= swing * 1.2F + headOffset;
        arm.yRot += body.yRot * 2.0F;
        arm.zRot += Mth.sin(attackTime * (float) Math.PI) * -0.4F;
        // 26.1.2 的袖子是手臂的子部件，会跟随旋转，无需再复制姿势。
    }

    /** 官方旧版 getAttackAnim 使用的施工动作曲线。 */
    static float builderWorkSwingCurve(float ageInTicks) {
        return Mth.sin(ageInTicks / 2.0F) / 20.0F + ADULT_ARM_SPEED;
    }
}
