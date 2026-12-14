package common.cn.nsimu.simukraft.city;

import common.cn.nsimu.simukraft.building.Residence;
import common.cn.nsimu.simukraft.building.ConstructionSite;
import common.cn.nsimu.simukraft.building.ConstructionPhase;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.ChunkPos;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;


public final class CityData {
    private final UUID cityId;
    private String cityName;
    private String dimensionId = "minecraft:overworld";
    private BlockPos cityCorePos;
    private volatile UUID builderId;
    private final Map<BlockPos, ServiceOffice> offices = new LinkedHashMap<>();
    private final Map<BlockPos, LogisticsNode> logistics = new LinkedHashMap<>();
    private final Map<BlockPos, ProductionSite> production = new LinkedHashMap<>();
    private final Map<BlockPos, BankBranch> banks = new LinkedHashMap<>();
    private final Map<BlockPos, ConstructionJob> constructionJobs = new LinkedHashMap<>();
    private final Set<Long> purchasedChunks = new LinkedHashSet<>();
    private final Set<Long> releasedStarterChunks = new LinkedHashSet<>();
    private final Map<UUID, DistrictData> districts = new LinkedHashMap<>();
    private final Map<UUID, ConstructionSite> buildings = new LinkedHashMap<>();
    private final Map<UUID, long[]> footprints = new HashMap<>();
    private final List<Residence> residences = new ArrayList<>();
    private BlockPos builderHome;
    private final Map<UUID, BlockPos> residentHomes = new LinkedHashMap<>();
    private final Map<UUID, CitizenLife> lives = new LinkedHashMap<>();
    private long lastPopulationDay = Long.MIN_VALUE;
    private long sales, salesDay = -1;
    public long sales() { return sales; }
    public long salesDay() { return salesDay; }
    public void recordSales(long day, long cents) { salesDay = day; sales += cents; }
    public void closeSales() { sales = 0; salesDay = -1; }

    private double funds;
    private int cityLevel;
    private CityUpgradeState upgradeState = CityUpgradeState.NONE;
    private final ConcurrentMap<UUID, CityMemberData> members = new ConcurrentHashMap<>();
    private final List<FinanceTransactionData> financeTransactions = new java.util.concurrent.CopyOnWriteArrayList<>();

    public CityData(UUID cityId, String cityName, UUID mayorId, String mayorName, BlockPos cityCorePos) {
        this.cityId = cityId;
        this.cityName = cityName != null && !cityName.isBlank() ? cityName : "未命名城市";
        this.cityCorePos = cityCorePos != null ? cityCorePos.immutable() : BlockPos.ZERO;
        this.funds = 20.0D;
        this.cityLevel = CityLevelDefinition.MIN_LEVEL;
        addOrUpdateMember(mayorId, mayorName, CityPermissionLevel.MAYOR);
    }

    private CityData(UUID cityId) {
        this.cityId = cityId;
        this.cityName = "未命名城市";
        this.cityCorePos = BlockPos.ZERO;
        this.funds = 20.0D;
        this.cityLevel = CityLevelDefinition.MIN_LEVEL;
    }

