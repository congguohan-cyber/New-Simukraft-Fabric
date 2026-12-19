package common.cn.nsimu.simukraft.fabric;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathfindingContext;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.AABB;

/** Prefer an open lane, but keep a busy doorway usable when it is the only route. */
final class CitizenNavigation extends GroundPathNavigation {
    CitizenNavigation(CitizenEntity citizen, Level level) {
        super(citizen, level);
    }

    @Override
    protected PathFinder createPathFinder(int maxVisited) {
        nodeEvaluator = new CrowdEvaluator();
        return new PathFinder(nodeEvaluator, maxVisited);
    }

    @Override
    public void tick() {
        super.tick();
        // Stagger checks for citizens that entered the route after it was planned.
        if (isDone() || (mob.tickCount + mob.getId()) % 20 != 0) return;
        var next = getPath().getNextNodePos();
        if (!level.getEntitiesOfClass(CitizenEntity.class, new AABB(next),
                other -> other != mob && other.isAlive() && !other.isSleeping()).isEmpty()) {
            recomputePath();
        }
    }

    private static final class CrowdEvaluator extends WalkNodeEvaluator {
        private final LongOpenHashSet busy = new LongOpenHashSet();

        @Override
        public void prepare(PathNavigationRegion region, Mob walker) {
            super.prepare(region, walker);
            // One local query per search, never an entity scan for every visited node.
            busy.clear();
            for (var other : walker.level().getEntitiesOfClass(CitizenEntity.class,
                    walker.getBoundingBox().inflate(12, 3, 12),
                    candidate -> candidate != walker && candidate.isAlive() && !candidate.isSleeping())) {
                busy.add(other.blockPosition().asLong());
            }
        }

        @Override
        public PathType getPathTypeOfMob(PathfindingContext context, int x, int y, int z, Mob walker) {
            PathType type = super.getPathTypeOfMob(context, x, y, z, walker);
            // A wall or fence can raise the floor half a block into an apparently
            // two-block gap. Check actual headroom before routing under low eaves.
            if (type != PathType.WALKABLE || context.getBlockState(new BlockPos(x, y + 2, z)).isAir()) return type;
            double floor = getFloorLevel(context.level(), new BlockPos(x, y, z));
            if (floor <= y) return type;
            AABB body = walker.getDimensions(walker.getPose()).makeBoundingBox(x + 0.5, floor, z + 0.5);
            return context.level().noBlockCollision(walker, body) ? type : PathType.BLOCKED;
        }

        @Override
        public int getNeighbors(Node[] result, Node node) {
            int count = super.getNeighbors(result, node);
            if (!busy.isEmpty()) {
                for (int i = 0; i < count; i++) {
                    Node step = result[i];
                    if (busy.contains(BlockPos.asLong(step.x, step.y, step.z))) {
                        step.costMalus = Math.max(step.costMalus, 6.0F);
                    }
                }
            }
            return count;
        }
    }
}
