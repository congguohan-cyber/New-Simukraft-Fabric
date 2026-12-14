package common.cn.nsimu.simukraft.city;

import com.mojang.serialization.Codec;
import common.cn.nsimu.simukraft.exchange.StockExchange;
import common.cn.nsimu.simukraft.virtualvein.VeinFields;
import common.cn.nsimu.simukraft.virtualvein.VirtualVeinFieldKey;
import common.cn.nsimu.simukraft.virtualvein.VirtualVeinFieldProfile;
import common.cn.nsimu.simukraft.building.ConstructionPhase;
import common.cn.nsimu.simukraft.building.ConstructionSite;
import common.cn.nsimu.simukraft.building.Residence;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

public final class CityLedger extends SavedData {
    public static final int MAX_CITY_NAME_LENGTH = 20;
    private static final Pattern CITY_NAME = Pattern.compile("[a-zA-Z0-9\\u4e00-\\u9fa5]+(?: [a-zA-Z0-9\\u4e00-\\u9fa5]+)*");
    private static final Codec<CityLedger> CODEC = CompoundTag.CODEC.xmap(CityLedger::load, CityLedger::save);
    // This generic storage fixer leaves the Cities payload alone and works with the 26.1.2 disk reader.
    public static final SavedDataType<CityLedger> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath("simukraft", "cities"), CityLedger::new, CODEC,
            DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    private final List<CityData> cities = new ArrayList<>();
    private long territoryRevision;
    private final StockExchange exchange = new StockExchange();
    private final VeinFields fields = new VeinFields();

    public StockExchange exchange() { return exchange; }
    public VirtualVeinFieldProfile field(VirtualVeinFieldKey key) { return fields.get(key); }
    public void storeField(VirtualVeinFieldProfile field) {
        fields.put(field);
        setDirty();
    }

    public static CityLedger get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    public boolean isBound(String dimension, BlockPos pos) {
        if (at(dimension, pos) != null) return true;
        for (var city : citiesIn(dimension)) {
            var district = city.districtAt(pos);
            if (district != null && district.isCore(pos)) return true;
        }
        return false;
    }

    public CityData memberCity(UUID player) {
        return cities.stream().filter(city -> city.hasPermission(player, CityPermissionLevel.CITIZEN))
                .findFirst().orElse(null);
    }

    static boolean validName(String name) {
        return name.length() >= 2 && name.length() <= MAX_CITY_NAME_LENGTH && CITY_NAME.matcher(name).matches();
    }

    public CityData ownedBy(UUID player) {
        return cities.stream().filter(city -> city.hasPermission(player, CityPermissionLevel.MAYOR))
                .findFirst().orElse(null);
    }

    public void recordBuilder(CityData city, UUID builder) {
        city.setBuilderId(builder);
        setDirty();
    }

    public void releaseBuilder(UUID builder) {
        cities.stream().filter(city -> builder.equals(city.builderId())).findFirst().ifPresent(city -> recordBuilder(city, null));
    }

    public CityData cityForCitizen(String dimension, UUID citizen) {
        return cities.stream().filter(city -> dimension.equals(city.dimensionId()) && city.hasCitizen(citizen))
                .findFirst().orElse(null);
    }

    public List<CityData> citiesIn(String dimension) {
        return cities.stream().filter(city -> dimension.equals(city.dimensionId())).toList();
    }

    public boolean addResident(CityData city, UUID resident, BlockPos bed) {
        if (!city.addResident(resident, bed)) {
            return false;
        }
        setDirty();
        return true;
    }

    public void releaseResident(UUID resident) {
        if (cities.stream().anyMatch(city -> city.removeResident(resident))) {
            setDirty();
        }
    }

    public void updateResidentHome(CityData city, UUID resident, BlockPos bed) {
        if (city.setResidentHome(resident, bed)) {
            setDirty();
        }
    }