    public static CityData fromTag(CompoundTag tag) {
        CityData data = new CityData(tag.read("CityId", UUIDUtil.CODEC)
                .orElseThrow(() -> new IllegalArgumentException("Missing or invalid CityId")));
        data.cityName = tag.getStringOr("CityName", "");
        data.dimensionId = normalizeDimensionId(tag.getStringOr("DimensionId", ""));
        data.cityCorePos = new BlockPos(tag.getIntOr("CoreX", 0), tag.getIntOr("CoreY", 0), tag.getIntOr("CoreZ", 0));
        tag.getLongArray("PurchasedChunks").ifPresent(chunks -> {
            for (long key : chunks) {
                var chunk = ChunkPos.unpack(key);
                if (chunk.isValid() && !CityTerritory.isStarter(data, chunk.x(), chunk.z())) {
                    data.purchasedChunks.add(key);
                }
            }
        });
        tag.getLongArray("ReleasedStarterChunks").ifPresent(chunks -> {
            long core = ChunkPos.pack(data.cityCorePos);
            for (long key : chunks) {
                var chunk = ChunkPos.unpack(key);
                if (key != core && CityTerritory.isStarter(data, chunk.x(), chunk.z())) {
                    data.releasedStarterChunks.add(key);
                }
            }
        });
        data.builderId = tag.read("BuilderId", UUIDUtil.CODEC).orElse(null);
        data.residences.addAll(tag.read("Residences", Residence.CODEC.listOf()).orElse(List.of()));
        if (data.builderId != null) {
            data.builderHome = tag.read("BuilderHome", BlockPos.CODEC)
                    .filter(home -> data.residences.stream().anyMatch(residence -> residence.beds().contains(home)))
                    .orElse(null);
        }
        for (var entry : tag.getListOrEmpty("Life")) {
            if (entry instanceof CompoundTag row) row.read("Id", UUIDUtil.CODEC)
                    .ifPresent(id -> data.lives.put(id, CitizenLife.read(id, row)));
        }
        for (var child : tag.getListOrEmpty("Residents")) {
            if (child instanceof CompoundTag resident) {
                resident.read("Id", UUIDUtil.CODEC).ifPresent(id -> {
                    if (!data.hasCitizen(id)) {
                        BlockPos home = resident.read("Home", BlockPos.CODEC).orElse(null);
                        data.residentHomes.put(id, home != null && data.mayLiveAt(id, home) ? home : null);
                    }
                });
            }
        }
        data.lives.keySet().removeIf(id -> !data.hasCitizen(id));
        if (tag.contains("ConstructionJobs")) {
            for (var child : tag.getListOrEmpty("ConstructionJobs")) {
                if (child instanceof CompoundTag jobTag) {
                    var job = ConstructionJob.read(jobTag, null);
                    if (job != null) data.restoreConstructionJob(job);
                }
            }
        } else {
            var legacyJob = ConstructionJob.read(tag, data.builderId);
            if (legacyJob != null) data.restoreConstructionJob(legacyJob);
        }
        for (var child : tag.getListOrEmpty("Banks")) {
            if (!(child instanceof CompoundTag record)) continue;
            var branch = BankBranch.read(record);
            if (branch == null) continue;
            if (branch.teller() != null && !data.canHoldJob(branch.teller())) branch = branch.withTeller(null);
            data.banks.putIfAbsent(branch.box(), branch);
        }
        for (var child : tag.getListOrEmpty("Production")) {
            if (!(child instanceof CompoundTag record)) continue;
            var site = ProductionSite.read(record);
            if (site == null) continue;
            if (site.worker() != null && !data.canHoldJob(site.worker())) site.assign(null);
            data.production.putIfAbsent(site.box(), site);
        }
        for (var child : tag.getListOrEmpty("Logistics")) {
            if (!(child instanceof CompoundTag record)) continue;
            var node = LogisticsNode.read(record);
            if (node == null) continue;
            if (node.worker() != null && !data.canHoldJob(node.worker())) node.assign(null);
            data.logistics.putIfAbsent(node.box(), node);
        }
        for (var child : tag.getListOrEmpty("Offices")) {
            if (!(child instanceof CompoundTag record)) continue;
            var office = ServiceOffice.read(record);
            if (office == null) continue;
            if (office.worker() != null && !data.canHoldJob(office.worker())) office.assign(null);
            data.offices.putIfAbsent(office.box(), office);
        }
        data.lastPopulationDay = tag.getLongOr("LastPopulationDay", Long.MIN_VALUE);
        data.salesDay = tag.getLongOr("SalesDay", -1);
        data.sales = Math.max(0, tag.getLongOr("Sales", 0));
        data.funds = tag.getDoubleOr("Funds", 0.0D);
        data.cityLevel = clampCityLevel(tag.getIntOr("CityLevel", 0));
        data.upgradeState = CityUpgradeState.fromSaved(
                tag.getIntOr("UpgradeTargetLevel", 0),
                tag.getLongOr("UpgradeStartedAt", 0L),
                tag.getIntOr("UpgradeDurationTicks", 0));
        if (data.upgradeState.active() && data.upgradeState.targetLevel() != data.cityLevel + 1) {
            data.upgradeState = CityUpgradeState.NONE;
        }
        ListTag memberTags = tag.getListOrEmpty("Members");
        for (int i = 0; i < memberTags.size(); i++) {
            var memberTag = memberTags.getCompound(i);
            if (memberTag.isPresent()) {
                CityMemberData member = CityMemberData.fromTag(memberTag.get());
                data.members.put(member.playerId(), member);
            }
        }
        for (var entry : tag.getListOrEmpty("Districts")) {
            if (entry instanceof CompoundTag row) {
                var district = DistrictData.read(data, row);
                if (district != null) data.districts.putIfAbsent(district.id(), district);
            }
        }
        ListTag financeTags = tag.getListOrEmpty("FinanceTransactions");
        for (int i = 0; i < financeTags.size(); i++) {
            financeTags.getCompound(i).map(FinanceTransactionData::fromTag).ifPresent(data.financeTransactions::add);
        }
        for (var entry : tag.getListOrEmpty("FinishedBuildings")) {
            if (entry instanceof CompoundTag row) row.read("Site", ConstructionSite.CODEC)
                    .ifPresent(site -> {
                        data.buildings.putIfAbsent(site.id(), site);
                        row.getLongArray("Footprint").filter(a -> a.length>0 && a.length<=site.totalBlocks())
                                .ifPresent(a -> data.footprints.put(site.id(),a));
                    });
        }
        // Pre-37 cities only retain the last order at each occupied build box.
        data.constructionJobs.values().forEach(data::recordBuilding);
        return data;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        synchronized (this) {
            tag.store("CityId", UUIDUtil.CODEC, cityId);
            var profiles = new ListTag();
            lives.values().forEach(life -> profiles.add(life.save()));
            tag.put("Life", profiles);
            tag.putLong("Sales", sales);
            tag.putLong("SalesDay", salesDay);
            tag.putString("CityName", cityName);
            tag.putString("DimensionId", dimensionId);
            tag.putInt("CoreX", cityCorePos.getX());
            tag.putInt("CoreY", cityCorePos.getY());
            tag.putInt("CoreZ", cityCorePos.getZ());
            if (!purchasedChunks.isEmpty()) {
                tag.putLongArray("PurchasedChunks", purchasedChunks.stream().mapToLong(Long::longValue).toArray());
            }
            if (!releasedStarterChunks.isEmpty()) {
                tag.putLongArray("ReleasedStarterChunks", releasedStarterChunks.stream().mapToLong(Long::longValue).toArray());
            }
            if (builderId != null) {
                tag.store("BuilderId", UUIDUtil.CODEC, builderId);
                if (builderHome != null) {
                    tag.store("BuilderHome", BlockPos.CODEC, builderHome);
                }
            }
            if (!offices.isEmpty()) {
                ListTag records = new ListTag();
                offices.values().forEach(office -> records.add(office.save()));
                tag.put("Offices", records);
            }
            if (!logistics.isEmpty()) {
                ListTag records = new ListTag();
                logistics.values().forEach(node -> records.add(node.save()));
                tag.put("Logistics", records);
            }
            if (!production.isEmpty()) {
                ListTag records = new ListTag();
                production.values().forEach(site -> records.add(site.save()));
                tag.put("Production", records);
            }
            if (!banks.isEmpty()) {
                ListTag records = new ListTag();
                banks.values().forEach(branch -> records.add(branch.save()));
                tag.put("Banks", records);
            }
            if (!buildings.isEmpty()) {
            var finished = new ListTag();
            for (var site : buildings.values()) {
                var row = new CompoundTag();
                row.store("Site", ConstructionSite.CODEC, site);
                if (footprints.containsKey(site.id())) row.putLongArray("Footprint",footprints.get(site.id()));
                finished.add(row);
            }
            tag.put("FinishedBuildings", finished);
        }
        if (!constructionJobs.isEmpty()) {
                ListTag jobs = new ListTag();
                constructionJobs.values().forEach(job -> jobs.add(job.save()));
                tag.put("ConstructionJobs", jobs);
            }
            if (!residences.isEmpty()) {
                tag.store("Residences", Residence.CODEC.listOf(), residences);
            }
            if (!residentHomes.isEmpty()) {
                ListTag residents = new ListTag();
                residentHomes.forEach((id, home) -> {
                    CompoundTag resident = new CompoundTag();
                    resident.store("Id", UUIDUtil.CODEC, id);
                    if (home != null) {
                        resident.store("Home", BlockPos.CODEC, home);
                    }
                    residents.add(resident);
                });
                tag.put("Residents", residents);
            }
            if (lastPopulationDay != Long.MIN_VALUE) {
                tag.putLong("LastPopulationDay", lastPopulationDay);
            }
            tag.putDouble("Funds", funds);
            tag.putInt("CityLevel", cityLevel);
            if (upgradeState.active()) {
                tag.putInt("UpgradeTargetLevel", upgradeState.targetLevel());
                tag.putLong("UpgradeStartedAt", upgradeState.startedAt());
                tag.putInt("UpgradeDurationTicks", upgradeState.durationTicks());
            }
            ListTag memberTags = new ListTag();
            members.values().forEach(member -> memberTags.add(member.toTag()));
            tag.put("Members", memberTags);
            if (!districts.isEmpty()) {
                var zones = new ListTag();
                districts.values().forEach(district -> zones.add(district.save()));
                tag.put("Districts", zones);
            }
            ListTag financeTags = new ListTag();
            financeTransactions.forEach(transaction -> financeTags.add(transaction.toTag()));
            tag.put("FinanceTransactions", financeTags);
        }
        return tag;
    }

