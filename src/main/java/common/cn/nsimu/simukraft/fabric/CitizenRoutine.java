package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.advancement.CityStory;
import common.cn.nsimu.simukraft.city.*;
import common.cn.nsimu.simukraft.city.ServiceOffice.Kind;
import common.cn.nsimu.simukraft.medical.DiseaseType;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

final class CitizenRoutine {
    private CitizenRoutine() {}

    static void tick(ServerLevel level) {
        if (level.getGameTime() % 20 != 0 || level.players().isEmpty()) return;
        var ledger = CityLedger.get(level);
        for (var city : ledger.citiesIn(level.dimension().identifier().toString())) {
            if (!level.hasChunkAt(city.cityCorePos())) continue;
            ShopTrade.tax(level, city);
            update(level, city, level.getOverworldClockTime(), level.getRandom());
        }
    }

    static void update(ServerLevel level, CityData city, long time, RandomSource random) {
        long day = Math.floorDiv(time, 24000L);
        var active = new LinkedHashMap<CitizenLife, CitizenEntity>();
        var daily = new ArrayList<CitizenLife>();
        var clinics = new ArrayList<ServiceOffice>();
        var doctors = new HashSet<UUID>();
        for (var site : city.offices()) {
            if (site.kind() == Kind.CLINIC && site.worker() != null) {
                clinics.add(site);
                doctors.add(site.worker());
            }
        }
        for (var id : city.people()) {
            if (!(level.getEntity(id) instanceof CitizenEntity entity) || !entity.isAlive()) continue;
            var life = city.life(id);
            active.put(life, entity);
            life.health(entity.getHealth(), entity.getMaxHealth());
            life.metabolize(level.getGameTime());
            if (life.nextDay(day)) daily.add(life);
            var scale = entity.getAttribute(Attributes.SCALE);
            if (scale != null) {
                // 官方渲染缩放：成人 0.9375；儿童按 1~17 岁从 0.45 线性过渡到 0.9375。
                double size = life.child()
                        ? 0.45 + Math.clamp((life.age() - 1) / 16.0, 0.0, 1.0) * (0.9375 - 0.45)
                        : 0.9375;
                if (scale.getBaseValue() != size) scale.setBaseValue(size);
            }
        }
        if (active.isEmpty()) return;
        long availableAdults = active.keySet().stream().filter(p -> !p.child() && !p.onLeave()).count();
        for (var person : daily) {
            if (person.susceptible(availableAdults) && random.nextDouble() < (doctors.contains(person.id()) ? 0.009 : 0.02)) {
                if (!person.child() && !person.onLeave()) availableAdults--;
                person.sicken(random.nextBoolean() ? DiseaseType.COLD : DiseaseType.FLU);
                var sickEntity = active.get(person);
                if (sickEntity != null && person.disease().isActive())
                    CitizenVoice.play(level, sickEntity, person, CitizenVoice.Cue.SICK);
            }
        }
        clinics.removeIf(site -> !operating(level, city, site));
        if (!daily.isEmpty()) families(level, city, day, daily, active.keySet(), clinics, random);
        var occupied = new HashSet<BlockPos>();
        for (var id : city.people()) {
            var person = city.life(id);
            BlockPos bed = person.ward();
            if (bed == null) continue;
            if (!active.containsKey(person)) person.care(time, false);
            if (!usable(level, city, bed) || clinics.stream().noneMatch(c -> c.containers().contains(bed))
                    || !occupied.add(bed)) person.admit(null);
        }
        for (var entry : active.entrySet()) {
            var person = entry.getKey();
            var entity = entry.getValue();
            if (person.due(day)) deliver(level, city, person, day);
            if (person.ward() == null && person.needsCare()) {
                for (var clinic : clinics) {
                    if (!person.disease().isActive() && entity.getHealth() > 8
                            && !covers(city.homeOf(person.id()), clinic)) continue;
                    var bed = clinic.containers().stream().filter(b -> !occupied.contains(b) && freeBed(level,city,b)).findFirst().orElse(null);
                    if (bed == null) continue;
                    occupied.add(bed);
                    person.admit(bed);
                    break;
                }
            }
            if (person.ward() != null) {
                boolean resting = entity.getSleepingPos().filter(person.ward()::equals).isPresent();
                int healing = person.care(time, resting);
                if (healing > 0) entity.heal(healing);
                person.health(entity.getHealth(), entity.getMaxHealth());
                if (!person.needsCare() && entity.getHealth() >= entity.getMaxHealth() - 0.05) {
                    occupied.remove(person.ward());
                    person.admit(null);
                    entity.releaseBed(level);
                }
            }
        }
        CityLedger.get(level).setDirty();
    }

