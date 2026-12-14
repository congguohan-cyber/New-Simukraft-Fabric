package common.cn.nsimu.simukraft.city;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import net.minecraft.core.BlockPos;

/** The paid work list is frozen at confirmation. Later additions to the area are never new targets. */
public record PlanningOrder(Mode mode, List<Cell> cells, int cursor, int completed, State state) {
    public static final int LIMIT = 8192;
    public enum Mode {
        REMOVE(2), FILL(2), REPLACE(4);
        public final int cents;
        Mode(int cents) { this.cents = cents; }
    }
    public enum State { QUEUED, WORKING, MATERIALS, BLOCKED, RESTING, COMPLETE }
    public record Cell(BlockPos pos, String from, String to) {
        static final Codec<Cell> CODEC = RecordCodecBuilder.create(i -> i.group(
                BlockPos.CODEC.fieldOf("Pos").forGetter(Cell::pos),
                Codec.STRING.fieldOf("From").forGetter(Cell::from),
                Codec.STRING.fieldOf("To").forGetter(Cell::to)).apply(i, Cell::new));
    }

    public static final Codec<PlanningOrder> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.xmap(Mode::valueOf, Mode::name).fieldOf("Mode").forGetter(PlanningOrder::mode),
            Cell.CODEC.listOf(1,LIMIT).fieldOf("Cells").forGetter(PlanningOrder::cells),
            Codec.intRange(0,LIMIT).fieldOf("Cursor").forGetter(PlanningOrder::cursor),
            Codec.intRange(0,LIMIT).fieldOf("Completed").forGetter(PlanningOrder::completed),
            Codec.STRING.xmap(State::valueOf, State::name).fieldOf("State").forGetter(PlanningOrder::state))
            .apply(i, PlanningOrder::new));

    public PlanningOrder {
        cells = List.copyOf(cells);
        if (cells.isEmpty() || cells.size() > LIMIT || completed < 0 || completed > cursor || cursor > cells.size())
            throw new IllegalArgumentException("Invalid planning progress");
        if (cursor == cells.size()) state = State.COMPLETE;
    }

    public static boolean inRange(BlockPos box, BlockPos point) {
        return Math.abs((long) point.getX() - box.getX()) <= 96 && Math.abs((long) point.getZ() - box.getZ()) <= 96
                && Math.abs((long) point.getY() - box.getY()) <= 64;
    }

    public static boolean validSelection(BlockPos box, BlockPos a, BlockPos b) {
        return inRange(box, a) && inRange(box, b) && (Math.abs(a.getX()-b.getX())+1)
                * (Math.abs(a.getY()-b.getY())+1) * (Math.abs(a.getZ()-b.getZ())+1) <= LIMIT;
    }

    public int charge() { return mode.cents * cells.size(); }
    public boolean active() { return cursor < cells.size(); }
    public PlanningOrder pause(State next) {
        return state == next ? this : new PlanningOrder(mode, cells, cursor, completed, next);
    }
    public PlanningOrder advance(boolean changed) {
        return new PlanningOrder(mode, cells, cursor + 1, completed + (changed ? 1 : 0), State.WORKING);
    }
}