    public UUID cityId() {
        return cityId;
    }

    public String cityName() {
        return cityName;
    }

    public String dimensionId() {
        return dimensionId;
    }

    /**
     * setDimensionId：绑定城市所在维度，旧存档缺失时回退主世界。
     */
    public void setDimensionId(String dimensionId) {
        this.dimensionId = normalizeDimensionId(dimensionId);
    }

    public void setCityName(String cityName) {
        if (cityName != null && !cityName.isBlank()) {
            this.cityName = cityName.trim();
        }
    }

    public BlockPos cityCorePos() {
        return cityCorePos;
    }

    public UUID builderId() {
        return builderId;
    }

    synchronized void setBuilderId(UUID builderId) {
        if (!Objects.equals(this.builderId, builderId)) {
            clearJobFor(this.builderId);
            forget(this.builderId);
            builderHome = null;
        }
        this.builderId = builderId;
    }

    public synchronized ConstructionJob constructionJob(BlockPos workplace) {
        return constructionJobs.get(workplace);
    }

    public synchronized ConstructionJob jobForWorker(UUID worker) {
        return constructionJobs.values().stream().filter(job -> job.worker().equals(worker)).findFirst().orElse(null);
    }

    public synchronized List<ConstructionJob> constructionJobs() {
        return List.copyOf(constructionJobs.values());
    }