    static boolean usable(ServerLevel level, CityData city, BlockPos bed) {
        return ProductionWork.accessible(level, city, bed)
                && ResidentialHousing.bedAvailability(level, bed, true) == ResidentialHousing.BedAvailability.VALID;
    }

    static boolean freeBed(ServerLevel level, CityData city, BlockPos bed) {
        return usable(level, city, bed) && !level.getBlockState(bed).getValue(BlockStateProperties.OCCUPIED);
    }

    static boolean operating(ServerLevel level, CityData city, ServiceOffice site) {
        return city.onDuty(site.worker()) && OfficeService.present(level, city, site) && ShopCatalog.plan(site) != null
                && site.containers().stream().anyMatch(b -> usable(level, city, b));
    }

    static boolean covers(BlockPos home, ServiceOffice clinic) {
        if (home == null) return false;
        var p = clinic.box();
        int dx = Math.abs((home.getX() >> 4) - (p.getX() >> 4));
        int dz = Math.abs((home.getZ() >> 4) - (p.getZ() >> 4));
        return Math.max(dx,dz) < ShopCatalog.plan(clinic).rings();
    }

    private static void families(ServerLevel level, CityData city, long day, List<CitizenLife> daily,
                                 Set<CitizenLife> active, List<ServiceOffice> clinics, RandomSource random) {
        for (var man : daily) {
            if (man.child() || man.female() || man.partner() != null || random.nextDouble() >= 0.05) continue;
            var candidates = active.stream().filter(p -> p.female() && !p.child() && p.partner() == null
                    && !p.pregnant() && !p.closeKin(man)).toList();
            if (!candidates.isEmpty()) man.marry(candidates.get(random.nextInt(candidates.size())));
        }
        for (var person : daily) {
            if (!person.female() || person.partner() == null) continue;
            var partner = city.life(person.partner());
            if (partner == null || !active.contains(partner)) continue;
            moveTogether(level, city, person, partner);
            var home = city.homeOf(person.id());
            var group = city.household(home);
            var other = city.homeOf(partner.id());
            if (home == null || other == null || !group.contains(other) || person.onLeave()
                    || livesWithParents(city, person) || livesWithParents(city, partner)
                    || clinics.stream().noneMatch(c -> covers(home, c))) continue;
            BlockPos spare = spare(level, city, group);
            if (spare != null && random.nextDouble() < 0.10 && person.expect(day, spare)) {
                var mother = level.getEntity(person.id());
                if (mother instanceof CitizenEntity entity)
                    CitizenVoice.play(level, entity, person, CitizenVoice.Cue.PREGNANT);
            }
        }
    }

    private static BlockPos spare(ServerLevel level, CityData city, List<BlockPos> beds) {
        var used = city.occupiedBeds();
        for (var id : city.people()) {
            var reserved = city.life(id).nursery();
            if (reserved != null) used.add(reserved);
        }
        return beds.stream().filter(b -> !used.contains(b) && ResidentialHousing.validBed(level,b)).findFirst().orElse(null);
    }

    private static boolean livesWithParents(CityData city, CitizenLife p) {
        var unit = city.household(city.homeOf(p.id()));
        for (var id : city.people()) if ((id.equals(p.mother()) || id.equals(p.father()))
                && city.homeOf(id) != null && unit.contains(city.homeOf(id))) return true;
        return false;
    }

