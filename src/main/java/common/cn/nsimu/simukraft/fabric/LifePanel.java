package common.cn.nsimu.simukraft.fabric;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import common.cn.nsimu.simukraft.building.BuildingStructureService;
import common.cn.nsimu.simukraft.building.ConstructionMaterials;
import common.cn.nsimu.simukraft.city.*;
import java.util.*;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.dialog.*;
import net.minecraft.server.dialog.action.StaticAction;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

final class LifePanel {
    private static final String GUI = "gui.simukraft.life.";
    private static final List<String> GUIDE_PAGES = List.of("growth", "income", "found", "land",
            "build", "supply", "jobs", "factory", "logistics", "trouble", "chapter2",
            "chapter4", "chapter5", "chapter6", "chapter7");

    private LifePanel() {}

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return Commands.literal("life").then(Commands.argument("page",StringArgumentType.greedyString())
                .executes(ctx -> open(ctx.getSource().getPlayerOrException(),StringArgumentType.getString(ctx,"page"))));
    }

    private static Component text(String key, Object... args) { return Component.translatable(GUI + key,args); }
    private static ActionButton button(Component name, String command) {
        return new ActionButton(new CommonButtonData(name, 190), Optional.of(new StaticAction(
                new ClickEvent.RunCommand("/simukraft life " + command))));
    }

    static ActionButton rosterButton() { return button(text("roster"),"roster 0"); }

    static Component condition(CitizenLife person) {
        if (person.disease().isActive()) return text(person.disease().translationKey());
        if (person.pregnant()) return text("expecting");
        if (person.recovering()) return text("recovery");
        if (person.onLeave()) return text("resting");
        if (person.hunger() <= 5) return text("hungry");
        return text("well");
    }

    static Component wardStatus(Entity entity, CitizenLife person) {
        if (person.ward() == null) return text("wait_bed");
        if (entity == null) return text("ward_unloaded");
        return text(CitizenRoutine.inWard(entity, person) ? "in_ward" : "to_ward");
    }

    static void inspect(ServerPlayer player, UUID id) { open(player,"info "+id); }

    private static Component name(ServerPlayer player, CityData city, UUID id) {
        return id == null ? text("none") : !city.hasCitizen(id) ? text("gone")
                : BuildBoxNetwork.citizenName(player.level(),city,id);
    }

    static int open(ServerPlayer player, String input) {
        var parts = input.split(" ");
        if (parts.length < 2 || parts.length > 3) return 0;
        var ledger = CityLedger.get(player.level());
        if (parts[0].equals("guide")) {
            if (!LifeItems.holds(player, "guide_book")) return 0;
            int n = number(parts[1]);
            if (n < 0 || n > GUIDE_PAGES.size()) return 0;
            var actions = new ArrayList<ActionButton>();
            if (n == 0) {
                for (int i = 0; i < GUIDE_PAGES.size(); i++) {
                    actions.add(button(text("topic." + GUIDE_PAGES.get(i)), "guide " + (i + 1)));
                }
                show(player, text("guide"), List.of(new PlainMessage(text("intro"), 340)), actions);
            } else {
                String topic = GUIDE_PAGES.get(n - 1);
                if (n > 1) actions.add(button(text("prev"), "guide " + (n - 1)));
                actions.add(button(text("contents"), "guide 0"));
                if (n < GUIDE_PAGES.size()) actions.add(button(text("next"), "guide " + (n + 1)));
                show(player, text("topic." + topic), List.of(new PlainMessage(text(topic), 340)), actions);
            }
            return 1;
        }
        for (var city : ledger.citiesIn(player.level().dimension().identifier().toString())) {
            if (!city.hasPermission(player.getUUID(),CityPermissionLevel.OFFICIAL)) continue;
            boolean near = player.blockPosition().closerThan(city.cityCorePos(),16);
            if (parts[0].equals("info")) {
                UUID id;
                try { id = UUID.fromString(parts[1]); } catch (IllegalArgumentException e) { return 0; }
                if (!city.hasCitizen(id)) continue;
                var resident = player.level().getEntity(id);
                if (!near && (resident == null || player.distanceToSqr(resident) > 64)) continue;
                var person = city.life(id);
                var lines = new ArrayList<DialogBody>();
                lines.add(new PlainMessage(text("details",text(person.female()?"female":"male"),person.age(),condition(person),
                        person.hunger(), resident instanceof CitizenEntity citizen ? Math.round(citizen.getHealth()) : "—"),340));
                var home = city.homeOf(id);
                lines.add(new PlainMessage(CitizenOccupation.details(player.level(), city, id), 340));
                lines.add(new PlainMessage(text("beds",home == null ? "—" : home.toShortString(),
                        person.ward() == null ? "—" : person.ward().toShortString()),340));
                var children = Component.empty();
                for (var childId : city.people()) {
                    var child = city.life(childId);
                    if (id.equals(child.mother()) || id.equals(child.father()))
                        children.append(name(player,city,childId)).append("  ");
                }
                lines.add(new PlainMessage(text("family",name(player,city,person.partner()), name(player,city,person.mother()),
                        name(player,city,person.father()), children.getString().isEmpty() ? text("none") : children),340));
                if (person.nursery() != null) lines.add(new PlainMessage(text("nursery",person.nursery().toShortString()),320));
                if (person.needsCare() || person.ward() != null) {
                    lines.add(new PlainMessage(wardStatus(resident, person), 340));
                }
                if (person.disease().isActive()) lines.add(new PlainMessage(text("care",person.treatment()),320));
                show(player,name(player,city,id),lines,near ? List.of(rosterButton()) : List.of());
                return 1;
            }
            if (near && parts[0].equals("roster")) {
                var all = city.people();
                int page = number(parts[1]);
                if (page < 0 || page > Math.max(0,(all.size()-1)/8)) return 0;
                var actions = new ArrayList<ActionButton>();
                for (int i = page*8; i < Math.min(all.size(),page*8+8); i++) {
                    var id = all.get(i);
                    var person = city.life(id);
                    actions.add(button(text("entry",name(player,city,id),person.age(),condition(person)),"info "+id));
                }
                pages(actions,"roster ",page,(all.size()+7)/8);
                show(player,text("roster"),List.of(new PlainMessage(text("population",city.cityName(),all.size()),320)),actions);
                return 1;
            }
            if (parts[0].equals("manifest") && LifeItems.holds(player,"manifest")) return materials(player,city,parts);
        }
        return 0;
    }

    private static int number(String value) {
        try { return Integer.parseInt(value); } catch (NumberFormatException invalid) { return -1; }
    }

    private static int materials(ServerPlayer player, CityData city, String[] parts) {
        var actions = new ArrayList<ActionButton>();
        var lines = new ArrayList<DialogBody>();
        var jobs = city.constructionJobs().stream().filter(job -> job.site() != null).toList();
        int page = parts.length == 3 ? number(parts[2]) : 0;
        if (page < 0 || page > 10000) return 0;
        if (parts[1].equals("list")) {
            for (int i = page * 8; i < Math.min(jobs.size(),page*8+8); i++) {
                var job = jobs.get(i);
                actions.add(button(Component.literal(job.site().displayName()+"  "+job.entries()+"/"+job.site().totalBlocks()),
                        "manifest "+job.site().id()+" 0"));
            }
            if (jobs.isEmpty()) lines.add(new PlainMessage(text("no_projects"),320));
            pages(actions,"manifest list ",page,(jobs.size()+7)/8);
        } else {
            var job = jobs.stream().filter(j -> j.site().id().toString().equals(parts[1])).findFirst().orElse(null);
            if (job == null) return 0;
            var site = job.site();
            var structure = BuildingStructureService.loadStructure(site.category(),site.buildingFile()).orElse(null);
            if (structure == null || !structure.sha256().equals(site.structureHash())) return 0;
            var totals = new LinkedHashMap<String,Integer>();
            BuildingStructureService.resolvePlacedBlocks(structure,site.origin(),site.rotationDegrees()).stream()
                    .sorted(ConstructionWork.BUILD_ORDER).skip(job.entries()).forEach(block -> {
                        var items = ConstructionMaterials.acceptedItems(block.state());
                        if (items.isEmpty()) return;
                        var preferred = net.minecraft.core.registries.BuiltInRegistries.ITEM
                                .getKey(block.state().getBlock().asItem()).toString();
                        totals.merge(items.contains(preferred) ? preferred : Collections.min(items),1,Integer::sum);
                    });
            lines.add(new PlainMessage(text("remaining",site.displayName(),job.entries(),site.totalBlocks()),340));
            var body = Component.empty();
            totals.entrySet().stream().skip(page*10L).limit(10).forEach(entry -> {
                var stack = MarketService.stack(Identifier.parse(entry.getKey()));
                body.append(stack.isEmpty() ? Component.literal(entry.getKey()) : stack.getHoverName())
                        .append("  × "+entry.getValue()+"\n");
            });
            lines.add(new PlainMessage(body,330));
            pages(actions,"manifest "+site.id()+" ",page,(totals.size()+9)/10);
            actions.add(button(text("back"),"manifest list"));
        }
        show(player,text("manifest"),lines,actions);
        return 1;
    }

    private static void pages(List<ActionButton> actions, String prefix, int page, int pages) {
        if (page > 0) actions.add(button(text("prev"),prefix+(page-1)));
        if (page+1 < pages) actions.add(button(text("next"),prefix+(page+1)));
    }

    private static void show(ServerPlayer player, Component title, List<DialogBody> lines, List<ActionButton> actions) {
        var panel = new CommonDialogData(title, Optional.empty(),true,false,DialogAction.CLOSE,lines,List.of());
        Dialog dialog = actions.isEmpty() ? new NoticeDialog(panel,NoticeDialog.DEFAULT_ACTION)
                : new MultiActionDialog(panel,actions,Optional.of(NoticeDialog.DEFAULT_ACTION),actions.size()>3 ? 2 : 1);
        player.openDialog(Holder.direct(dialog));
    }
}
