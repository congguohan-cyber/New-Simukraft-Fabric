package common.cn.nsimu.simukraft.fabric;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import common.cn.nsimu.simukraft.building.BuildingMetadataReader;
import common.cn.nsimu.simukraft.building.BuildingTransform;
import common.cn.nsimu.simukraft.city.ProductionSite;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipInputStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Only pair trusted production rules with the exact structure that owns those container coordinates. */
final class IndustryCatalog {
    private static final List<String> BUILDINGS = List.of("brick_factory", "brick_kiln", "mud_pit", "suger_factory",
            "ironworks", "cheese_factory", "fishers_house", "farm_chicken_small", "farm_cow_small", "farm_pig_small", "farm_sheep_small",
            "lumberjacks_house");
    private static final Map<String, Plan> PLANS = load();

    enum Operation { CHEESE, CRAFT, BREED, SHEAR, EGGS, CLAY, LOGGING }
    record Material(Item item, int amount) {}
    record Product(Item item, int base, int range, double chance) {
        ItemStack maximum() { return new ItemStack(item, base + range - 1); }
    }
    record Step(List<BlockPos> points, int end) {}
    record Recipe(String id, List<Material> materials, List<Product> products, List<Step> steps, Operation operation, List<BlockPos> vats) {
        int duration() { return steps.getLast().end(); }
        Step step(int ticks) {
            for (var step : steps) if (step.end() > ticks) return step;
            return steps.getLast();
        }
    }
    record Forest(BlockPos size, int radius, int minY, int maxY, int columns, int minLeaves, int maxBlocks) {}
    record Plan(String name, List<BlockPos> inputs, List<BlockPos> outputs, List<Recipe> recipes,
                int start, int end, EntityType<? extends Animal> animal, int initialCount, Forest forest) {
        Recipe recipe(String id) {
            return recipes.stream().filter(r -> r.id().equals(id)).findFirst().orElse(null);
        }
    }

    private IndustryCatalog() {}

    // The chicken/pig and cow/sheep structures are byte-for-byte identical in the official pack.
    static String key(String file, String hash) { return file + ":" + hash; }
    static Plan find(String key) { return PLANS.get(key); }

    static BlockPos placed(ProductionSite site, BlockPos point) {
        return site.origin().offset(BuildingTransform.rotatePosition(point, site.rotation()));
    }