    static void moveTogether(ServerLevel level, CityData city, CitizenLife a, CitizenLife b) {
        if (!b.id().equals(a.partner()) || !a.id().equals(b.partner())) return;
        var home = city.homeOf(a.id());
        var other = city.homeOf(b.id());
        if (home != null && other != null && city.household(home).contains(other)) return;
        for (var owner : List.of(a,b)) {
            if (livesWithParents(city, owner)) continue;
            var target = spare(level, city, city.household(city.homeOf(owner.id())));
            if (target != null && city.moveIn(owner.partner(), target)) return;
        }
        var used = city.occupiedBeds();
        for (var house : city.residences()) for (var unit : house.households()) {
            if (unit.beds().stream().anyMatch(used::contains)) continue;
            var beds = unit.beds().stream().filter(bed -> ResidentialHousing.validBed(level,bed)).toList();
            if (beds.size() >= 2 && city.moveIn(a.id(),beds.get(0))) {
                city.moveIn(b.id(),beds.get(1));
                return;
            }
        }
    }

    private static void deliver(ServerLevel level, CityData city, CitizenLife parent, long day) {
        var beds = city.household(city.homeOf(parent.id()));
        BlockPos bed = parent.nursery();
        if (bed == null || !beds.contains(bed) || city.occupiedBeds().contains(bed) || !ResidentialHousing.validBed(level,bed))
            bed = spare(level, city, beds);
        if (bed == null) return;
        var child = CitizenRecruitment.spawn(level, bed, "entity.simukraft.resident");
        if (child == null) return;
        if (!city.newborn(child.getUUID(), parent.id(), bed, day)) { child.discard(); return; }
        var childLife = city.life(child.getUUID());
        if (childLife != null) child.display(childLife);
        var mother = level.getEntity(parent.id());
        CitizenVoice.play(level, mother instanceof CitizenEntity entity ? entity : child, parent, CitizenVoice.Cue.BIRTH);
        child.getAttribute(Attributes.SCALE).setBaseValue(0.45);
        CityStory.CHILD.grantToMembers(level,city);
    }

    static boolean occupied(ServerLevel level, CitizenEntity entity) {
        var city = CityLedger.get(level).cityForCitizen(level.dimension().identifier().toString(),entity.getUUID());
        if (city == null) return false;
        var person = city.life(entity.getUUID());
        if (person.onLeave()) return true;
        if (entity.isSleeping() || CitizenRest.isRestTime(level)) return false;
        if (person.hunger() <= 5 && shopForFood(level, city, entity, person)) return true;
        return false;
    }

    private record Meal(ServiceOffice shop, ShopCatalog.Deal deal, double score) {}

    static boolean shopForFood(ServerLevel level, CityData city, CitizenEntity buyer, CitizenLife person) {
        Meal best = null;
        for (var site : city.offices()) {
            if (site.kind() != Kind.SHOP || !city.onDuty(site.worker()) || !OfficeService.present(level, city, site)) continue;
            double distance = buyer.distanceToSqr(Vec3.atCenterOf(site.box()));
            var plan = ShopCatalog.plan(site);
            if (plan == null || distance > 256 * 256) continue;
            ShopCatalog.restock(site,level.getGameTime());
            for (var deal : plan.deals()) {
                int food = ShopTrade.nutrition(deal);
                if (food == 0 || ShopTrade.available(level, city, site, deal) == 0) continue;
                double score = deal.price() / (100.0 * food) + Math.sqrt(distance) * 0.01;
                if (best == null || score < best.score()) best = new Meal(site,deal,score);
            }
        }
        if (best == null) return false;
        var pos = best.shop().box();
        if (buyer.distanceToSqr(Vec3.atCenterOf(pos)) > 16) {
            var nav = buyer.getNavigation();
            if (!nav.isDone()) return true;
            var path = nav.createPath(pos, 2);
            return path != null && path.canReach() && nav.moveTo(path, 1);
        }
        if (!ShopTrade.trade(level,city,best.shop(),best.deal(),null,1).equals("ok")) return false;
        person.eat(ShopTrade.nutrition(best.deal()));
        buyer.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
        var kind = CitizenVoice.mealKind(best.deal().result().stack());
        if (kind == CitizenVoice.MealKind.BURGER) CitizenVoice.play(level, buyer, person, CitizenVoice.Cue.EAT_BURGER);
        else if (kind == CitizenVoice.MealKind.BAKERY) CitizenVoice.play(level, buyer, person, CitizenVoice.Cue.EAT_BAKERY);
        if (person.hunger() >= 20) CitizenVoice.play(level, buyer, person, CitizenVoice.Cue.FULL);
        return true;
    }
}