    synchronized boolean addConstructionJob(ConstructionJob job) {
        return onDuty(job.worker()) && restoreConstructionJob(job);
    }

    private boolean restoreConstructionJob(ConstructionJob job) {
        if (!canHoldJob(job.worker())
                || constructionJobs.containsKey(job.workplace())) {
            return false;
        }
        constructionJobs.put(job.workplace(), job);
        return true;
    }

    synchronized void removeConstructionJob(BlockPos workplace) {
        constructionJobs.remove(workplace);
    }

    private void clearJobFor(UUID citizen) {
        var job = jobForWorker(citizen);
        if (job != null) removeConstructionJob(job.workplace());
        if (citizen != null) logistics.values().stream().filter(n -> citizen.equals(n.worker())).forEach(n -> n.assign(null));
        if (citizen != null) offices.values().stream().filter(o -> citizen.equals(o.worker())).forEach(o -> o.assign(null));
        var site = productionFor(citizen);
        if (site != null) site.assign(null);
        if (citizen != null) banks.replaceAll((pos, branch) ->
                citizen.equals(branch.teller()) ? branch.withTeller(null) : branch);
    }

    public synchronized boolean availableForWork(UUID worker) {
        return canHoldJob(worker) && onDuty(worker);
    }

    // Medical leave suspends a current assignment, including across saves.
    private boolean canHoldJob(UUID worker) {
        return worker != null && hasCitizen(worker) && !life(worker).child() && jobForWorker(worker) == null && productionFor(worker) == null
                && logistics.values().stream().noneMatch(n -> worker.equals(n.worker()))
                && offices.values().stream().noneMatch(o -> worker.equals(o.worker()))
                && banks.values().stream().noneMatch(branch -> worker.equals(branch.teller()));
    }

    public synchronized List<ProductionSite> productionSites() { return List.copyOf(production.values()); }
    public synchronized ProductionSite production(BlockPos box) { return production.get(box); }

    public synchronized ProductionSite productionFor(UUID id) {
        return id == null ? null : production.values().stream().filter(site -> id.equals(site.worker())).findFirst().orElse(null);
    }

    public synchronized boolean registerProduction(ProductionSite site) {
        return production.putIfAbsent(site.box(), site) == null;
    }

    public synchronized boolean removeProduction(BlockPos box) {
        if (production.remove(box) == null) return false;
        logistics.values().forEach(node -> node.disconnect(box));
        return true;
    }

    public synchronized List<LogisticsNode> logisticsNodes() { return List.copyOf(logistics.values()); }
    public synchronized LogisticsNode logistics(BlockPos box) { return logistics.get(box); }

    public synchronized boolean registerLogistics(LogisticsNode node) {
        return logistics.putIfAbsent(node.box(), node) == null;
    }

    public synchronized boolean removeLogistics(BlockPos box) {
        if (logistics.remove(box) == null) return false;
        logistics.values().forEach(node -> node.disconnect(box));
        return true;
    }

    public synchronized boolean changeStorageWorker(LogisticsNode node, UUID id) {
        if (logistics.get(node.box()) != node || !node.warehouse() || (id == null ? node.worker() == null
                : node.worker() != null || !availableForWork(id))) return false;
        node.assign(id);
        return true;
    }

    public synchronized boolean changeProducer(ProductionSite site, UUID id) {
        if (production.get(site.box()) != site || (id == null ? site.worker() == null
                : site.worker() != null || !availableForWork(id))) return false;
        site.assign(id);
        return true;
    }

