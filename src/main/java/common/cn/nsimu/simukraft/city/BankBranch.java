package common.cn.nsimu.simukraft.city;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;

/** A bank remains bound to its completed site after the builder moves on. */
public record BankBranch(UUID construction, BlockPos box, String name, UUID teller) {
    public BankBranch {
        box = box.immutable();
    }

    BankBranch withTeller(UUID worker) {
        return new BankBranch(construction, box, name, worker);
    }

    static BankBranch read(CompoundTag tag) {
        var id = tag.read("Construction", UUIDUtil.CODEC).orElse(null);
        var pos = tag.read("Box", BlockPos.CODEC).orElse(null);
        if (id == null || pos == null) return null;
        return new BankBranch(id, pos, tag.getStringOr("Name", ""), tag.read("Teller", UUIDUtil.CODEC).orElse(null));
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.store("Construction", UUIDUtil.CODEC, construction);
        tag.store("Box", BlockPos.CODEC, box);
        tag.putString("Name", name);
        if (teller != null) tag.store("Teller", UUIDUtil.CODEC, teller);
        return tag;
    }
}
