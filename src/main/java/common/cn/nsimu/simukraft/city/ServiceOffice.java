package common.cn.nsimu.simukraft.city;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;

/** A completed building, including its original, rotated storage positions. */
public final class ServiceOffice {
    public enum Kind { EXCHANGE, MARKET, DRILL, CLINIC, SHOP }
    public enum Side { SELL, BUY, SWAP, RESTOCK }
    public record Offer(UUID id, Side side, Identifier item, int amount, long cents, Identifier payment, int paymentAmount, int remaining) {
        public Offer withRemaining(int count) {
            return new Offer(id, side, item, amount, cents, payment, paymentAmount, count);
        }
        public boolean valid() {
            if (item == null || amount < 1 || amount > 64 || remaining < 1 || remaining > 9999) return false;
            return side == Side.SWAP ? payment != null && !payment.equals(item) && paymentAmount > 0
                    && paymentAmount <= 64 && cents == 0 : cents > 0 && cents <= 100_000_000_000L && payment == null;
        }
    }

    private final BlockPos box;
    private final Kind kind;
    private final List<BlockPos> containers;
    private final List<Offer> offers = new ArrayList<>();
    private final String facility;
    private final java.util.Map<String, Integer> stock = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, Long> restocked = new java.util.HashMap<>();
    private UUID worker;
    private int depth, lowest, progress;
    private boolean running;
    private long revision;
    private String status = "idle";

    public ServiceOffice(BlockPos box, Kind kind, List<BlockPos> containers) {
        this(box, kind, containers, "");
    }

    public ServiceOffice(BlockPos box, Kind kind, List<BlockPos> containers, String facility) {
        this.facility = facility;
        this.box = box.immutable();
        this.kind = kind;
        this.containers = containers.stream().map(BlockPos::immutable).distinct().toList();
        this.depth = this.lowest = box.getY();
    }

    public BlockPos box() { return box; }
    public String facility() { return facility; }
    public int stock(String item) { return stock.getOrDefault(item, 0); }
    public void adjust(String item, int delta) { stock.merge(item, delta, Integer::sum); }
    public void supply(String item, int initial, int max, int amount, long interval, long time) {
        if (!restocked.containsKey(item)) {
            stock.putIfAbsent(item, initial);
            restocked.put(item, time);
        }
        long last = restocked.get(item);
        if (time < last) restocked.put(item, time);
        if (amount <= 0 || interval <= 0 || time <= last) return;
        long cycles = (time - last) / interval;
        if (cycles > 0) {
            stock.put(item, (int) Math.min(max, stock(item) + Math.min(max, cycles) * amount));
            restocked.put(item, last + cycles * interval);
        }
    }

    public Kind kind() { return kind; }
    public List<BlockPos> containers() { return containers; }
    public List<Offer> offers() { return List.copyOf(offers); }
    public UUID worker() { return worker; }
    public long revision() { return revision; }
    public int depth() { return depth; }
    public int lowest() { return lowest; }
    public int progress() { return progress; }
    public boolean running() { return running; }
    public String status() { return status; }

    void assign(UUID citizen) {
        worker = citizen;
        stop("idle");
    }

    public boolean list(Offer offer) {
        if (kind != Kind.MARKET || offers.size() >= 64 || !offer.valid()
                || offers.stream().anyMatch(o -> o.id().equals(offer.id()))) return false;
        offers.add(offer);
        revision++;
        return true;
    }

    public void fill(Offer current, int times) {
        int index = offers.indexOf(current);
        if (index < 0 || times < 1 || times > current.remaining()) throw new IllegalArgumentException("Invalid order");
        if (current.remaining() == times) offers.remove(index);
        else offers.set(index, current.withRemaining(current.remaining() - times));
        revision++;
    }

    public boolean cancel(UUID id) {
        if (!offers.removeIf(o -> o.id().equals(id))) return false;
        revision++;
        return true;
    }

