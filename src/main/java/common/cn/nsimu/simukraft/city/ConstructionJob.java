package common.cn.nsimu.simukraft.city;

import common.cn.nsimu.simukraft.building.ConstructionPhase;
import common.cn.nsimu.simukraft.building.ConstructionSite;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;

public final class ConstructionJob {
    private final UUID worker;
    private final BlockPos workplace;
    private ConstructionSite site;
    private int entries;
    private ConstructionPhase phase = ConstructionPhase.QUEUED;
    private boolean residenceChecked;
    private PlanningOrder planning;

    public PlanningOrder planning() { return planning; }
    public boolean planningActive() { return planning != null && planning.active(); }
    public boolean canPlan() { return site == null || phase == ConstructionPhase.COMPLETE && residenceChecked; }
    public void plan(PlanningOrder order) {
        if (order != null && !canPlan()) throw new IllegalStateException("Construction in progress");
        planning = order;
    }

    void forgetSite(UUID id) {
        if (site != null && site.id().equals(id)) {
            site = null;
            phase = ConstructionPhase.QUEUED;
            entries = 0;
            residenceChecked = false;
        }
    }

    public ConstructionJob(UUID worker, BlockPos workplace) {
        this.worker = worker;
        this.workplace = workplace.immutable();
    }

    public UUID worker() { return worker; }
    public BlockPos workplace() { return workplace; }
    public ConstructionSite site() { return site; }
    public int entries() { return entries; }
    public ConstructionPhase phase() { return phase; }
    public boolean residenceChecked() { return residenceChecked; }

    void setSite(ConstructionSite next) {
        planning = null;
        site = next;
        entries = 0;
        phase = ConstructionPhase.QUEUED;
        residenceChecked = false;
    }

    boolean setPhase(ConstructionPhase next) {
        if (phase == next) return false;
        phase = next;
        return true;
    }

    void advance(boolean hasDecorations) {
        entries++;
        if (entries == site.totalBlocks()) {
            phase = hasDecorations ? ConstructionPhase.FINISHING : ConstructionPhase.COMPLETE;
        } else {
            phase = ConstructionPhase.WORKING;
        }
    }

    void markResidenceChecked() {
        residenceChecked = true;
    }

    static ConstructionJob read(CompoundTag tag, UUID legacyWorker) {
        BlockPos box = tag.read("BuilderWorkplace", BlockPos.CODEC).orElse(null);
        UUID worker = tag.contains("BuilderEmployee")
                ? tag.read("BuilderEmployee", UUIDUtil.CODEC).orElse(null) : legacyWorker;
        if (box == null || worker == null) return null;

        var job = new ConstructionJob(worker, box);
        job.site = tag.read("ConstructionSite", ConstructionSite.CODEC)
                .filter(site -> worker.equals(site.builderId()) && box.equals(site.buildBoxPos())
                        && site.rotationDegrees() % 90 == 0 && site.priceCents() >= 0)
                .orElse(null);
        if (job.site != null) {
            job.entries = Math.clamp(tag.getIntOr("ConstructionEntries", 0), 0, job.site.totalBlocks());
            var savedPhase = tag.read("ConstructionPhase", ConstructionPhase.CODEC);
            if (job.entries == job.site.totalBlocks()) {
                job.phase = savedPhase.filter(phase -> phase == ConstructionPhase.FINISHING
                        || phase == ConstructionPhase.DECORATIONS_BLOCKED).orElse(ConstructionPhase.COMPLETE);
            } else {
                job.phase = savedPhase.filter(phase -> phase != ConstructionPhase.COMPLETE && phase != ConstructionPhase.FINISHING
                        && phase != ConstructionPhase.DECORATIONS_BLOCKED).orElse(ConstructionPhase.QUEUED);
            }
            job.residenceChecked = tag.getBooleanOr("ConstructionResidenceChecked", false);
            if (job.phase == ConstructionPhase.COMPLETE && "industry".equals(job.site.category())
                    && !tag.getBooleanOr("IndustrialChecked", false)) job.residenceChecked = false;
            if (job.phase == ConstructionPhase.COMPLETE && ("industry".equals(job.site.category()) || "public".equals(job.site.category()))
                    && !tag.getBooleanOr("OfficeChecked", false)) job.residenceChecked = false;
            if (job.phase == ConstructionPhase.COMPLETE && ("commercial".equals(job.site.category()) || "public".equals(job.site.category()))
                    && !tag.getBooleanOr("ServicesChecked", false)) job.residenceChecked = false;
            // Revisit public buildings from alpha.32 once, while their original order still exists.
            if (job.phase == ConstructionPhase.COMPLETE && "public".equals(job.site.category())
                    && !tag.getBooleanOr("PublicBuildingChecked", false)) job.residenceChecked = false;
        }
        if (job.canPlan() && tag.contains("Planning")) {
            try {
                job.planning = tag.read("Planning", PlanningOrder.CODEC)
                        .filter(p -> p.cells().stream().allMatch(cell -> PlanningOrder.inRange(box, cell.pos()))).orElse(null);
            } catch (IllegalArgumentException invalid) {
                // A damaged work list must never be executed.
                job.planning = null;
            }
        }
        return job;
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.store("BuilderEmployee", UUIDUtil.CODEC, worker);
        tag.store("BuilderWorkplace", BlockPos.CODEC, workplace);
        if (planning != null) tag.store("Planning", PlanningOrder.CODEC, planning);
        if (site != null) {
            tag.store("ConstructionSite", ConstructionSite.CODEC, site);
            if (entries > 0) tag.putInt("ConstructionEntries", entries);
            if (phase != ConstructionPhase.QUEUED) tag.store("ConstructionPhase", ConstructionPhase.CODEC, phase);
            if (residenceChecked) {
                tag.putBoolean("ConstructionResidenceChecked", true);
                tag.putBoolean("OfficeChecked", true);
                tag.putBoolean("ServicesChecked", true);
                if ("industry".equals(site.category())) tag.putBoolean("IndustrialChecked", true);
                if ("public".equals(site.category())) tag.putBoolean("PublicBuildingChecked", true);
            }
        }
        return tag;
    }
}
