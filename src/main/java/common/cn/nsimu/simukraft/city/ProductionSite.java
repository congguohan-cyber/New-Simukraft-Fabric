package common.cn.nsimu.simukraft.city;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;

/** Production orders keep no virtual stock. Materials remain in their containers until a step succeeds. */
public final class ProductionSite {
    private final BlockPos box;
    private final BlockPos origin;
    private final int rotation;
    private final String structure;
    private BlockPos min, max;
    private UUID worker;
    private String recipe;
    private boolean running, stocked;
    private int progress;
    private long revision;
    private String status = "ready";

    public ProductionSite(BlockPos box, BlockPos origin, int rotation, String structure, String recipe) {
        this.box = box.immutable();
        this.origin = origin.immutable();
        this.rotation = rotation;
        this.structure = structure;
        this.recipe = recipe;
    }

    public BlockPos box() { return box; }
    public BlockPos origin() { return origin; }
    public int rotation() { return rotation; }
    public String structure() { return structure; }
    public boolean farm() { return structure.isEmpty(); }
    public BlockPos min() { return min; }
    public BlockPos max() { return max; }
    public UUID worker() { return worker; }
    public String recipe() { return recipe; }
    public boolean running() { return running; }
    public boolean stocked() { return stocked; }
    public int progress() { return progress; }
    public long revision() { return revision; }
    public String status() { return running ? status : "stopped"; }

    public void markStocked() { stocked = true; }
    public void progress(int value) { progress = value; }
    public void status(String value) { status = value; }

    void assign(UUID id) {
        worker = id;
        setRunning(false);
    }

    public boolean setRunning(boolean active) {
        if (active && (worker == null || (farm() && min == null))) return false;
        running = active;
        status = "ready";
        revision++;
        return true;
    }

    public boolean select(String id) {
        if (running || id.isBlank()) return false;
        // The clay bed already contains the paid batch. Changing recipes would orphan it.
        if (!recipe.equals(id) && recipe.equals("dirt_water_to_clay_ball") && progress >= 30) return false;
        if (!recipe.equals(id)) progress = 0;
        recipe = id;
        revision++;
        return true;
    }

    public boolean setArea(BlockPos from, BlockPos to) {
        if (!farm() || running || from.getY() != box.getY() || to.getY() != box.getY()
                || from.getX() > to.getX() || from.getZ() > to.getZ()
                || (long) to.getX() - from.getX() >= 33 || (long) to.getZ() - from.getZ() >= 33) return false;
        min = from.immutable();
        max = to.immutable();
        progress = 0;
        revision++;
        return true;
    }

    public boolean overlaps(BlockPos from, BlockPos to) {
        return min != null && Math.abs((long) min.getY() - from.getY()) <= 1
                && from.getX() <= max.getX() && to.getX() >= min.getX()
                && from.getZ() <= max.getZ() && to.getZ() >= min.getZ();
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.store("Box", BlockPos.CODEC, box);
        tag.store("Origin", BlockPos.CODEC, origin);
        tag.putInt("Rotation", rotation);
        tag.putString("Blueprint", structure);
        tag.putString("Recipe", recipe);
        if (worker != null) tag.store("Worker", UUIDUtil.CODEC, worker);
        if (min != null) {
            tag.store("Min", BlockPos.CODEC, min);
            tag.store("Max", BlockPos.CODEC, max);
        }
        tag.putInt("Progress", progress);
        tag.putBoolean("Running", running);
        tag.putBoolean("Stocked", stocked);
        return tag;
    }

    static ProductionSite read(CompoundTag tag) {
        var box = tag.read("Box", BlockPos.CODEC).orElse(null);
        var origin = tag.read("Origin", BlockPos.CODEC).orElse(null);
        var recipe = tag.getStringOr("Recipe", "");
        var structure = tag.getStringOr("Blueprint", "");
        int rotation = tag.getIntOr("Rotation", 0);
        if (box == null || origin == null || recipe.isBlank() || rotation % 90 != 0
                || (structure.isEmpty() && !box.equals(origin))) return null;
        var site = new ProductionSite(box, origin, rotation, structure, recipe);
        var min = tag.read("Min", BlockPos.CODEC).orElse(null);
        var max = tag.read("Max", BlockPos.CODEC).orElse(null);
        if (min != null && max != null) site.setArea(min, max);
        site.worker = tag.read("Worker", UUIDUtil.CODEC).orElse(null);
        site.stocked = tag.getBooleanOr("Stocked", false);
        site.progress = Math.clamp(tag.getIntOr("Progress", 0), 0, 24000);
        site.setRunning(tag.getBooleanOr("Running", false));
        return site;
    }
}
