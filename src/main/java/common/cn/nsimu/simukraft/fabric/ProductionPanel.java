package common.cn.nsimu.simukraft.fabric;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import common.cn.nsimu.simukraft.advancement.CityStory;
import common.cn.nsimu.simukraft.building.BuildingStructureService;
import common.cn.nsimu.simukraft.building.BuildingTransform;
import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.CityPermissionLevel;
import common.cn.nsimu.simukraft.city.ProductionSite;
import common.cn.nsimu.simukraft.farmland.FarmCrop;
import java.util.ArrayList;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.dialog.ActionButton;
import net.minecraft.server.dialog.CommonButtonData;
import net.minecraft.server.dialog.CommonDialogData;
import net.minecraft.server.dialog.DialogAction;
import net.minecraft.server.dialog.Input;
import net.minecraft.server.dialog.MultiActionDialog;
import net.minecraft.server.dialog.NoticeDialog;
import net.minecraft.server.dialog.action.StaticAction;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.dialog.input.TextInput;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

final class ProductionPanel {
    private static final String GUI = "gui.simukraft.production.";
    private static final Map<ServerPlayer, Session> SESSIONS = new WeakHashMap<>();
    private record Session(String token, CityData city, ProductionSite site, long revision) {}

    private ProductionPanel() {}

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return Commands.literal("production").then(Commands.argument("entry", StringArgumentType.greedyString())
                .executes(ctx -> submit(ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "entry"))));
    }

    static CityData resolve(ServerPlayer player, BlockPos pos) {
        var level = player.level();
        if (!player.blockPosition().closerThan(pos, 16.0) || !level.hasChunkAt(pos)) return null;
        var ledger = CityLedger.get(level);
        var state = level.getBlockState(pos);
        boolean farm = ServiceBoxBlock.isFarm(state);
        if (!farm && !ServiceBoxBlock.isIndustry(state)) return null;
        for (var city : ledger.citiesIn(level.dimension().identifier().toString())) {
            if (!ProductionWork.accessible(level, city, pos)
                    || !city.hasPermission(player.getUUID(), CityPermissionLevel.OFFICIAL)) continue;
            if (farm && city.production(pos) == null) {
                city.registerProduction(new ProductionSite(pos, pos, 0, "", FarmCrop.WHEAT.id()));
                ledger.setDirty();
            }
            if (!farm && city.production(pos) == null && bindHut(city, pos)) ledger.setDirty();
            var site = city.production(pos);
            if (site != null && site.farm() == farm && (farm || IndustryCatalog.find(site.structure()) != null)) return city;
        }
        return null;
    }

    // Earlier builds recorded the completed hut but had no recipe to register. A loose box never creates a hut.
    static boolean bindHut(CityData city, BlockPos pos) {
        for (var site : city.buildings()) {
            if (!site.category().equals("industry") || !site.structureFile().equals("lumberjacks_house.nbt")) continue;
            String key = IndustryCatalog.key(site.structureFile(), site.structureHash());
            var plan = IndustryCatalog.find(key);
            if (plan == null) continue;
            var local = BuildingTransform.inverseRotatePosition(pos.subtract(site.origin()), site.rotationDegrees());
            var structure = BuildingStructureService.loadStructure(site.category(), site.buildingFile()).orElse(null);
            if (structure == null || !site.structureHash().equals(structure.sha256()) ||
                    structure.blocks().stream().noneMatch(b -> local.equals(b.relativePos()) && ServiceBoxBlock.isIndustry(b.state())))
                continue;
            return city.registerProduction(new ProductionSite(pos, site.origin(), site.rotationDegrees(),
                    key, plan.recipes().getFirst().id()));
        }
        return false;
    }

    static void open(ServerPlayer player, BlockPos pos) {
        SESSIONS.remove(player);
        var city = resolve(player, pos);
        if (city == null) player.sendOverlayMessage(Component.translatable(GUI + "unavailable"));
        else display(player, city, city.production(pos), "main", false);
    }

    static int submit(ServerPlayer player, String entry) {
        var args = entry.split(" ", 3);
        var session = SESSIONS.get(player);
        if (session == null || args.length < 2 || !session.token().equals(args[0])) return 0;
        SESSIONS.remove(player);
        var site = session.site();
        var city = resolve(player, site.box());
        if (city == null || city != session.city() || city.production(site.box()) != site) return 0;
        if (site.revision() != session.revision()) {
            display(player, city, site, "main", true);
            return 0;
        }
        String value = args.length == 3 ? args[2] : "";
        boolean success;
        switch (args[1]) {
            case "main", "choose", "list" -> {
                display(player, city, site, args[1], false);
                return 1;
            }
            case "hire" -> {
                UUID id;
                try { id = UUID.fromString(value); }
                catch (IllegalArgumentException invalid) { return 0; }
                success = city.changeProducer(site, id);
                if (success) CityStory.HIRED.grant(player);
            }
            case "fire" -> success = city.changeProducer(site, null);
            case "area" -> success = FieldWork.configure(player.level(), city, site, value);
            case "recipe" -> success = (site.farm() ? FarmCrop.fromId(value) != null
                    : IndustryCatalog.find(site.structure()).recipe(value) != null) && site.select(value);
            case "start", "stop" -> success = site.setRunning(args[1].equals("start"));
            default -> { return 0; }
        }
        if (success) CityLedger.get(player.level()).setDirty();
        display(player, city, site, "main", !success);
        return success ? 1 : 0;
    }

    private static void display(ServerPlayer player, CityData city, ProductionSite site, String page, boolean failed) {
        var session = new Session(UUID.randomUUID().toString(), city, site, site.revision());
        SESSIONS.put(player, session);
        String prefix = "/simukraft production " + session.token() + " ";
        var lines = new ArrayList<DialogBody>();
        var inputs = new ArrayList<Input>();
        var actions = new ArrayList<ActionButton>();
        var plan = IndustryCatalog.find(site.structure());
        if (page.equals("choose")) {
            var candidates = BuildBoxNetwork.candidates(player.level(), city);
            if (candidates.isEmpty()) lines.add(line("no_candidates"));
            for (var candidate : candidates) actions.add(button(candidate.label(), prefix + "hire " + candidate.worker()));
            actions.add(button("back", prefix + "main"));
        } else if (page.equals("list")) {
            if (site.farm()) {
                for (var crop : FarmCrop.values())
                    actions.add(button(Component.translatable(crop.translationKey()), prefix + "recipe " + crop.id()));
            } else {
                for (var recipe : plan.recipes()) actions.add(button(name(plan, recipe), prefix + "recipe " + recipe.id()));
            }
            actions.add(button("back", prefix + "main"));
        } else {
            if (failed) lines.add(line("failed"));
            var worker = site.worker() == null ? Component.translatable(GUI + "vacant")
                    : BuildBoxNetwork.citizenName(player.level(), city, site.worker());
            lines.add(line("status", city.cityName(), worker, Component.translatable(GUI + site.status())));
            lines.add(new PlainMessage(CitizenOccupation.title(CitizenOccupation.productionRole(site)), 300));
            if (site.farm()) {
                var crop = FarmCrop.fromId(site.recipe());
                var min = site.min() == null ? site.box().offset(-2, 0, 1) : site.min();
                var max = site.max() == null ? site.box().offset(2, 0, 4) : site.max();
                String coords = min.getX() + " " + min.getZ() + " " + max.getX() + " " + max.getZ();
                lines.add(line("crop", crop == null ? "?" : Component.translatable(crop.translationKey()),
                        site.min() == null ? Component.translatable(GUI + "unset") : coords));
                lines.add(line("hint"));
                if (!site.running()) {
                    inputs.add(new Input("plot", new TextInput(220, Component.translatable(GUI + "plot"), true, coords, 48, Optional.empty())));
                    actions.add(CityTerritoryPanel.button(GUI + "area", CityTerritoryPanel.template(prefix + "area $(plot)")));
                }
            } else {
                var recipe = plan.recipe(site.recipe());
                if (recipe != null) {
                    lines.add(line("current", name(plan, recipe), site.progress(), recipe.duration()));
                    if (recipe.operation() == IndustryCatalog.Operation.CHEESE) lines.add(line("cheese_help"));
                    if (recipe.operation() == IndustryCatalog.Operation.CLAY) lines.add(line("clay_help"));
                    if (recipe.operation() == IndustryCatalog.Operation.LOGGING) lines.add(line("logging_help"));
                    var materials = Component.empty();
                    if (recipe.operation() != IndustryCatalog.Operation.LOGGING) {
                        for (var input : recipe.materials()) {
                            var stack = input.item() == net.minecraft.world.item.Items.POTION
                                    ? ClayWork.water() : new ItemStack(input.item());
                            materials.append(stack.getHoverName()).append(" × " + input.amount() + "  ");
                        }
                        if (!recipe.materials().isEmpty()) lines.add(line("materials", materials));
                    }
                    lines.add(line("locations", IndustryCatalog.placed(site, plan.inputs().getFirst()).toShortString(),
                            IndustryCatalog.placed(site, plan.outputs().getFirst()).toShortString()));
                }
            }
            if (!site.running()) actions.add(button("list", prefix + "list"));
            if (site.worker() == null) actions.add(button("hire", prefix + "choose"));
            else {
                if (!site.farm() || site.min() != null) {
                    var toggle = site.running() ? "stop" : "start";
                    actions.add(button(toggle, prefix + toggle));
                }
                actions.add(button("fire", prefix + "fire"));
            }
            actions.add(button("refresh", prefix + "main"));
        }
        String title = page.equals("main") ? (site.farm() ? "farm" : "factory") : page;
        var panel = new CommonDialogData(Component.translatable(GUI + title), Optional.empty(), true, false,
                DialogAction.CLOSE, lines, inputs);
        player.openDialog(Holder.direct(new MultiActionDialog(panel, actions, Optional.of(NoticeDialog.DEFAULT_ACTION), 2)));
    }

    private static Component name(IndustryCatalog.Plan plan, IndustryCatalog.Recipe recipe) {
        return Component.translatable(GUI + plan.name() + "." + recipe.id());
    }

    private static PlainMessage line(String key, Object... args) {
        return new PlainMessage(Component.translatable(GUI + key, args), 300);
    }

    private static ActionButton button(String key, String command) {
        return button(Component.translatable(GUI + key), command);
    }

    private static ActionButton button(Component label, String command) {
        return new ActionButton(new CommonButtonData(label, 150), Optional.of(new StaticAction(new ClickEvent.RunCommand(command))));
    }
}
