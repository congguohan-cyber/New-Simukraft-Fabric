package common.cn.nsimu.simukraft.fabric;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import common.cn.nsimu.simukraft.building.BuildingBlockData;
import common.cn.nsimu.simukraft.city.*;
import java.util.*;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.dialog.*;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.dialog.input.TextInput;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;

/** Vanilla dialogs, served from a real city core. All actions re-resolve the city and actor on the server. */
final class DistrictPanel {
    private static final String GUI = "gui.simukraft.district.";
    private static final String COMMAND = "simukraft district ";
    private static final int PAGE = 8;
    private final ServerPlayer player;
    private final CityData city;
    private final CityLedger ledger;
    private final UUID actor;
    private final BlockPos core;
    private final boolean main;
    private final DistrictService service;
    private final List<DialogBody> lines = new ArrayList<>();
    private final List<Input> fields = new ArrayList<>();
    private final List<ActionButton> buttons = new ArrayList<>();

    private DistrictPanel(ServerPlayer player, CityData city, BlockPos core) {
        this.player = player;
        this.city = city;
        this.ledger = CityLedger.get(player.level());
        this.actor = player.getUUID();
        this.core = core;
        this.main = core.equals(city.cityCorePos());
        this.service = new DistrictService(ledger, city, actor);
    }

