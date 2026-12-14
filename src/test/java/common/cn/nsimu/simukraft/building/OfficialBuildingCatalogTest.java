package common.cn.nsimu.simukraft.building;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Util;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

public final class OfficialBuildingCatalogTest {
    private static final String RELEASE_PACK_SHA = "b4601363644f666dcdf1a9960bfecc6a7625e774d55b8658e925d72007ecdf83";

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        try {
            verify(Path.of(args[0]));
        } finally {
            Util.shutdownExecutors();
        }
    }

    private static void verify(Path scratch) throws Exception {
        Path root = Files.createTempDirectory(scratch, "upstream-building-pack-");
        var catalog = BuildingPackageCatalog.snapshot(root);
        Path archive = root.resolve(BuildingPackageCatalog.OFFICIAL_PACKAGE_NAME);
        assert HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(archive)))
                .equals(RELEASE_PACK_SHA) : "Installed building pack differs from public release 2.3.1";
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            assert zip.stream().filter(entry -> !entry.isDirectory()).count() == 259;
            assert zip.stream().filter(entry -> entry.getName().endsWith(".nbt")).count() == 119;
            assert zip.stream().filter(entry -> entry.getName().endsWith(".json")).count() == 25;
        }
        var expected = Map.of("residential", 59, "commercial", 7, "industry", 13, "public", 8, "other", 28);
        assert BuildingPackageCatalog.categories().equals(List.of("residential", "commercial", "industry", "public", "other"));
        assert catalog.listBuildings("public").stream().filter(def -> def.metaFileName().equals("bank.sk"))
                .findFirst().orElseThrow().acceptsBankBox() : "2.3.1 bank has a control box without an accompanying JSON";
        int structuresRead = 0;
        for (String category : BuildingPackageCatalog.categories()) {
            var definitions = catalog.listBuildings(category);
            assert definitions.size() == expected.get(category) : category + " catalog count changed: " + definitions.size();
            for (var definition : definitions) {
                var structure = BuildingStructureFileLoader.load(definition)
                        .orElseThrow(() -> new AssertionError("Could not read: " + definition.metaFileName()));
                assert structure.blockCount() > 0 && structure.size().getX() > 0 : definition.metaFileName();
                structuresRead++;
            }
        }
        var house = catalog.listBuildings("residential").stream()
                .filter(entry -> entry.metaFileName().equals("colorful_wool_house.sk")).findFirst().orElseThrow();
        assert house.displayName().equals("多彩羊毛房") && house.displayNameEn().equals("Colorful Wool House");
        assert house.amount().equals("69.33元") : "Original cost changed: " + house.amount();
        var bounds = new BlockPos(10, 14, 13);
        assert BuildingMetadataReader.parseSize(house.size()).equals(bounds) : "Could not read original dimensions: " + house.size();
        assert BuildingMetadataReader.parseSize("10 × 14 × 13").equals(bounds);
        assert BuildingMetadataReader.parseSize("10 14 13").equals(bounds);
        var units = BuildingMetadataReader.readUnitDefinitions(house);
        assert units.size() == 2 && units.getFirst().contains(new BlockPos(1, 0, 4)) : "Original unit bounds were lost";
        var bar = catalog.listBuildings("commercial").stream()
                .filter(entry -> entry.metaFileName().equals("bar.sk")).findFirst().orElseThrow();
        assert bar.readFileText("bar.json").orElseThrow().contains("shop_sells_honey_bottle") : "Companion building JSON was lost";
        assert BuildingPackageCatalog.reload(root).listBuildings("residential").size() == expected.get("residential");
        System.out.println("NSUK 2.3.1 official package hash matched; " + structuresRead + " catalog structures decoded");

        verifyPlacement(catalog, house);
        verifyPlayerPackages(root, archive);
    }

    private static void verifyPlayerPackages(Path root, Path archive) throws Exception {
        byte[] structure;
        try (var zip = new ZipFile(archive.toFile())) {
            var source = zip.getEntry("buildings/residential/ultra_small_house_v2.nbt");
            try (var input = zip.getInputStream(source)) { structure = input.readAllBytes(); }
        }
        var custom = root.resolve("player-blueprints.zip");
        writePlayerPackage(custom, "Imported house", structure);
        Files.writeString(root.resolve("bad.zip"), "not a zip");
        var imported = BuildingPackageCatalog.reload(root);
        assert imported.totalBuildings() == 116;
        assert imported.issues().stream().anyMatch(issue -> issue.file().equals("bad.zip")
                && issue.kind() == BuildingPackageCatalog.IssueKind.UNREADABLE_PACKAGE);
        assert imported.issues().stream().anyMatch(issue -> issue.file().equals("player-blueprints.zip")
                && issue.entry().equals("broken.sk") && issue.kind() == BuildingPackageCatalog.IssueKind.INVALID_BLUEPRINT);
        assert playerBuilding(imported).displayName().equals("Imported house");
        writePlayerPackage(custom, "Updated house", structure);
        var updated = BuildingPackageCatalog.reload(root);
        assert updated.totalBuildings() == 116 && playerBuilding(updated).displayName().equals("Updated house");
        assert updated.listBuildings("residential").stream().anyMatch(b -> b.metaFileName().equals("ultra_small_house_v2.sk"));
        assert HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(archive)))
                .equals(RELEASE_PACK_SHA) : "Reload touched an installed official archive";
    }

    private static BuildingCatalog.BuildingDefinition playerBuilding(BuildingPackageCatalog.CatalogSnapshot snapshot) {
        return snapshot.listBuildings("residential").stream().filter(b -> b.metaFileName().equals("imported.sk"))
                .findFirst().orElseThrow();
    }

    private static void writePlayerPackage(Path file, String name, byte[] structure) throws Exception {
        try (var zip = new ZipOutputStream(Files.newOutputStream(file))) {
            Map<String, byte[]> entries = Map.of(
                    "imported.sk", ("name: " + name + "\namount: 1.00\n").getBytes(StandardCharsets.UTF_8),
                    "imported.nbt", structure,
                    "broken.sk", "name: Missing structure\n".getBytes(StandardCharsets.UTF_8));
            for (var entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry("buildings/residential/" + entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
    }

    private static void verifyPlacement(BuildingPackageCatalog.CatalogSnapshot catalog, BuildingCatalog.BuildingDefinition house) {
        var villa = catalog.listBuildings("residential").stream()
                .filter(entry -> entry.metaFileName().equals("wood_two_stories_villa.sk")).findFirst().orElseThrow();
        var villaStructure = BuildingStructureService.loadStructure(villa).orElseThrow();
        assert villaStructure.blocks().size() == BuildingStructureFileLoader.load(villa).orElseThrow().blockCount();
        assert villaStructure.poiDefinitions().stream().anyMatch(poi -> poi.id().equals("residential"));
        BlockPos origin = new BlockPos(100, 64, -100);
        var eastFacingVilla = BuildingStructureService.resolvePlacedBlocks(villaStructure, origin, 90);
        var bed = villaStructure.blocks().stream().filter(block -> block.state().is(Blocks.RED_BED)).findFirst().orElseThrow();
        var placedBed = eastFacingVilla.get(villaStructure.blocks().indexOf(bed));
        var sourcePos = bed.relativePos();
        assert placedBed.relativePos().equals(origin.offset(-sourcePos.getZ(), sourcePos.getY(), sourcePos.getX()));
        var sourceFacing = bed.state().getValue(BlockStateProperties.HORIZONTAL_FACING);
        assert placedBed.state().getValue(BlockStateProperties.HORIZONTAL_FACING) == sourceFacing.getClockWise();
        assert BuildingTransform.inverseRotatePosition(placedBed.relativePos().subtract(origin), 90).equals(sourcePos);
        assert BuildingStructureService.loadStructure(house).isEmpty() : "A blueprint must not silently omit unregistered blocks";

        CompoundTag bannerState = new CompoundTag();
        bannerState.putString("Name", "minecraft:white_banner");
        CompoundTag bannerData = new CompoundTag();
        bannerData.putString("id", "minecraft:banner");
        CompoundTag banner = new CompoundTag();
        banner.put("pos", list(IntTag.valueOf(3), IntTag.valueOf(1), IntTag.valueOf(2)));
        banner.putInt("state", 0);
        banner.put("nbt", bannerData);
        CompoundTag itemFrameData = new CompoundTag();
        itemFrameData.putString("id", "minecraft:item_frame");
        CompoundTag itemFrame = new CompoundTag();
        itemFrame.put("pos", list(DoubleTag.valueOf(3.5), DoubleTag.valueOf(1.5), DoubleTag.valueOf(2.5)));
        itemFrame.put("nbt", itemFrameData);
        CompoundTag fixture = new CompoundTag();
        fixture.put("palette", list(bannerState));
        fixture.put("blocks", list(banner));
        var bat = itemFrame.copy();
        bat.getCompoundOrEmpty("nbt").putString("id", "minecraft:bat");
        var citizen = itemFrame.copy();
        citizen.getCompoundOrEmpty("nbt").putString("id", "simukraft:citizen");
        var trader = itemFrame.copy();
        trader.getCompoundOrEmpty("nbt").putString("id", "minecraft:wandering_trader");
        fixture.put("entities", list(bat, itemFrame, citizen, trader));
        var blocks = BuildingStructureService.parseBlocks(fixture);
        assert blocks.getFirst().state().is(Blocks.WHITE_BANNER);
        assert blocks.getFirst().copyBlockEntityData().equals(bannerData);
        var entities = BuildingStructureService.parseEntities(fixture);
        assert entities.size() == 1 : "Construction must select the same decorations as the original builder";
        assert entities.getFirst().copyEntityData().equals(itemFrameData);
        assert entities.getFirst().blockPos().equals(new BlockPos(3, 1, 2));
        assert BuildingTransform.directionFromRotation(90) == Direction.EAST;
        CompoundTag chain = new CompoundTag();
        chain.putString("Name", "minecraft:chain");
        CompoundTag chainProperties = new CompoundTag();
        chainProperties.putString("axis", "x");
        chainProperties.putString("waterlogged", "true");
        chain.put("Properties", chainProperties);
        fixture.put("palette", list(chain));
        banner.remove("nbt");
        var ironChain = BuildingStructureService.parseBlocks(fixture).getFirst().state();
        assert ironChain.is(Blocks.IRON_CHAIN);
        assert ironChain.getValue(BlockStateProperties.AXIS) == Direction.Axis.X;
        assert ironChain.getValue(BlockStateProperties.WATERLOGGED);
        chainProperties.putString("axis", "upside_down");
        expectInvalid(fixture, "Invalid");
        chainProperties.putString("axis", "x");
        chainProperties.putString("unknown_property", "true");
        expectInvalid(fixture, "Unknown property");

        CompoundTag carpet = new CompoundTag();
        carpet.putString("Name", "simukraft:white_carpet");
        fixture.put("palette", list(carpet));
        var placedCarpet = BuildingStructureService.parseBlocks(fixture).getFirst();
        assert placedCarpet.state().is(Blocks.WHITE_CARPET);
        assert placedCarpet.relativePos().equals(new BlockPos(3, 1, 2));
        assert ConstructionMaterials.acceptedItems(placedCarpet.state()).isEmpty();
        banner.put("nbt", bannerData);
        expectInvalid(fixture, "unsupported block data");
        banner.remove("nbt");
        carpet.put("Properties", chainProperties);
        expectInvalid(fixture, "Unregistered block");
        carpet.remove("Properties");
        carpet.putString("Name", "simukraft:unknown_carpet");
        expectInvalid(fixture, "Unregistered block");

        CompoundTag lectern = new CompoundTag();
        lectern.putString("Name", "minecraft:lectern");
        CompoundTag flags = new CompoundTag();
        flags.putString("has_book", "true");
        lectern.put("Properties", flags);
        fixture.put("palette", list(lectern));
        CompoundTag lecternData = new CompoundTag();
        lecternData.putString("id", "minecraft:lectern");
        banner.put("nbt", lecternData);
        fixture.putInt("DataVersion", 3465);
        assert !BuildingStructureService.parseBlocks(fixture).getFirst().state().getValue(BlockStateProperties.HAS_BOOK);
        lecternData.put("Book", new CompoundTag());
        assert BuildingStructureService.parseBlocks(fixture).getFirst().state().getValue(BlockStateProperties.HAS_BOOK);
        System.out.println("Strict properties, legacy carpet and empty lectern checks passed");
        System.out.println("Official villa block count and rotation matched; banner and item frame NBT retained");
    }

    private static void expectInvalid(CompoundTag fixture, String reason) {
        try {
            BuildingStructureService.parseBlocks(fixture);
            throw new AssertionError("Invalid blueprint accepted: " + reason);
        } catch (IllegalArgumentException invalid) {
            assert invalid.getMessage().contains(reason) : invalid.getMessage();
        }
    }

    private static ListTag list(net.minecraft.nbt.Tag... tags) {
        ListTag result = new ListTag();
        for (var tag : tags) {
            result.add(tag);
        }
        return result;
    }
}