    public synchronized int bankCount() { return banks.size(); }
    public synchronized BankBranch bankFor(UUID worker) {
        return worker == null ? null : banks.values().stream().filter(b -> worker.equals(b.teller())).findFirst().orElse(null);
    }
    public synchronized List<ServiceOffice> offices() { return List.copyOf(offices.values()); }
    public synchronized ServiceOffice office(BlockPos pos) { return offices.get(pos); }
    public synchronized boolean registerOffice(ServiceOffice office) {
        return offices.putIfAbsent(office.box(), office) == null;
    }

    public synchronized boolean removeOffice(BlockPos pos) {
        if (offices.remove(pos) == null) return false;
        logistics.values().forEach(node -> node.disconnect(pos));
        return true;
    }

    public synchronized boolean staff(ServiceOffice office, UUID worker) {
        if (offices.get(office.box()) != office || (worker == null ? office.worker() == null
                : office.worker() != null || !availableForWork(worker))) return false;
        office.assign(worker);
        return true;
    }

    public synchronized BankBranch bank(BlockPos pos) { return banks.get(pos); }

    synchronized boolean registerBank(BankBranch branch) {
        return banks.putIfAbsent(branch.box(), branch) == null;
    }

    synchronized void removeBank(BlockPos pos) { banks.remove(pos); }

    synchronized boolean changeTeller(BankBranch current, UUID next) {
        if (next == null && current.teller() == null) return false;
        if (next != null && (current.teller() != null || !availableForWork(next))) return false;
        return banks.replace(current.box(), current, current.withTeller(next));
    }

    public synchronized List<Residence> residences() {
        return List.copyOf(residences);
    }

    public synchronized BlockPos builderHome() {
        return builderHome;
    }

    public synchronized List<UUID> people() {
        var result = new ArrayList<UUID>();
        if (builderId != null) result.add(builderId);
        result.addAll(residentHomes.keySet());
        return result;
    }

    public synchronized CitizenLife life(UUID id) {
        return id == null || !hasCitizen(id) ? null : lives.computeIfAbsent(id, CitizenLife::new);
    }

    public synchronized boolean onDuty(UUID id) {
        var person = life(id);
        return person != null && !person.child() && !person.onLeave();
    }

    private void forget(UUID id) {
        if (id == null) return;
        lives.remove(id);
        for (var life : lives.values()) if (id.equals(life.partner())) life.widowed();
    }

    public synchronized List<UUID> residents() {
        return List.copyOf(residentHomes.keySet());
    }

    public synchronized int population() {
        return residentHomes.size() + (builderId == null ? 0 : 1);
    }

    public synchronized boolean hasCitizen(UUID id) {
        return id.equals(builderId) || residentHomes.containsKey(id);
    }

    public synchronized BlockPos homeOf(UUID id) {
        return id.equals(builderId) ? builderHome : residentHomes.get(id);
    }

    public synchronized Set<BlockPos> occupiedBeds() {
        Set<BlockPos> beds = new HashSet<>();
        if (builderHome != null) {
            beds.add(builderHome);
        }
        residentHomes.values().stream().filter(Objects::nonNull).forEach(beds::add);
        return beds;
    }

    public synchronized long lastPopulationDay() {
        return lastPopulationDay;
    }

    synchronized void setLastPopulationDay(long day) {
        lastPopulationDay = day;
    }

    synchronized boolean addResident(UUID resident, BlockPos bed) {
        if (hasCitizen(resident) || !isVacantHome(bed)) {
            return false;
        }
        residentHomes.put(resident, bed.immutable());
        return true;
    }

    synchronized boolean removeResident(UUID resident) {
        if (!residentHomes.containsKey(resident)) {
            return false;
        }
        residentHomes.remove(resident);
        clearJobFor(resident);
        forget(resident);
        return true;
    }

    synchronized boolean setResidentHome(UUID resident, BlockPos bed) {
        if (!residentHomes.containsKey(resident) || Objects.equals(residentHomes.get(resident), bed)
                || (bed != null && !isVacantHome(bed))) {
            return false;
        }
        residentHomes.put(resident, bed == null ? null : bed.immutable());
        return true;
    }

    public synchronized List<BlockPos> household(BlockPos bed) {
        if (bed == null) return List.of();
        for (var house : residences) for (var unit : house.households()) {
            if (unit.beds().contains(bed)) return unit.beds();
        }
        return List.of();
    }

