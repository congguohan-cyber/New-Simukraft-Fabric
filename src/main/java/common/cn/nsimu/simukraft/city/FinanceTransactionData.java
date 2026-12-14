package common.cn.nsimu.simukraft.city;

import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;

import java.util.UUID;


public record FinanceTransactionData(long time, UUID actorId, String actorName, double amount, double balanceAfter,
                                     Type type, String reason) {
    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putLong("Time", time);
        if (actorId != null) {
            tag.store("ActorId", UUIDUtil.CODEC, actorId);
        }
        tag.putString("ActorName", actorName != null ? actorName : "");
        tag.putDouble("Amount", amount);
        tag.putDouble("BalanceAfter", balanceAfter);
        tag.putString("Type", type.name());
        tag.putString("Reason", reason != null ? reason : "");
        return tag;
    }

    public static FinanceTransactionData fromTag(CompoundTag tag) {
        UUID actorId = tag.read("ActorId", UUIDUtil.CODEC).orElse(null);
        return new FinanceTransactionData(
                tag.getLongOr("Time", 0L),
                actorId,
                tag.getStringOr("ActorName", ""),
                tag.getDoubleOr("Amount", 0.0D),
                tag.getDoubleOr("BalanceAfter", 0.0D),
                Type.fromName(tag.getStringOr("Type", "")),
                tag.getStringOr("Reason", "")
        );
    }

    public enum Type {
        INCOME,
        EXPENSE,
        SYSTEM;

        public static Type fromName(String name) {
            for (Type type : values()) {
                if (type.name().equalsIgnoreCase(name)) {
                    return type;
                }
            }
            return SYSTEM;
        }
    }
}