    public void markPopulationDay(CityData city, long day) {
        city.setLastPopulationDay(day);
        setDirty();
    }

    public CityData employeeAtBuildBox(String dimension, BlockPos pos) {
        return cities.stream().filter(city -> city.dimensionId().equals(dimension) && city.constructionJob(pos) != null)
                .findFirst().orElse(null);
    }

    public CityData cityForConstructionWorker(String dimension, UUID builder) {
        return cities.stream().filter(city -> dimension.equals(city.dimensionId()) && city.jobForWorker(builder) != null)
                .findFirst().orElse(null);
    }

    public CityData cityForBank(String dimension, BlockPos pos) {
        return cities.stream().filter(city -> dimension.equals(city.dimensionId()) && city.bank(pos) != null)
                .findFirst().orElse(null);
    }

    public void registerBank(CityData city, ConstructionJob job, BlockPos pos) {
        if (job.phase() != ConstructionPhase.COMPLETE || job.site() == null
                || city.constructionJob(job.workplace()) != job || cityForBank(city.dimensionId(), pos) != null) return;
        if (city.registerBank(new BankBranch(job.site().id(), pos, job.site().displayName(), null))) setDirty();
    }

    public void removeBank(String dimension, BlockPos pos) {
        var city = cityForBank(dimension, pos);
        if (city != null) {
            city.removeBank(pos);
            setDirty();
        }
    }

    public boolean changeTeller(CityData city, BankBranch current, UUID worker) {
        if (!city.changeTeller(current, worker)) return false;
        setDirty();
        return true;
    }

    public List<CityData> citiesNamed(String name) {
        return cities.stream().filter(city -> city.cityName().equalsIgnoreCase(name)).toList();
    }

    public CityData cityForResidence(String dimension, BlockPos control) {
        return cities.stream().filter(city -> dimension.equals(city.dimensionId()) && city.residences().stream()
                .anyMatch(residence -> residence.controlBoxes().contains(control))).findFirst().orElse(null);
    }

    public void removeResidence(String dimension, BlockPos control) {
        CityData city = cityForResidence(dimension, control);
        if (city != null && city.removeResidence(control)) {
            setDirty();
        }
    }

    public void finishResidenceCheck(CityData city, ConstructionJob job, Residence residence) {
        city.recordCompletedResidence(residence);
        job.markResidenceChecked();
        city.recordBuilding(job);
        setDirty();
    }

    public void updateBuilderHome(CityData city, BlockPos bed) {
        if (city.setBuilderHome(bed)) {
            setDirty();
        }
    }

    public boolean assignBuilder(CityData city, BlockPos pos) {
        return assignBuilder(city, pos, city.builderId());
    }

    public boolean assignBuilder(CityData city, BlockPos pos, UUID worker) {
        if (worker == null || employeeAtBuildBox(city.dimensionId(), pos) != null
                || !city.addConstructionJob(new ConstructionJob(worker, pos))) {
            return false;
        }
        setDirty();
        return true;
    }

    public void releaseBuildBox(String dimension, BlockPos pos) {
        CityData city = employeeAtBuildBox(dimension, pos);
        if (city != null) {
            city.removeConstructionJob(pos);
            setDirty();
        }
    }

    public ConstructionSite queueConstruction(CityData city, ConstructionSite order) {
        var job = city.constructionJob(order.buildBoxPos());
        if (job == null || job.planningActive() || !order.builderId().equals(job.worker())) {
            return null;
        }
        var current = job.site();
        if (current != null && current.samePlan(order)) {
            return current;
        }
        if (current != null && job.entries() > 0 && !job.canPlan()) {
            return null;
        }
        job.setSite(order);
        setDirty();
        return order;
    }

    public void updateConstructionPhase(ConstructionJob job, ConstructionPhase phase) {
        if (job.setPhase(phase)) {
            setDirty();
        }
    }

