package common.cn.nsimu.simukraft.city;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

/** A server box owns the routes. Client boxes expose only designated containers. */
public final class LogisticsNode {
    public record Route(BlockPos target, boolean outbound, String filter, int reserve, int limit, boolean enabled) {
        public Route toggle() { return new Route(target, outbound, filter, reserve, limit, !enabled); }
    }

    private final BlockPos box;
    private final boolean warehouse;
    private final LinkedHashSet<BlockPos> containers = new LinkedHashSet<>();
    private final List<Route> routes = new ArrayList<>();
    private UUID worker;
    private long revision;

    public LogisticsNode(BlockPos box, boolean warehouse) {
        this.box = box.immutable();
        this.warehouse = warehouse;
    }

    public BlockPos box() { return box; }
    public boolean warehouse() { return warehouse; }
    public List<BlockPos> containers() { return List.copyOf(containers); }
    public List<Route> routes() { return List.copyOf(routes); }
    public UUID worker() { return worker; }
    public long revision() { return revision; }
    void assign(UUID id) { worker = id; revision++; }

    public boolean bind(Collection<BlockPos> positions) {
        var merged = new LinkedHashSet<>(containers);
        for (var point : positions) if (!point.equals(box)) merged.add(point.immutable());
        if (merged.size() > (warehouse ? 64 : 32) || merged.size() == containers.size()) return false;
        containers.addAll(merged);
        revision++;
        return true;
    }

    public boolean unbind(BlockPos point) {
        if (!containers.remove(point)) return false;
        revision++;
        return true;
    }

    public boolean add(Route route) {
        if (!warehouse || box.equals(route.target()) || route.filter().isBlank()
                || route.reserve() < 0 || route.limit() < 0 || routes.size() >= 64) return false;
        if (routes.stream().anyMatch(r -> r.target().equals(route.target()) && r.outbound() == route.outbound()
                && r.filter().equals(route.filter()))) return false;
        routes.add(route);
        revision++;
        return true;
    }

    public boolean edit(int index, boolean remove) {
        if (index < 0 || index >= routes.size()) return false;
        if (remove) routes.remove(index);
        else routes.set(index, routes.get(index).toggle());
        revision++;
        return true;
    }

    void disconnect(BlockPos target) {
        if (routes.removeIf(route -> target.equals(route.target()))) revision++;
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.store("Box", BlockPos.CODEC, box);
        tag.putBoolean("Warehouse", warehouse);
        if (worker != null) tag.store("Worker", UUIDUtil.CODEC, worker);
        tag.store("Containers", BlockPos.CODEC.listOf(), containers());
        var entries = new ListTag();
        for (var route : routes) {
            var row = new CompoundTag();
            row.store("Target", BlockPos.CODEC, route.target());
            row.putBoolean("Send", route.outbound());
            row.putString("Filter", route.filter());
            row.putInt("Reserve", route.reserve());
            row.putInt("Limit", route.limit());
            row.putBoolean("Enabled", route.enabled());
            entries.add(row);
        }
        tag.put("Routes", entries);
        return tag;
    }

    static LogisticsNode read(CompoundTag tag) {
        var box = tag.read("Box", BlockPos.CODEC).orElse(null);
        if (box == null) return null;
        var node = new LogisticsNode(box, tag.getBooleanOr("Warehouse", false));
        node.bind(tag.read("Containers", BlockPos.CODEC.listOf()).orElse(List.of()));
        if (node.warehouse) {
            node.worker = tag.read("Worker", UUIDUtil.CODEC).orElse(null);
            for (var child : tag.getListOrEmpty("Routes")) {
                if (!(child instanceof CompoundTag row)) continue;
                var target = row.read("Target", BlockPos.CODEC).orElse(null);
                if (target != null) node.add(new Route(target, row.getBooleanOr("Send", false), row.getStringOr("Filter", ""),
                        row.getIntOr("Reserve", 0), row.getIntOr("Limit", 0), row.getBooleanOr("Enabled", false)));
            }
        }
        return node;
    }
}
