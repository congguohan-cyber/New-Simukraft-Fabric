package common.cn.nsimu.simukraft.fabric;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.CityPermissionLevel;
import common.cn.nsimu.simukraft.city.ServiceOffice;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Camera focus is untrusted. All targeting and permission checks use the real player. */
final class CityRtsActions {
    private CityRtsActions() {}

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return Commands.literal("rts").then(Commands.argument("action", StringArgumentType.greedyString())
                .executes(ctx -> submit(ctx.getSource().getPlayerOrException(),StringArgumentType.getString(ctx,"action"))));
    }

    static int submit(ServerPlayer p, String input) {
        if (!p.isAlive() || p.isSpectator() || input.length()>240) return 0;
        String[] a = input.trim().split("\\s+");
        try {
            if (a.length==5 && a[0].equals("group")) {
                var ids = new java.util.LinkedHashSet<Integer>();
                for (String value : a[4].split(",")) ids.add(Integer.parseInt(value));
                if (ids.size()>32) return fail(p,"每次最多选择 32 人。");
                int moved = 0;
                for (int id : ids) {
                    if (p.level().getEntity(id) instanceof CitizenEntity member &&
                            citizen(p,new String[]{"citizen",member.getUUID().toString(),"move",a[1],a[2],a[3]})) moved++;
                }
                if (moved>0) {
                    p.sendOverlayMessage(Component.literal("已出发 "+moved+" / "+ids.size()));
                    return moved;
                }
                return fail(p,"无人可以前往，请检查领地、通路或作息。");
            }
            if (a.length>=3 && a[0].equals("citizen"))
                return citizen(p,a) ? 1 : fail(p,"无法执行市民指令，请检查职位、距离、通路和作息。");
            if (a.length>=5) {
                BlockPos pos = position(a,1);
                if (accessible(p,pos)) {
                    var level = p.level();
                    var ledger = CityLedger.get(level);
                    for (var city : ledger.citiesIn(level.dimension().identifier().toString())) {
                        if (!DistrictPanel.canBuild(level,city,p.getUUID(),pos)) continue;
                        if (a[0].equals("building") && a.length==5 && (a[4].equals("info") || a[4].equals("demolish"))) {
                            var site = city.buildings().stream().filter(s -> s.origin().equals(pos)).findFirst().orElse(null);
                            if (site == null) break;
                            var core = city.cityCorePos();
                            if (p.blockPosition().closerThan(core,16) && city.hasPermission(p.getUUID(),CityPermissionLevel.OFFICIAL))
                                return WorksPanel.submit(p, core.getX()+" "+core.getY()+" "+core.getZ()+
                                        (a[4].equals("demolish") ? " preview " : " inspect ")+site.id());
                            if (a[4].equals("demolish")) return fail(p,"拆迁前请城市官员回到核心 16 格内，再检查建筑并确认拆迁。");
                            p.sendSystemMessage(Component.literal(site.displayName()+" · "+pos.toShortString()+" · "+site.rotationDegrees()+"°"));
                            return 1;
                        }
                        if (a[0].equals("place") && a.length==5 && place(p,city,pos,Direction.valueOf(a[4].toUpperCase(Locale.ROOT)))) return 1;
                        if (a[0].equals("block") && a.length==8 && a[4].equals("move") && moveBlock(p,city,pos,position(a,5))) return 1;
                    }
                }
            }
        } catch (IllegalArgumentException invalid) {
            return fail(p,"指令坐标、方向或市民编号无效。");
        }
        return fail(p,"操作未执行。请检查职位、领地、距离和目标是否可用。");
    }

    private static int fail(ServerPlayer p, String reason) {
        p.sendOverlayMessage(Component.literal(reason));
        return 0;
    }

    private static BlockPos position(String[] a, int i) {
        return new BlockPos(Integer.parseInt(a[i]),Integer.parseInt(a[i+1]),Integer.parseInt(a[i+2]));
    }

    private static boolean accessible(ServerPlayer p, BlockPos pos) {
        var level = p.level();
        return p.blockPosition().closerThan(pos,192) && level.isInWorldBounds(pos)
                && level.getWorldBorder().isWithinBounds(pos) && level.hasChunkAt(pos);
    }

    private static boolean citizen(ServerPlayer p, String[] a) {
        var id = UUID.fromString(a[1]);
        var level = p.level();
        var ledger = CityLedger.get(level);
        var city = ledger.cityForCitizen(level.dimension().identifier().toString(),id);
        if (city == null || !city.hasPermission(p.getUUID(),CityPermissionLevel.OFFICIAL)
                || !(level.getEntity(id) instanceof CitizenEntity target) || !target.isAlive()
                || !accessible(p,target.blockPosition())) return false;
        if (a.length == 3 && a[2].equals("info")) return LifePanel.open(p,"info "+id)==1;
        if (a.length == 3 && a[2].equals("shop")) {
            for (var shop : city.offices()) {
                if (shop.kind()==ServiceOffice.Kind.SHOP && id.equals(shop.worker()) && OfficeService.resolve(p,shop.box())!=null) {
                    OfficePanel.open(p,shop.box());
                    return true;
                }
            }
            return false;
        }
        if (a.length!=6 || !a[2].equals("move") || !city.onDuty(id) || target.isSleeping() || CitizenRest.isRestTime(level)) return false;
        var dest = position(a,3);
        if (!accessible(p,dest) || !target.blockPosition().closerThan(dest,32)
                || !ledger.canConstructInOwnedChunk(city,dest.getX()>>4,dest.getZ()>>4)) return false;
        return target.walkTo(level,dest);
    }

    // No secondary placements, redirected clicks (scaffolding), or linked blocks across district borders.
    private static boolean simple(Block block) {
        return block.getClass() == Block.class || block.getClass() == RotatedPillarBlock.class;
    }

    private static boolean place(ServerPlayer p, CityData city, BlockPos pos, Direction face) {
        if (!p.mayBuild() || !p.mayInteract(p.level(),pos)
                || !(p.getMainHandItem().getItem() instanceof BlockItem item)
                || item.getClass() != BlockItem.class || !simple(item.getBlock())) return false;
        var hit = new BlockHitResult(Vec3.atCenterOf(pos).relative(face,0.5),face,pos,false);
        var context = new BlockPlaceContext(new UseOnContext(p,InteractionHand.MAIN_HAND,hit));
        var dest = context.getClickedPos();
        if (!accessible(p,dest) || !p.mayInteract(p.level(),dest) || !DistrictPanel.canBuild(p.level(),city,p.getUUID(),dest)
                || !p.mayUseItemAt(dest,face,p.getMainHandItem()) || !context.canPlace()) return false;
        if (!item.place(context).consumesAction()) return false;
        p.swing(InteractionHand.MAIN_HAND,true);
        return true;
    }

    private static boolean moveBlock(ServerPlayer p, CityData city, BlockPos from, BlockPos to) {
        var level = p.level();
        if (!p.mayBuild() || !accessible(p,to) || !from.closerThan(to,64)
                || !p.mayInteract(level,from) || !p.mayInteract(level,to)
                || !DistrictPanel.canBuild(level,city,p.getUUID(),to) || !level.isEmptyBlock(to)) return false;
        var state = level.getBlockState(from);
        // Restrict transfers to ordinary, single, solid cubes. No chests, linked parts or work sites.
        if (state.hasBlockEntity() || !simple(state.getBlock())
                || !state.isCollisionShapeFullBlock(level,from) || !state.getFluidState().isEmpty()
                || state.getDestroySpeed(level,from)<0 || !state.canSurvive(level,to)
                || !level.isUnobstructed(state,to,net.minecraft.world.phys.shapes.CollisionContext.empty())) return false;
        var reserved = BuildingCare.reserved(city,null);
        if (reserved==null || reserved.contains(from) || reserved.contains(to)) return false;
        if (!level.setBlock(from,Blocks.AIR.defaultBlockState(),Block.UPDATE_CLIENTS)) return false;
        if (!level.setBlock(to,state,Block.UPDATE_ALL)) {
            level.setBlock(from,state,Block.UPDATE_ALL);
            return false;
        }
        level.updateNeighborsAt(from,state.getBlock());
        return true;
    }
}