    private boolean mayLiveAt(UUID id, BlockPos bed) {
        var unit = household(bed);
        if (unit.isEmpty() || occupiedBeds().contains(bed)) return false;
        var profile = lives.get(id);
        for (var other : people()) {
            var home = homeOf(other);
            if (!id.equals(other) && home != null && unit.contains(home)
                    && (profile == null || !profile.family(lives.get(other)))) return false;
        }
        return true;
    }

    public synchronized boolean moveIn(UUID person, BlockPos bed) {
        if (!hasCitizen(person) || !mayLiveAt(person, bed)) return false;
        if (person.equals(builderId)) builderHome = bed.immutable();
        else residentHomes.put(person, bed.immutable());
        return true;
    }

    public synchronized boolean newborn(UUID id, UUID mother, BlockPos bed, long day) {
        var parent = life(mother);
        if (id == null || hasCitizen(id) || parent == null || !parent.due(day) || bed == null
                || !household(homeOf(mother)).contains(bed)) return false;
        var baby = CitizenLife.baby(id, parent, day);
        lives.put(id, baby);
        if (!mayLiveAt(id, bed)) { lives.remove(id); return false; }
        residentHomes.put(id, bed.immutable());
        parent.deliver(day);
        return true;
    }

    private boolean isVacantHome(BlockPos bed) {
        if (bed == null) {
            return false;
        }
        Set<BlockPos> occupied = occupiedBeds();
        return residences.stream().flatMap(residence -> residence.households().stream())
                .anyMatch(unit -> unit.beds().contains(bed) && unit.beds().stream().noneMatch(occupied::contains));
    }

    public synchronized List<ConstructionSite> buildings() { return List.copyOf(buildings.values()); }

    synchronized void recordBuilding(ConstructionJob job) {
        if (job.site() != null && job.phase() == ConstructionPhase.COMPLETE && job.residenceChecked())
            buildings.putIfAbsent(job.site().id(), job.site());
    }

    public synchronized void rememberFootprint(UUID id, List<common.cn.nsimu.simukraft.building.BuildingBlockData> blocks) {
        if (buildings.containsKey(id) && !footprints.containsKey(id)) {
            footprints.put(id,blocks.stream().filter(b -> !b.state().isAir()).mapToLong(b -> b.relativePos().asLong()).toArray());
        }
    }

    public synchronized boolean addFootprint(UUID id, Set<BlockPos> target) {
        var cells = footprints.get(id);
        if (cells == null) return false;
        for (long cell : cells) target.add(BlockPos.of(cell));
        return true;
    }

    public synchronized void forgetBuilding(UUID id) {
        buildings.remove(id);
        footprints.remove(id);
        constructionJobs.values().forEach(job -> job.forgetSite(id));
        residences.stream().filter(h -> h.constructionId().equals(id)).findFirst().ifPresent(this::clearHouse);
    }

    synchronized void recordCompletedResidence(Residence residence) {
        if (residence == null) {
            return;
        }
        List<BlockPos> newBeds = residence.beds();
        boolean duplicate = residences.stream().anyMatch(existing ->
                existing.constructionId().equals(residence.constructionId())
                        || existing.controlBoxes().stream().anyMatch(residence.controlBoxes()::contains)
                        || existing.beds().stream().anyMatch(newBeds::contains));
        if (!duplicate) {
            residences.add(residence);
        }
    }

    synchronized boolean removeResidence(BlockPos control) {
        var house = residences.stream().filter(residence -> residence.controlBoxes().contains(control))
                .findFirst().orElse(null);
        if (house == null) {
            return false;
        }
        clearHouse(house);
        return true;
    }

    private void clearHouse(Residence house) {
        residences.remove(house);
        if (builderHome != null && house.beds().contains(builderHome)) {
            builderHome = null;
        }
        var removedBeds = Set.copyOf(house.beds());
        residentHomes.replaceAll((resident, home) -> home != null && removedBeds.contains(home) ? null : home);
    }

    synchronized boolean setBuilderHome(BlockPos bed) {
        if (Objects.equals(builderHome, bed) || (bed != null && !isVacantHome(bed))) {
            return false;
        }
        builderHome = bed;
        return true;
    }

    synchronized void advanceConstruction(ConstructionJob job, long chargeCents, boolean hasDecorations) {
        if (chargeCents > 0) {
            double expense = chargeCents / 100.0D;
            withdrawFunds(expense);
            addFinanceTransaction(new FinanceTransactionData(System.currentTimeMillis(), null, "", expense, funds,
                    FinanceTransactionData.Type.EXPENSE, "construction"), 200);
        }
        job.advance(hasDecorations);
    }

    void setCityCorePos(BlockPos cityCorePos) {
        if (cityCorePos != null) {
            this.cityCorePos = cityCorePos.immutable();
        }
    }