    static void register() {
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, entity) ->
                !(player instanceof ServerPlayer serverPlayer) || !workplace(state.getBlock())
                        || mayEdit(serverPlayer, pos));
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            var stack = player.getItemInHand(hand);
            if (player instanceof ServerPlayer serverPlayer && stack.getItem() instanceof BlockItem item
                    && workplace(item.getBlock())) {
                var target = new BlockPlaceContext(player, hand, stack, hit).getClickedPos();
                if (!mayEdit(serverPlayer, target)) return InteractionResult.FAIL;
            }
            return InteractionResult.PASS;
        });
    }

    private static boolean workplace(Block block) {
        return block instanceof BuildBoxBlock || block instanceof ServiceBoxBlock
                || block instanceof ResidentialControlBoxBlock;
    }

    private static boolean mayEdit(ServerPlayer player, BlockPos pos) {
        var level = player.level();
        var ledger = CityLedger.get(level);
        if (!ledger.isClaimed(level.dimension().identifier().toString(), pos.getX() >> 4, pos.getZ() >> 4)) return true;
        var city = ledger.memberCity(player.getUUID());
        if (canBuild(level, city, player.getUUID(), pos) && canRelease(player, city, pos)) return true;
        player.sendOverlayMessage(text("denied"));
        return false;
    }

    static boolean canRelease(ServerPlayer player, CityData city, BlockPos pos) {
        var job = city.constructionJob(pos);
        if (job == null || city.hasPermission(player.getUUID(), CityPermissionLevel.OFFICIAL)) return true;
        if (job.planningActive() && !canPlan(player, city, job.planning())) return false;
        var site = job.site();
        if (site == null || job.phase() == common.cn.nsimu.simukraft.building.ConstructionPhase.COMPLETE) return true;
        var structure = common.cn.nsimu.simukraft.building.BuildingStructureService
                .loadStructure(site.category(), site.buildingFile()).orElse(null);
        if (structure == null || !structure.sha256().equals(site.structureHash())
                || !canCoverBlocks(player, city, common.cn.nsimu.simukraft.building.BuildingStructureService
                        .resolvePlacedBlocks(structure, site.origin(), site.rotationDegrees()))) return false;
        if (structure.entities().isEmpty()) return true;
        var decor = ConstructionDecorations.prepare(player.level(), CityLedger.get(player.level()), city, site, structure);
        return decor.isPresent() && decor.get().stream().allMatch(entry -> canCover(player, city,
                ConstructionDecorations.corner(entry.entity(), false), ConstructionDecorations.corner(entry.entity(), true)));
    }

    // A builder has no logged-in actor. Its stock belongs to the district of its box.
    static boolean sameStockArea(ServerLevel level, CityData city, BlockPos box, BlockPos container) {
        return ProductionWork.accessible(level,city,container) && city.districtAt(box) == city.districtAt(container);
    }

    private static boolean liveCore(ServerLevel level, BlockPos pos) {
        return level.hasChunkAt(pos) && level.getBlockState(pos).getBlock() instanceof CityCoreBlock;
    }

    static boolean canBuild(ServerLevel level, CityData city, UUID actor, BlockPos pos) {
        if (city == null || !city.dimensionId().equals(level.dimension().identifier().toString())) return false;
        return new DistrictService(CityLedger.get(level), city, actor).canBuild(pos, p -> liveCore(level, p));
    }

    static boolean canCover(ServerPlayer player, CityData city, BlockPos a, BlockPos b) {
        int minX = Math.min(a.getX(), b.getX()) >> 4, minZ = Math.min(a.getZ(), b.getZ()) >> 4;
        int maxX = Math.max(a.getX(), b.getX()) >> 4, maxZ = Math.max(a.getZ(), b.getZ()) >> 4;
        if ((maxX - (long) minX + 1) * (maxZ - (long) minZ + 1) > city.claimedChunkCount()) return false;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!canBuild(player.level(), city, player.getUUID(), new BlockPos(x << 4, 0, z << 4))) return false;
            }
        }
        return true;
    }

    static boolean canCoverBlocks(ServerPlayer player, CityData city, List<BuildingBlockData> blocks) {
        var checked = new HashSet<Long>();
        for (var block : blocks) {
            var pos = block.relativePos();
            if (checked.add(ChunkPos.pack(pos)) && !canBuild(player.level(), city, player.getUUID(), pos)) return false;
        }
        return true;
    }

    static boolean canPlan(ServerPlayer player, CityData city, PlanningOrder order) {
        var checked = new HashSet<Long>();
        for (var cell : order.cells()) {
            if (checked.add(ChunkPos.pack(cell.pos())) && !canBuild(player.level(), city, player.getUUID(), cell.pos()))
                return false;
        }
        return true;
    }

    static boolean openLocal(ServerPlayer player, BlockPos pos) {
        var city = CityLedger.get(player.level()).memberCity(player.getUUID());
        if (city == null || !city.dimensionId().equals(player.level().dimension().identifier().toString())
                || city.cityCorePos().equals(pos)) return false;
        var district = city.districtAt(pos);
        if (district == null) return false;
        new DistrictPanel(player, city, pos).show(district);
        return true;
    }

    static ActionButton button(BlockPos core) {
        return WorksPanel.button(text("title"), prefix(core) + "list 0");
    }

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return Commands.literal("district").then(Commands.argument("action", StringArgumentType.greedyString())
                .executes(ctx -> submit(ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "action"))));
    }

    static int submit(ServerPlayer player, String input) {
        if (input.length() > 320 || player.isSpectator()) return 0;
        var args = input.strip().split("\\s+");
        try {
            if (args.length == 2 && (args[0].equals("accept") || args[0].equals("decline")))
                return respond(player, UUID.fromString(args[1]), args[0].equals("accept"));
            if (args.length < 4) return 0;
            var core = position(args, 0);
            var level = player.level();
            var city = CityLedger.get(level).memberCity(player.getUUID());
            if (city == null || !city.dimensionId().equals(level.dimension().identifier().toString())
                    || !player.blockPosition().closerThan(core, 8.0) || !liveCore(level, core)) {
                player.sendSystemMessage(text("near"));
                return 0;
            }
            var panel = new DistrictPanel(player, city, core);
            if (panel.handle(Arrays.copyOfRange(args, 3, args.length))) return 1;
        } catch (IllegalArgumentException invalid) {
            player.sendSystemMessage(text("invalid"));
            return 0;
        }
        player.sendSystemMessage(text("denied"));
        return 0;
    }

    private boolean handle(String[] args) {
        if (main) {
            switch (args[0]) {
                case "back" -> { CityCoreBlock.openPanel(player.level(), core, player); return true; }
                case "list" -> { return args.length == 2 && list(Integer.parseInt(args[1])); }
                case "members" -> { return args.length == 2 && members(null, Integer.parseInt(args[1])); }
                case "member" -> { return args.length == 2 && person(null, UUID.fromString(args[1])); }
                case "city" -> { return args.length == 3 && changeMember(UUID.fromString(args[1]), args[2]); }
                case "invite" -> {
                    if (!mayor() || args.length != 2) return false;
                    return invite(player.level().getServer().getPlayerList().getPlayerByName(args[1]), false);
                }
                case "new" -> {
                    if (!mayor()) return false;
                    line("rules");
                    field("name", "", CityLedger.MAX_CITY_NAME_LENGTH);
                    landField();
                    template("create", "create $(area) $(name)");
                    button("back", "list 0");
                    return open(text("new"));
                }
                case "create" -> {
                    if (!mayor() || args.length < 6) return false;
                    var district = service.create(tail(args, 5), selection(args, 1));
                    return district == null ? error("create_failed") : show(district);
                }
            }
        }
        if (args.length < 2) return false;
        var district = city.district(UUID.fromString(args[1]));
        if (district == null || (!main && city.districtAt(core) != district)) return false;
        if (!main && !district.isCore(core) && !args[0].equals("bind") && !args[0].equals("show")) return false;
        switch (args[0]) {
            case "show" -> { return show(district); }
            case "bind" -> {
                if (main || !service.bind(district, core)) return false;
            }
            case "unbind" -> {
                if (args.length != 5 || !service.unbind(district, position(args, 2))) return false;
            }
            case "cores" -> { return args.length == 3 && cores(district, Integer.parseInt(args[2])); }
            case "land" -> { return args.length == 3 && land(district, Integer.parseInt(args[2])); }
            case "add", "detach" -> {
                if (args.length != 6 || !service.resize(district, selection(args, 2), args[0].equals("add")))
                    return error("land_failed");
                return land(district, 0);
            }
            case "settings" -> { return mayor() && settings(district); }
            case "rename" -> {
                if (args.length < 3 || !service.rename(district, tail(args, 2))) return error("rules");
            }
            case "delete" -> {
                if (args.length < 3 || !service.delete(district, tail(args, 2))) return error("delete_failed");
                if (main) return list(0);
                player.sendSystemMessage(text("deleted"));
                return true;
            }
            case "team" -> { return args.length == 3 && members(district, Integer.parseInt(args[2])); }
            case "person" -> { return args.length == 3 && person(district, UUID.fromString(args[2])); }
            case "role" -> {
                if (args.length != 4 || !service.role(district, UUID.fromString(args[2]),
                        args[3].equals("NONE") ? null : DistrictRole.valueOf(args[3]))) return false;
                return members(district, 0);
            }
            default -> { return false; }
        }
        return show(district);
    }

    private static String tail(String[] args, int start) {
        return String.join(" ", Arrays.copyOfRange(args, start, args.length));
    }

    private static BlockPos position(String[] args, int start) {
        return new BlockPos(Integer.parseInt(args[start]), Integer.parseInt(args[start+1]), Integer.parseInt(args[start+2]));
    }

    private static CityClaimService.Selection selection(String[] args, int start) {
        return CityClaimService.selection(Integer.parseInt(args[start]), Integer.parseInt(args[start+1]),
                Integer.parseInt(args[start+2]), Integer.parseInt(args[start+3]));
    }

    private boolean mayor() { return city.hasPermission(actor, CityPermissionLevel.MAYOR); }
    private boolean director(DistrictData district) { return mayor() || district.role(actor) == DistrictRole.MAYOR; }

    private boolean list(int page) {
        line("city_summary", city.cityName(), city.districts().size(), city.members().size());
        line("explain");
        if (mayor()) button("new", "new");
        button("members", "members 0");
        if (!pages(city.districts(), page, "list ", d ->
                button(text("entry", d.name(), d.chunks().size()), "show " + d.id()))) return false;
        button("back", "back");
        return open(text("title"));
    }

    private boolean show(DistrictData district) {
        String id = district.id().toString();
        var mayor = Optional.ofNullable(district.mayor()).flatMap(city::member)
                .map(CityMemberData::playerName).orElse("—");
        line("summary", city.cityName(), mayor, district.chunks().size(), role(district, actor));
        line("scope");
        boolean enabled = district.cores().stream().anyMatch(pos -> liveCore(player.level(), pos));
        line(enabled ? "active" : "disabled", district.cores().size());
        if (!main && !district.isCore(core)) {
            if (mayor() || (district.role(actor) != null && district.role(actor).canBuild()))
                button("bind", "bind " + id);
        } else {
            button("land", "land " + id + " 0");
            button("team", "team " + id + " 0");
            button("cores", "cores " + id + " 0");
            if (mayor()) button("settings", "settings " + id);
            if (main) button("back", "list 0");
        }
        return open(Component.literal(district.name()));
    }

    private boolean cores(DistrictData district, int page) {
        line("core_help");
        if (!pages(district.cores(), page, "cores " + district.id() + " ", pos -> {
            if (director(district))
                button(text("unbind", pos.toShortString()), "unbind " + district.id() + " " + CityTerritoryPanel.coordinates(pos));
            else lines.add(new PlainMessage(Component.literal(pos.toShortString()), 300));
        })) return false;
        button("back", "show " + district.id());
        return open(text("cores"));
    }

    private boolean settings(DistrictData district) {
        line("rules");
        field("name", district.name(), CityLedger.MAX_CITY_NAME_LENGTH);
        line("warning", district.name());
        field("confirm", "", CityLedger.MAX_CITY_NAME_LENGTH);
        template("rename", "rename " + district.id() + " $(name)");
        template("delete", "delete " + district.id() + " $(confirm)");
        button("back", "show " + district.id());
        return open(text("settings"));
    }

    private void landField() {
        line("coords");
        var center = ChunkPos.containing(core);
        String pair = center.x() + " " + center.z();
        field("area", pair + " " + pair, 52);
    }

    private boolean land(DistrictData district, int page) {
        var chunks = district.chunks();
        line("land_title", district.name(), chunks.size());
        if (!pages(chunks, page, "land " + district.id() + " ", key ->
                lines.add(new PlainMessage(Component.literal(ChunkPos.getX(key) + ", " + ChunkPos.getZ(key)), 200))))
            return false;
        if (mayor()) {
            line("land_help");
            landField();
            template("add", "add " + district.id() + " $(area)");
            template("detach", "detach " + district.id() + " $(area)");
        }
        button("back", "show " + district.id());
        return open(text("land"));
    }

    private boolean members(DistrictData district, int page) {
        boolean whole = district == null;
        if (whole) {
            line("city_roles");
            if (mayor()) {
                field("player", "", 32);
                template("invite", "invite $(player)");
            }
        } else {
            line("scope");
            if (director(district)) line("assign_help");
        }
        var members = city.members().stream().sorted(Comparator.comparing(CityMemberData::playerName,
                String.CASE_INSENSITIVE_ORDER).thenComparing(CityMemberData::playerId)).toList();
        String cmd = whole ? "members " : "team " + district.id() + " ";
        if (!pages(members, page, cmd, member -> {
            var role = whole ? text("city_" + member.permissionLevel()) : role(district, member.playerId());
            button(text("person", member.playerName(), role), (whole ? "member " : "person " + district.id() + " ")
                    + member.playerId());
        })) return false;
        button("back", whole ? "list 0" : "show " + district.id());
        return open(whole ? text("members") : text("district_team", district.name()));
    }

    private static Component role(DistrictData district, UUID id) {
        var role = district.role(id);
        return text(role == null ? "none" : "role_" + role);
    }

    private boolean person(DistrictData district, UUID target) {
        var member = city.member(target).orElse(null);
        if (member == null) return false;
        var current = member.permissionLevel();
        line("person", member.playerName(), text("city_" + current));
        if (district == null) {
            var cmd = "city " + target + " ";
            if (mayor() && !target.equals(actor)) {
                line("transfer_help");
                if (current == CityPermissionLevel.CITIZEN) button("promote", cmd + "OFFICIAL");
                if (current == CityPermissionLevel.OFFICIAL) button("demote", cmd + "CITIZEN");
                button("transfer", cmd + "MAYOR");
                button("kick", cmd + "NONE");
            } else if (target.equals(actor) && !mayor()) button("leave", cmd + "NONE");
            button("back", "members 0");
        } else {
            var assigned = district.role(target);
            line("person", district.name(), role(district, target));
            if (director(district) && assigned != DistrictRole.MAYOR) {
                String cmd = "role " + district.id() + " " + target + " ";
                if (mayor()) button("appoint", cmd + "MAYOR");
                if (assigned != DistrictRole.OFFICIAL) button("officer", cmd + "OFFICIAL");
                if (assigned != DistrictRole.RESIDENT) button("resident", cmd + "RESIDENT");
                if (assigned != null) button("remove", cmd + "NONE");
            }
            button("back", "team " + district.id() + " 0");
        }
        return open(Component.literal(member.playerName()));
    }

    private boolean changeMember(UUID id, String name) {
        if (name.equals("MAYOR")) return invite(player.level().getServer().getPlayerList().getPlayer(id), true);
        if (!service.member(id, name.equals("NONE") ? null : CityPermissionLevel.valueOf(name))) return false;
        if (id.equals(actor)) {
            player.sendSystemMessage(text("left"));
            return true;
        }
        return members(null, 0);
    }

    private record Invitation(UUID token, UUID city, UUID sender, boolean transfer, long expires) {}
    private static final Map<ServerPlayer,Invitation> INVITATIONS = new WeakHashMap<>();

    private boolean invite(ServerPlayer target, boolean transfer) {
        if (!mayor() || target == null || actor.equals(target.getUUID())
                || (transfer ? ledger.memberCity(target.getUUID()) != city : ledger.memberCity(target.getUUID()) != null))
            return error("invite_failed");
        var invitation = new Invitation(UUID.randomUUID(), city.cityId(), actor, transfer, System.currentTimeMillis() + 300_000);
        INVITATIONS.put(target, invitation);
        var message = Component.empty().append(text(transfer ? "offer_mayor" : "offer", player.getName(), city.cityName()));
        for (var action : List.of("accept", "decline")) {
            message.append(" ").append(Component.empty().append(text(action)).withStyle(style -> style
                    .withColor(action.equals("accept") ? ChatFormatting.GREEN : ChatFormatting.RED)
                    .withClickEvent(new ClickEvent.RunCommand("/" + COMMAND + action + " " + invitation.token()))));
        }
        target.sendSystemMessage(message);
        player.sendSystemMessage(text("sent", target.getName()));
        return members(null, 0);
    }

    private static int respond(ServerPlayer target, UUID token, boolean accept) {
        var pending = INVITATIONS.get(target);
        if (pending == null || !pending.token().equals(token) || pending.expires() < System.currentTimeMillis()) {
            target.sendSystemMessage(text("expired"));
            return 0;
        }
        INVITATIONS.remove(target);
        var level = target.level();
        var ledger = CityLedger.get(level);
        var city = ledger.ownedBy(pending.sender());
        if (city == null || !city.cityId().equals(pending.city())) {
            target.sendSystemMessage(text("expired"));
            return 0;
        }
        var service = new DistrictService(ledger, city, pending.sender());
        if (accept && !(pending.transfer() ? service.member(target.getUUID(), CityPermissionLevel.MAYOR)
                : service.join(target.getUUID(), target.getName().getString()))) {
            target.sendSystemMessage(text("expired"));
            return 0;
        }
        var response = text(!accept ? "declined" : pending.transfer() ? "transferred" : "joined",
                target.getName(), city.cityName());
        target.sendSystemMessage(response);
        var source = level.getServer().getPlayerList().getPlayer(pending.sender());
        if (source != null) source.sendSystemMessage(response);
        return 1;
    }

    private <T> boolean pages(List<T> entries, int page, String cmd, Consumer<T> render) {
        if (page < 0 || page > Math.max(0, entries.size() - 1) / PAGE) return false;
        int from = page * PAGE;
        entries.subList(from, Math.min(from + PAGE, entries.size())).forEach(render);
        if (page > 0) button("previous", cmd + (page - 1));
        if (from + PAGE < entries.size()) button("next", cmd + (page + 1));
        return true;
    }

    private static Component text(String key, Object... args) {
        return Component.translatable(GUI + key, args);
    }
    private static String prefix(BlockPos pos) { return COMMAND + CityTerritoryPanel.coordinates(pos) + " "; }
    private void line(String key, Object... args) { lines.add(new PlainMessage(text(key, args), 300)); }
    private void button(String key, String command) { button(text(key), command); }
    private void button(Component label, String command) {
        buttons.add(WorksPanel.button(label, prefix(core) + command));
    }
    private void field(String key, String initial, int limit) {
        fields.add(new Input(key, new TextInput(230, text(key), true, initial, limit, Optional.empty())));
    }
    private void template(String key, String command) {
        buttons.add(CityTerritoryPanel.button(GUI + key, CityTerritoryPanel.template("/" + prefix(core) + command)));
    }
    private boolean error(String key) {
        player.sendSystemMessage(text(key));
        return false;
    }
    private boolean open(Component title) {
        var data = new CommonDialogData(title, Optional.empty(), true, false, DialogAction.CLOSE, lines, fields);
        Dialog dialog = buttons.isEmpty() ? new NoticeDialog(data, NoticeDialog.DEFAULT_ACTION)
                : new MultiActionDialog(data, buttons, Optional.of(NoticeDialog.DEFAULT_ACTION), buttons.size() > 4 ? 2 : 1);
        player.openDialog(net.minecraft.core.Holder.direct(dialog));
        return true;
    }
}