    public void depth(int y) {
        if (depth != y) progress = 0;
        depth = y;
        lowest = Math.min(lowest, y);
        revision++;
    }

    public void start() {
        if (kind != Kind.DRILL || worker == null) return;
        running = true;
        status = "working";
        revision++;
    }

    public void stop(String reason) {
        running = false;
        status = reason;
        revision++;
    }

    public void progress(int ticks) { progress = ticks; }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.store("Box", BlockPos.CODEC, box);
        tag.putString("Kind", kind.name());
        tag.store("Storage", BlockPos.CODEC.listOf(), containers);
        if (!facility.isEmpty()) tag.putString("Facility", facility);
        if (kind == Kind.SHOP) {
            var products = new ListTag();
            stock.forEach((key, amount) -> {
                var line = new CompoundTag();
                line.putString("Item", key);
                line.putInt("Stock", amount);
                line.putLong("Since", restocked.getOrDefault(key, 0L));
                products.add(line);
            });
            tag.put("Products", products);
        }
        if (worker != null) tag.store("Employee", UUIDUtil.CODEC, worker);
        if (kind == Kind.DRILL) {
            tag.putInt("Y", depth);
            tag.putInt("Lowest", lowest);
            tag.putInt("Progress", progress);
            tag.putBoolean("Running", running);
        }
        var listings = new ListTag();
        for (var offer : offers) {
            var row = new CompoundTag();
            row.store("Id", UUIDUtil.CODEC, offer.id());
            row.putString("Side", offer.side().name());
            row.putString("Item", offer.item().toString());
            row.putInt("Amount", offer.amount());
            row.putLong("Price", offer.cents());
            row.putInt("Remaining", offer.remaining());
            if (offer.payment() != null) {
                row.putString("Payment", offer.payment().toString());
                row.putInt("PaymentCount", offer.paymentAmount());
            }
            listings.add(row);
        }
        tag.put("Offers", listings);
        return tag;
    }

    static ServiceOffice read(CompoundTag tag) {
        var box = tag.read("Box", BlockPos.CODEC).orElse(null);
        if (box == null) return null;
        Kind kind;
        try { kind = Kind.valueOf(tag.getStringOr("Kind", "")); }
        catch (IllegalArgumentException invalid) { return null; }
        var office = new ServiceOffice(box, kind, tag.read("Storage", BlockPos.CODEC.listOf()).orElse(List.of()),
                tag.getStringOr("Facility", ""));
        for (var value : tag.getListOrEmpty("Products")) if (value instanceof CompoundTag product) {
            var key = product.getStringOr("Item", "");
            office.stock.put(key, Math.max(0, product.getIntOr("Stock", 0)));
            office.restocked.put(key, product.getLongOr("Since", 0));
        }
        office.worker = tag.read("Employee", UUIDUtil.CODEC).orElse(null);
        if (kind == Kind.DRILL) {
            office.depth = Math.min(box.getY(), tag.getIntOr("Y", box.getY()));
            office.lowest = Math.min(office.depth, tag.getIntOr("Lowest", office.depth));
            office.progress = Math.max(0, tag.getIntOr("Progress", 0));
            if (tag.getBooleanOr("Running", false)) office.start();
        }
        for (var value : tag.getListOrEmpty("Offers")) {
            if (!(value instanceof CompoundTag row)) continue;
            var id = row.read("Id", UUIDUtil.CODEC).orElse(null);
            if (id == null) continue;
            try {
                office.list(new Offer(id, Side.valueOf(row.getStringOr("Side", "")),
                        Identifier.tryParse(row.getStringOr("Item", "")), row.getIntOr("Amount", 0),
                        row.getLongOr("Price", 0), row.contains("Payment") ? Identifier.tryParse(row.getStringOr("Payment", "")) : null,
                        row.getIntOr("PaymentCount", 0), row.getIntOr("Remaining", 0)));
            } catch (IllegalArgumentException invalid) {
                // An unknown listing type cannot be traded on this version.
            }
        }
        return office;
    }
}