    public synchronized double funds() {
        return funds;
    }

    synchronized boolean hasPurchasedChunk(long chunk) {
        return purchasedChunks.contains(chunk);
    }

    synchronized Set<Long> purchasedChunks() {
        return Set.copyOf(purchasedChunks);
    }

    synchronized boolean hasReleasedStarterChunk(long chunk) {
        return releasedStarterChunks.contains(chunk);
    }

    public synchronized int claimedChunkCount() {
        return CityTerritory.STARTER_COUNT - releasedStarterChunks.size() + purchasedChunks.size();
    }

    synchronized boolean purchaseChunk(long chunk, double price, UUID purchaser, String purchaserName) {
        if (CityTerritory.owns(this, ChunkPos.getX(chunk), ChunkPos.getZ(chunk)) || !withdrawFunds(price)) return false;
        if (!releasedStarterChunks.remove(chunk)) purchasedChunks.add(chunk);
        addFinanceTransaction(new FinanceTransactionData(System.currentTimeMillis(), purchaser, purchaserName,
                price, funds, FinanceTransactionData.Type.EXPENSE, "claim_chunk"), 200);
        return true;
    }

    public List<DistrictData> districts() { return List.copyOf(districts.values()); }
    public DistrictData district(UUID id) { return districts.get(id); }
    public DistrictData districtAt(BlockPos pos) { return districtAt(ChunkPos.pack(pos)); }
    DistrictData districtAt(long chunk) {
        for (var district : districts.values()) if (district.contains(chunk)) return district;
        return null;
    }
    void addDistrict(DistrictData district) { districts.put(district.id(), district); }
    void removeDistrict(DistrictData district) { districts.remove(district.id(), district); }

    synchronized boolean releaseChunk(long chunk) {
        var district = districtAt(chunk);
        if (chunk == ChunkPos.pack(cityCorePos) || (district != null && district.hasCoreIn(chunk))) return false;
        if (district != null) district.remove(chunk);
        if (CityTerritory.isStarter(this, ChunkPos.getX(chunk), ChunkPos.getZ(chunk))) {
            return releasedStarterChunks.add(chunk);
        }
        return purchasedChunks.remove(chunk);
    }

    public synchronized void setFunds(double funds) {
        this.funds = normalizeFunds(funds);
    }

    public synchronized boolean depositFunds(double amount) {
        double normalized = normalizeAmount(amount);
        if (normalized <= 0.0D) {
            return false;
        }
        funds = normalizeFunds(funds + normalized);
        return true;
    }

    public synchronized boolean withdrawFunds(double amount) {
        double normalized = normalizeAmount(amount);
        if (normalized <= 0.0D || funds < normalized) {
            return false;
        }
        funds = normalizeFunds(funds - normalized);
        return true;
    }

    public synchronized int cityLevel() {
        return cityLevel;
    }

    /**
     * setCityLevel: 写入已通过服务端升级校验的城市等级。
     */
    synchronized void setCityLevel(int cityLevel) {
        this.cityLevel = clampCityLevel(cityLevel);
    }

    /**
     * upgradeState: 返回城市升级任务的不可变快照，供网络视图和服务端 tick 使用。
     */
    public synchronized CityUpgradeState upgradeState() {
        return upgradeState;
    }

    /**
     * beginUpgrade: 扣除资源后记录升级起始时间，等级在任务完成时才变化。
     */
    synchronized void beginUpgrade(int targetLevel, long startedAt, int durationTicks) {
        if (upgradeState.active()) {
            throw new IllegalStateException("City upgrade is already in progress");
        }
        upgradeState = new CityUpgradeState(targetLevel, startedAt, durationTicks);
    }

    /**
     * completeUpgrade: 在任务到期且目标为连续下一级时提交等级变化。
     */
    synchronized CityUpgradeState completeUpgrade(long gameTime) {
        CityUpgradeState pending = upgradeState;
        if (!pending.isComplete(gameTime) || pending.targetLevel() != cityLevel + 1) {
            return CityUpgradeState.NONE;
        }
        cityLevel = clampCityLevel(pending.targetLevel());
        upgradeState = CityUpgradeState.NONE;
        return pending;
    }

    /**
     * restoreUpgradeState: 持久化失败时恢复完成前的升级任务快照。
     */
    synchronized void restoreUpgradeState(CityUpgradeState state) {
        upgradeState = state == null ? CityUpgradeState.NONE : state;
    }

    public Collection<CityMemberData> members() {
        return members.values();
    }

    public List<FinanceTransactionData> financeTransactions() {
        return List.copyOf(financeTransactions);
    }

