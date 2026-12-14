package common.cn.nsimu.simukraft.fabric;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import common.cn.nsimu.simukraft.city.ServiceOffice;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.ZipInputStream;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/** Read only rules belonging to the bundled, hash-matched shops and medical facilities. */
final class ShopCatalog {
    record Good(String id, int count, long cents) {
        ItemStack stack() { return MarketService.stack(Identifier.parse(id)); }
        boolean money() { return cents > 0; }
    }
    record Stock(String id, int max, int initial, int restock, int interval) {}
    record Deal(List<Good> cost, Good result, List<Good> ingredients, boolean servesFood) {
        long price() { return cost.getFirst().cents(); }
    }
    record Plan(String name, String hash, int rings, List<BlockPos> stores, List<Deal> deals, Map<String, Stock> stock) {}
    private static final Map<String, Plan> PLANS = load();
    private ShopCatalog() {}

    static Plan lookup(String structure, String hash) {
        var plan = PLANS.get(structure);
        return plan != null && plan.hash().equals(hash) ? plan : null;
    }

    static Plan plan(ServiceOffice office) { return PLANS.get(office.facility()); }
    static List<Plan> plans() { return List.copyOf(PLANS.values()); }

    static void restock(ServiceOffice office, long time) {
        var plan = plan(office);
        if (plan != null) for (var s : plan.stock().values()) {
            office.supply(s.id(), s.initial(), s.max(), s.restock(), s.interval(), time);
        }
    }

    private static List<Good> goods(JsonArray rows) {
        var result = new ArrayList<Good>();
        if (rows != null) for (var entry : rows) {
            var line = entry.getAsJsonObject();
            if (line.has("money")) result.add(new Good("", 0, line.get("money").getAsBigDecimal().movePointRight(2).longValueExact()));
            else result.add(new Good(line.get("item").getAsString(), line.get("count").getAsInt(), 0));
        }
        return List.copyOf(result);
    }

    private static int optional(JsonObject data, String key) { return data.has(key) ? data.get(key).getAsInt() : 0; }

    private static Map<String, Plan> load() {
        var plans = new LinkedHashMap<String, Plan>();
        var files = new HashMap<String, byte[]>();
        try (var zip = new ZipInputStream(ShopCatalog.class.getResourceAsStream("/assets/simukraft/building/official_building.zip"))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                var path = entry.getName();
                if (path.startsWith("buildings/commercial/") || path.startsWith("buildings/public/clinic.")
                        || path.startsWith("buildings/public/hospital_small.")) files.put(path, zip.readAllBytes());
            }
            var digest = MessageDigest.getInstance("SHA-256");
            for (var path : new TreeSet<>(files.keySet())) {
                if (!path.endsWith(".json")) continue;
                var data = JsonParser.parseString(new String(files.get(path), StandardCharsets.UTF_8)).getAsJsonObject();
                var file = path.substring(0, path.length() - 5) + ".nbt";
                var name = file.substring(file.lastIndexOf('/')+1);
                var hash = HexFormat.of().formatHex(digest.digest(files.get(file)));
                var positions = new ArrayList<BlockPos>();
                var stock = new LinkedHashMap<String, Stock>();
                var deals = new ArrayList<Deal>();
                if (data.has("offers")) {
                    for (var point : data.getAsJsonObject("containers").getAsJsonObject("input").getAsJsonArray("positions")) {
                        var p = point.getAsJsonArray();
                        positions.add(new BlockPos(p.get(0).getAsInt(), p.get(1).getAsInt(), p.get(2).getAsInt()));
                    }
                    for (var entry : data.getAsJsonArray("offers")) {
                        var trade = entry.getAsJsonObject();
                        var rule = trade.getAsJsonObject("stock");
                        var id = rule.get("item").getAsString();
                        var inputs = goods(rule.getAsJsonArray("materials"));
                        if (inputs.isEmpty()) stock.putIfAbsent(id, new Stock(id, rule.get("max").getAsInt(),
                                optional(rule,"initial"), optional(rule,"restockAmount"), optional(rule,"restockInterval")));
                        deals.add(new Deal(goods(trade.getAsJsonArray("cost")), goods(trade.getAsJsonArray("result")).getFirst(),
                                inputs, !"player".equals(trade.get("visibleTo").getAsString())));
                    }
                }
                // Some barter-only outputs have zero initial stock, no restock, and no buy order.
                // Source those finished goods from the declared shop containers, like other supplies.
                var acquired = new HashSet<String>();
                for (var deal : deals) for (var cost : deal.cost()) if (!cost.money()) acquired.add(cost.id());
                deals.replaceAll(deal -> {
                    var product = deal.result();
                    var rule = stock.get(product.id());
                    if (deal.price() > 0 || !deal.ingredients().isEmpty() || rule == null
                            || rule.initial() > 0 || rule.restock() > 0 || acquired.contains(product.id())) return deal;
                    return new Deal(deal.cost(), product, List.of(product), deal.servesFood());
                });
                plans.put(name, new Plan(name, hash, optional(data,"serviceRangeRings"),
                        List.copyOf(positions), List.copyOf(deals), Map.copyOf(stock)));
            }
        } catch (IOException | java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("Cannot read shop definitions", e);
        }
        return Map.copyOf(plans);
    }
}