    public void advanceConstruction(CityData city, ConstructionJob job, long chargeCents, boolean hasDecorations) {
        city.advanceConstruction(job, chargeCents, hasDecorations);
        setDirty();
    }

    public boolean canConstructInOwnedChunk(CityData city, int chunkX, int chunkZ) {
        return CityTerritory.owns(city, chunkX, chunkZ) && cities.stream().noneMatch(other ->
                other != city && other.dimensionId().equals(city.dimensionId()) && CityTerritory.owns(other, chunkX, chunkZ));
    }

    public boolean isClaimed(String dimension, int chunkX, int chunkZ) {
        return cities.stream().anyMatch(city -> city.dimensionId().equals(dimension)
                && CityTerritory.owns(city, chunkX, chunkZ));
    }

    public long territoryRevision() {
        return territoryRevision;
    }

    void markTerritoryChanged() {
        territoryRevision++;
        setDirty();
    }

    public Visit interact(UUID player, String playerName, String dimension, BlockPos pos) {
        CityData cityAtCore = at(dimension, pos);
        if (cityAtCore != null) {
            Status status = cityAtCore.hasPermission(player, CityPermissionLevel.MAYOR) ? Status.OWNER : Status.VISITOR;
            return new Visit(status, cityAtCore);
        }
        CityData existingCity = memberCity(player);
        if (existingCity != null) {
            return new Visit(Status.ALREADY_FOUNDED, existingCity);
        }
        if (ChunkPos.rangeClosed(ChunkPos.containing(pos), 1).anyMatch(chunk -> isClaimed(dimension, chunk.x(), chunk.z()))) {
            return new Visit(Status.AREA_UNAVAILABLE, null);
        }
        CityData founded = new CityData(UUID.randomUUID(), "未命名城市", player, playerName, pos);
        founded.setDimensionId(dimension);
        cities.add(founded);
        markTerritoryChanged();
        return new Visit(Status.FOUNDED, founded);
    }

    public CityData at(String dimension, BlockPos pos) {
        return cities.stream().filter(city -> city.dimensionId().equals(dimension) && city.cityCorePos().equals(pos))
                .findFirst().orElse(null);
    }

    public RenameStatus renameCity(CityData city, UUID player, String input) {
        if (city == null || !cities.contains(city) || !city.hasPermission(player, CityPermissionLevel.MAYOR)) {
            return RenameStatus.NO_PERMISSION;
        }
        String name = input == null ? "" : input.strip();
        if (!validName(name)) {
            return RenameStatus.INVALID_NAME;
        }
        if (name.equals(city.cityName())) return RenameStatus.UNCHANGED;
        if (cities.stream().anyMatch(other -> other != city && other.cityName().equalsIgnoreCase(name))) {
            return RenameStatus.DUPLICATE_NAME;
        }
        city.setCityName(name);
        setDirty();
        return RenameStatus.RENAMED;
    }

    private static CityLedger load(CompoundTag tag) {
        CityLedger ledger = new CityLedger();
        for (Tag child : tag.getListOrEmpty("Cities")) {
            if (child instanceof CompoundTag cityTag) {
                ledger.cities.add(CityData.fromTag(cityTag));
            }
        }
        ledger.fields.load(tag.getListOrEmpty("VeinFields"));
        tag.getCompound("Exchange").ifPresent(ledger.exchange::load);
        return ledger;
    }

    private CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        ListTag records = new ListTag();
        for (CityData city : cities) {
            records.add(city.toTag());
        }
        tag.put("Cities", records);
        tag.put("VeinFields", fields.save());
        tag.put("Exchange", exchange.save());
        return tag;
    }

    public enum Status { FOUNDED, OWNER, VISITOR, ALREADY_FOUNDED, AREA_UNAVAILABLE }

    public enum RenameStatus { RENAMED, UNCHANGED, NO_PERMISSION, INVALID_NAME, DUPLICATE_NAME }

    public record Visit(Status status, CityData city) {}
}