    public synchronized void addFinanceTransaction(FinanceTransactionData transaction, int maxRecords) {
        addFinanceTransactionTracked(transaction, maxRecords);
    }

    /**
     * addFinanceTransactionTracked: 追加流水并返回因容量上限淘汰的旧记录，供失败回滚。
     */
    synchronized List<FinanceTransactionData> addFinanceTransactionTracked(FinanceTransactionData transaction,
                                                                           int maxRecords) {
        if (transaction == null) {
            return List.of();
        }
        financeTransactions.add(0, transaction);
        List<FinanceTransactionData> evictedTransactions = new ArrayList<>();
        while (financeTransactions.size() > Math.max(1, maxRecords)) {
            evictedTransactions.add(financeTransactions.remove(financeTransactions.size() - 1));
        }
        return List.copyOf(evictedTransactions);
    }

    /**
     * rollbackFinanceTransaction: 移除失败流水，并按原顺序恢复被容量上限淘汰的旧记录。
     */
    synchronized void rollbackFinanceTransaction(FinanceTransactionData transaction,
                                                 List<FinanceTransactionData> evictedTransactions) {
        if (transaction != null) {
            financeTransactions.remove(transaction);
        }
        if (evictedTransactions == null) {
            return;
        }
        for (int index = evictedTransactions.size() - 1; index >= 0; index--) {
            FinanceTransactionData evictedTransaction = evictedTransactions.get(index);
            if (evictedTransaction != null) {
                financeTransactions.add(evictedTransaction);
            }
        }
    }

    public Optional<CityMemberData> member(UUID playerId) {
        return Optional.ofNullable(members.get(playerId));
    }

    public void addOrUpdateMember(UUID playerId, String playerName, CityPermissionLevel permissionLevel) {
        if (playerId == null) {
            return;
        }
        members.compute(playerId, (id, existing) -> {
            if (existing == null) {
                return new CityMemberData(id, playerName, permissionLevel);
            }
            existing.setPlayerName(playerName);
            existing.setPermissionLevel(permissionLevel);
            return existing;
        });
    }

    public boolean removeMember(UUID playerId) {
        CityMemberData member = members.get(playerId);
        if (member != null && member.permissionLevel() == CityPermissionLevel.MAYOR) {
            return false;
        }
        if (members.remove(playerId) == null) return false;
        for (var district : districts.values()) district.removeMember(this, playerId);
        return true;
    }

    public boolean setPermission(UUID playerId, CityPermissionLevel permissionLevel) {
        CityMemberData member = members.get(playerId);
        if (member == null || member.permissionLevel() == CityPermissionLevel.MAYOR || permissionLevel == CityPermissionLevel.MAYOR) {
            return false;
        }
        member.setPermissionLevel(permissionLevel);
        return true;
    }

    // transferMayor: 原子切换市长身份，避免城市同时出现多个市长。
    public synchronized boolean transferMayor(UUID currentMayorId, UUID targetId, String targetName) {
        if (currentMayorId == null || targetId == null || currentMayorId.equals(targetId)) {
            return false;
        }
        CityMemberData currentMayor = members.get(currentMayorId);
        if (currentMayor == null || currentMayor.permissionLevel() != CityPermissionLevel.MAYOR) {
            return false;
        }
        currentMayor.setPermissionLevel(CityPermissionLevel.OFFICIAL);
        members.compute(targetId, (id, existing) -> {
            if (existing == null) {
                return new CityMemberData(id, targetName, CityPermissionLevel.MAYOR);
            }
            existing.setPlayerName(targetName);
            existing.setPermissionLevel(CityPermissionLevel.MAYOR);
            return existing;
        });
        return true;
    }

    public boolean hasPermission(UUID playerId, CityPermissionLevel required) {
        CityMemberData member = members.get(playerId);
        return member != null && member.permissionLevel().atLeast(required);
    }

    private static double normalizeAmount(double amount) {
        if (!Double.isFinite(amount)) {
            return 0.0D;
        }
        return normalizeFunds(Math.max(0.0D, amount));
    }

    private static double normalizeFunds(double value) {
        if (!Double.isFinite(value)) {
            return 0.0D;
        }
        return BigDecimal.valueOf(Math.max(0.0D, value)).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    /**
     * clampCityLevel: 将存档或内部写入的等级限制在协议支持范围内。
     */
    private static int clampCityLevel(int cityLevel) {
        return Math.min(CityLevelDefinition.MAX_LEVEL, Math.max(CityLevelDefinition.MIN_LEVEL, cityLevel));
    }

    private static String normalizeDimensionId(String dimensionId) {
        return dimensionId == null || dimensionId.isBlank() ? "minecraft:overworld" : dimensionId;
    }
}