    private static Map<String, Plan> load() {
        Map<String, Plan> result = new HashMap<>();
        Map<String, byte[]> files = new HashMap<>();
        String root = "buildings/industry/";
        try (var zip = new ZipInputStream(IndustryCatalog.class.getResourceAsStream(
                "/assets/simukraft/building/official_building.zip"))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().startsWith(root)) files.put(entry.getName().substring(root.length()), zip.readAllBytes());
            }
            var digest = MessageDigest.getInstance("SHA-256");
            for (String name : BUILDINGS) {
                String hash = HexFormat.of().formatHex(digest.digest(files.get(name + ".nbt")));
                var data = JsonParser.parseString(new String(files.get(name + ".json"), StandardCharsets.UTF_8)).getAsJsonObject();
                var plan = parse(name, data, new String(files.get(name + ".sk"), StandardCharsets.UTF_8));
                if (!plan.recipes().isEmpty()) result.put(key(name + ".nbt", hash), plan);
            }
        } catch (IOException | java.security.NoSuchAlgorithmException error) {
            throw new IllegalStateException("Cannot read bundled industry plans", error);
        }
        return Map.copyOf(result);
    }

    private static Plan parse(String name, JsonObject data, String metadata) {
        var containers = data.getAsJsonObject("containers");
        var inputs = points(containers.getAsJsonObject("input"));
        var outputs = points(containers.getAsJsonObject("output"));
        var spawn = data.getAsJsonObject("spawnEntity");
        EntityType<? extends Animal> animal = spawn == null || !spawn.get("enabled").getAsBoolean() ? null :
                switch (spawn.get("type").getAsString()) {
                    case "minecraft:chicken" -> EntityType.CHICKEN;
                    case "minecraft:cow" -> EntityType.COW;
                    case "minecraft:pig" -> EntityType.PIG;
                    case "minecraft:sheep" -> EntityType.SHEEP;
                    default -> throw new IllegalArgumentException(name);
                };
        var time = data.getAsJsonObject("workTime");
        Forest forest = null;
        var recipes = new ArrayList<Recipe>();
        for (var element : data.getAsJsonArray("recipes")) {
            var rule = element.getAsJsonObject();
            var steps = new ArrayList<Step>();
            List<BlockPos> targets = outputs;
            Operation operation = null;
            int duration = 0;
            for (var action : rule.getAsJsonArray("steps")) {
                var step = action.getAsJsonObject();
                switch (step.get("type").getAsString()) {
                    case "move_to_container" -> targets = "input".equals(step.get("container").getAsString()) ? inputs : outputs;
                    case "move_to" -> targets = points(data.getAsJsonObject("points").getAsJsonObject(step.get("point").getAsString()));
                    case "move_to_entity" -> targets = points(data.getAsJsonObject("points").getAsJsonObject("stand"));
                    case "craft_recipe" -> operation = Operation.CRAFT;
                    case "harvest_block_clusters" -> {
                        var area = data.getAsJsonObject("workArea");
                        var size = BuildingMetadataReader.parseSize(metadata.lines().filter(l -> l.startsWith("size:"))
                                .findFirst().orElseThrow().substring(5));
                        forest = new Forest(size, area.get("radius").getAsInt(), area.get("minYOffset").getAsInt(),
                                area.get("maxYOffset").getAsInt(), area.get("scanColumnsPerTick").getAsInt(),
                                step.get("minAttachedBlocks").getAsInt(), step.get("maxClusterBlocks").getAsInt());
                        operation = Operation.LOGGING;
                    }
                    case "breed_entities" -> operation = Operation.BREED;
                    case "shear_entities" -> operation = Operation.SHEAR;
                    case "collect_drops" -> {
                        if (operation == null && animal == EntityType.CHICKEN) operation = Operation.EGGS;
                    }
                }
                if (step.has("ticks") && step.get("ticks").getAsInt() > 0) {
                    duration += step.get("ticks").getAsInt();
                    steps.add(new Step(targets, duration));
                }
            }
            List<BlockPos> vats = List.of();
            if (name.equals("brick_factory") && rule.get("id").getAsString().equals("dirt_water_to_clay_ball")) {
                vats = points(data.getAsJsonObject("points").getAsJsonObject("clay_bed"));
                if (vats.size() != 10 || vats.stream().distinct().count() != 10) continue;
                operation = Operation.CLAY;
            }
            if (name.equals("cheese_factory")) {
                var points = data.getAsJsonObject("points");
                vats = List.copyOf(points(points.getAsJsonObject("milk_pool")));
                if (vats.size()!=24 || vats.stream().distinct().count()!=24) continue;
                int pour = vats.size()*20;
                steps.clear();
                steps.add(new Step(inputs,10));
                steps.add(new Step(points(points.getAsJsonObject("pour_stand")),pour));
                steps.add(new Step(points(points.getAsJsonObject("stir_stand")),pour+220));
                steps.add(new Step(outputs,pour+230));
                operation = Operation.CHEESE;
            }
            if (operation == null || steps.isEmpty()) continue;
            var materials = new ArrayList<Material>();
            var products = new ArrayList<Product>();
            for (var entry : rule.getAsJsonArray("inputs")) {
                var value = entry.getAsJsonObject();
                // The hut accepts any sapling. Its displayed example never limits the inventory matcher to oak.
                var input = operation == Operation.LOGGING && "minecraft:saplings".equals(value.get("tag").getAsString())
                        ? Items.OAK_SAPLING : item(value);
                materials.add(new Material(input, value.get("count").getAsInt()));
            }
            for (var entry : rule.getAsJsonArray("outputs")) {
                var value = entry.getAsJsonObject();
                products.add(new Product(item(value), value.get("baseAmount").getAsInt(),
                        value.has("randomRange") ? Math.max(1, value.get("randomRange").getAsInt()) : 1,
                        value.has("probability") ? value.get("probability").getAsDouble() : 1.0));
            }
            if (materials.stream().anyMatch(m -> m.item() == null) || products.stream().anyMatch(p -> p.item() == null)) continue;
            recipes.add(new Recipe(rule.get("id").getAsString(), List.copyOf(materials), List.copyOf(products),
                    List.copyOf(steps), operation, vats));
        }
        return new Plan(name, inputs, outputs, List.copyOf(recipes), time == null ? 0 : time.get("start").getAsInt(),
                time == null ? 12000 : time.get("end").getAsInt(), animal, animal == null ? 0 : spawn.get("count").getAsInt(), forest);
    }

    private static Item item(JsonObject value) {
        return BuiltInRegistries.ITEM.get(Identifier.parse(value.get("item").getAsString())).map(holder -> holder.value()).orElse(null);
    }

    private static List<BlockPos> points(JsonObject spec) {
        if (spec.has("pos")) return List.of(point(spec.getAsJsonArray("pos")));
        var result = new ArrayList<BlockPos>();
        for (var value : spec.getAsJsonArray("positions")) result.add(point(value.getAsJsonArray()));
        return List.copyOf(result);
    }

    private static BlockPos point(JsonArray pos) {
        return new BlockPos(pos.get(0).getAsInt(), pos.get(1).getAsInt(), pos.get(2).getAsInt());
    }
}
