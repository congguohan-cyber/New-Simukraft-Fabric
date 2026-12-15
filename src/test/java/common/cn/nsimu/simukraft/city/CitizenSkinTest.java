package common.cn.nsimu.simukraft.city;

import java.util.HashSet;
import java.util.Random;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** 市民皮肤：官方分配规则、范围、跨存档稳定、全部资源可加载。 */
public final class CitizenSkinTest {
    public static void main(String[] args) {
        var random = new Random(20261215L);
        var indices = new HashSet<Integer>();
        for (int i = 0; i < 40; i++) {
            var id = new UUID(random.nextLong(), random.nextLong());
            var life = new CitizenLife(id);
            int index = life.skinIndex();
            int count = life.female() ? CitizenLife.FEMALE_SKIN_COUNT : CitizenLife.MALE_SKIN_COUNT;
            assert index >= 0 && index < count : "Skin index out of range for " + id;
            assert index == Math.floorMod(id.hashCode(), count) : "Skin rule deviates from the official formula";
            assert new CitizenLife(id).skinIndex() == index : "Skin index is not deterministic for the same UUID";
            assert CitizenLife.read(id, life.save()).skinIndex() == index : "Skin index changed across save/load";
            assert CitizenLife.texture(index, life.female()).toString().equals(
                    "simukraft:textures/entity/" + (life.female() ? "female" : "male") + "/custom_"
                            + (life.female() ? "female" : "male") + "_entity_" + index + ".png")
                    : "Texture path deviates from the official naming";
            indices.add(index);
        }
        assert indices.size() >= 5 : "Skins do not vary across citizens";
        // 旧档没有 Skin 数据时按 UUID 派生，且与新版派生一致。
        var old = new CompoundTag();
        old.store("Id", net.minecraft.core.UUIDUtil.CODEC, new UUID(0, 7));
        var legacy = CitizenLife.read(new UUID(0, 7), old);
        assert legacy.skinIndex() == Math.floorMod(new UUID(0, 7).hashCode(),
                legacy.female() ? CitizenLife.FEMALE_SKIN_COUNT : CitizenLife.MALE_SKIN_COUNT)
                : "Missing legacy skin data does not fall back to the UUID rule";
        // 127 张男皮与 123 张女皮的资源文件全部存在且可读，路径与官方命名一致。
        for (int female = 0; female <= 1; female++) {
            int count = female == 1 ? CitizenLife.FEMALE_SKIN_COUNT : CitizenLife.MALE_SKIN_COUNT;
            for (int index = 0; index < count; index++) {
                var location = CitizenLife.texture(index, female == 1);
                var resource = CitizenLife.class.getClassLoader().getResource(
                        "assets/simukraft/" + location.getPath());
                assert resource != null : "Missing skin resource: " + location;
                assert resource.toExternalForm().endsWith(".png") : "Unexpected resource form: " + resource;
            }
        }
        // 序号越界时路径兜底取模，渲染永不因坏序号崩溃。
        assert CitizenLife.texture(-1, false).getPath().endsWith("custom_male_entity_126.png");
        assert CitizenLife.texture(200, true).getPath().endsWith("custom_female_entity_77.png");
        System.out.println("Skin rule, determinism, save/load and all "
                + (CitizenLife.MALE_SKIN_COUNT + CitizenLife.FEMALE_SKIN_COUNT) + " skin resources passed");
    }
}
