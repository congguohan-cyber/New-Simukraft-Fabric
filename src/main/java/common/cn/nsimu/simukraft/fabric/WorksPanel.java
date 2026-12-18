package common.cn.nsimu.simukraft.fabric;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import common.cn.nsimu.simukraft.city.*;
import common.cn.nsimu.simukraft.city.PlanningOrder.Mode;
import java.util.*;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.dialog.*;
import net.minecraft.server.dialog.action.StaticAction;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.dialog.input.TextInput;
import net.minecraft.server.level.ServerPlayer;

final class WorksPanel {
    private WorksPanel() {}
    private static final String GUI = "gui.simukraft.works.";
    private record Quote(UUID token, UUID city, BlockPos box, UUID worker, long expires,
                         BuildingCare.Report building, PlanningOrder plan, String preview) {}
    private static final Map<ServerPlayer,Quote> QUOTES = new WeakHashMap<>();

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return Commands.literal("works").then(Commands.argument("action",StringArgumentType.greedyString())
                .executes(ctx -> submit(ctx.getSource().getPlayerOrException(),StringArgumentType.getString(ctx,"action"))));
    }

    static Component text(String key, Object... args) { return Component.translatable(GUI + key,args); }
    static String prefix(BlockPos box) { return "simukraft works "+box.getX()+" "+box.getY()+" "+box.getZ()+" "; }
    static ActionButton button(Component label, String command) {
        return new ActionButton(new CommonButtonData(label,178),Optional.of(new StaticAction(new ClickEvent.RunCommand("/"+command))));
    }
    private static PlainMessage line(String key,Object... args) { return new PlainMessage(text(key,args),360); }
    private static void show(ServerPlayer p, String title, List<DialogBody> lines, List<Input> inputs, List<ActionButton> actions) {
        var data = new CommonDialogData(text(title),Optional.empty(),true,false,DialogAction.CLOSE,lines,inputs);
        Dialog dialog = actions.isEmpty() ? new NoticeDialog(data,NoticeDialog.DEFAULT_ACTION)
                : new MultiActionDialog(data,actions,Optional.of(NoticeDialog.DEFAULT_ACTION),actions.size()>3?2:1);
        p.openDialog(Holder.direct(dialog));
    }

    static Component status(PlanningOrder plan) {
        return text("progress",text(plan.mode().name()),plan.completed(),plan.cells().size(),
                plan.cursor()-plan.completed(),text(plan.state().name()));
    }

    private static int message(ServerPlayer player,String result) {
        player.sendSystemMessage(text(result));
        return 0;
    }

    private static BlockPos position(String[] s,int start) {
        return new BlockPos(Integer.parseInt(s[start]),Integer.parseInt(s[start+1]),Integer.parseInt(s[start+2]));
    }

    static int submit(ServerPlayer player, String input) {
        var parts = input.trim().split("\\s+");
        if (parts.length < 4 || input.length()>512) return 0;
        var level = player.level();
        var city = CityLedger.get(level).memberCity(player.getUUID());
        try {
            var box = position(parts,0);
            if (city == null || !city.dimensionId().equals(level.dimension().identifier().toString())
                    || !player.blockPosition().closerThan(box,16) || !ProductionWork.accessible(level,city,box)) return 0;
            boolean buildBox = level.getBlockState(box).getBlock() instanceof BuildBoxBlock;
            if (!buildBox && !(city.cityCorePos().equals(box)
                    && level.getBlockState(box).getBlock() instanceof CityCoreBlock)) return 0;
            if (!DistrictPanel.canBuild(level, city, player.getUUID(), box)) return message(player,"denied");
            var job = buildBox ? city.constructionJob(box) : null;
            String action = parts[3];
            String prefix = prefix(box);
            var lines = new ArrayList<DialogBody>();
            var actions = new ArrayList<ActionButton>();
            var inputs = new ArrayList<Input>();
            if (action.equals("shortage") && parts.length == 5) {
                if (job == null || job.site() == null || job.planningActive() || job.entries() >= job.site().totalBlocks()) {
                    return message(player, "no_order");
                }
                int page = Integer.parseInt(parts[4]);
                if (page < 0) return 0;
                var report = ConstructionStock.inspect(level, city, job);
                if (report == null) return message(player, "unavailable");
                int last = Math.max(0, (report.rows().size() - 1) / 5);
                page = Math.min(page, last);
                lines.add(line("order", job.site().displayName(), job.entries(), job.site().totalBlocks(),
                        Component.translatable("gui.simukraft.build_box.phase." + job.phase().getSerializedName())));
                lines.add(line("supply_help"));
                if (report.unloaded()) lines.add(line("unloaded"));
                if (report.rows().isEmpty()) lines.add(line("no_supply"));
                for (var row : report.rows().stream().skip(page * 5L).limit(5).toList()) {
                    var stack = MarketService.stack(net.minecraft.resources.Identifier.parse(row.item()));
                    var name = stack.isEmpty() ? Component.literal(row.item()) : stack.getHoverName();
                    var label = text(row.current() ? "current" : "material", name, row.required(),
                            row.nearby(), row.required() - row.missing(), row.missing());
                    lines.add(new PlainMessage(label.copy().withStyle(row.missing() > 0
                            ? net.minecraft.ChatFormatting.GOLD : net.minecraft.ChatFormatting.GREEN), 360));
                }
                if (page > 0) actions.add(button(text("previous"), prefix + "shortage " + (page - 1)));
                actions.add(button(text("recount", page + 1, last + 1), prefix + "shortage " + page));
                if (page < last) actions.add(button(text("next"), prefix + "shortage " + (page + 1)));
                show(player, "shortage", lines, List.of(), actions);
                return 1;
            }
            var previous = QUOTES.remove(player);
            if (action.equals("list") && parts.length==5) {
                int page = Integer.parseInt(parts[4]);
                var sites = city.buildings().stream()
                        .filter(site -> DistrictPanel.canBuild(level,city,player.getUUID(),site.origin())).toList();
                if (page<0 || page>sites.size()/8) return 0;
                lines.add(line("registered",sites.size(),BankService.amount(BankService.balance(city))));
                for (int i=page*8; i<Math.min(sites.size(),page*8+8); i++) {
                    var s = sites.get(i);
                    actions.add(button(Component.literal(s.displayName()+"  "+s.origin().toShortString()),prefix+"inspect "+s.id()));
                }
                if (page>0) actions.add(button(text("previous"),prefix+"list "+(page-1)));
                if (page*8+8<sites.size()) actions.add(button(text("next"),prefix+"list "+(page+1)));
                show(player,"list",lines,inputs,actions);
                return 1;
            }
            if ((action.equals("inspect") || action.equals("preview")) && parts.length==5) {
                var site = city.buildings().stream().filter(s -> s.id().toString().equals(parts[4])).findFirst().orElse(null);
                if (site==null) return 0;
                var report = BuildingCare.survey(player,city,site);
                if (report==null) return message(player,"unavailable");
                var quote = new Quote(UUID.randomUUID(),city.cityId(),box,null,level.getGameTime()+1200,report,null,input);
                QUOTES.put(player,quote);
                if (action.equals("preview") && report.blocked()==0)
                    return submit(player, box.getX()+" "+box.getY()+" "+box.getZ()+" warn "+quote.token());
                lines.add(line("integrity",site.displayName(),site.origin().toShortString(),report.percent(),report.intact(),report.total()));
                if (report.percent()<30) lines.add(line("warning"));
                lines.add(line("cost",report.paid().size(),BankService.amount(report.price()),report.carried().size(),report.manual(),report.shared()));
                lines.add(line("demolition",report.removable().size(),report.blocked()));
                if (!report.paid().isEmpty() || !report.carried().isEmpty())
                    actions.add(button(text("repair"),prefix+"repair "+quote.token()));
                if (report.blocked()==0) actions.add(button(text("demolish"),prefix+"warn "+quote.token()));
                actions.add(button(text("list"),prefix+"list 0"));
                show(player,"inspect",lines,inputs,actions);
                return 1;
            }
            if (Set.of("warn","repair","remove","start","stop").contains(action)) {
                if (parts.length!=5 || previous==null || !previous.token().toString().equals(parts[4])
                        || !city.cityId().equals(previous.city()) || !box.equals(previous.box())
                        || level.getGameTime()>previous.expires()) return message(player,"stale");
                if (previous.building()!=null) {
                    var report = previous.building();
                    if (!report.equals(BuildingCare.survey(player,city,report.site()))) return message(player,"stale");
                    if (action.equals("warn") && report.blocked()==0) {
                        var confirm = new Quote(UUID.randomUUID(),city.cityId(),box,null,previous.expires(),report,null,"remove");
                        QUOTES.put(player,confirm);
                        lines.add(line("confirm_remove",report.site().displayName(),report.site().origin().toShortString(),report.removable().size()));
                        actions.add(button(text("cancel"),prefix+"inspect "+report.site().id()));
                        actions.add(button(text("remove"),prefix+"remove "+confirm.token()));
                        show(player,"demolish",lines,inputs,actions);
                        return 1;
                    }
                    if (action.equals("remove") && previous.preview().equals("remove"))
                        return message(player,BuildingCare.demolish(player,city,report));
                    if (action.equals("repair") && !previous.preview().equals("remove"))
                        return message(player,BuildingCare.repair(player,city,report));
                    return 0;
                }
                if (job==null || !job.worker().equals(previous.worker())
                        || !DistrictPanel.canPlan(player,city,previous.plan())) return message(player,"stale");
                if (action.equals("stop") && previous.preview().equals("stop") && job.planning()!=null
                        && job.planning().cells().equals(previous.plan().cells())) {
                    job.plan(null);
                    CityLedger.get(level).setDirty();
                    return message(player,"stopped");
                }
                if (!action.equals("start") || previous.preview().equals("stop")) return 0;
                var order = previous.plan();
                for (var cell : order.cells()) {
                    if (!ProductionWork.accessible(level,city,cell.pos())
                            || !net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(
                            level.getBlockState(cell.pos()).getBlock()).toString().equals(cell.from())) return message(player,"stale");
                }
                if (!PlannerWork.start(level,city,job,order)) return message(player,"denied");
                return submit(player,prefix.substring("simukraft works ".length())+"plan");
            }
            if (job==null || !job.canPlan()) return message(player,"busy");
            if (action.equals("plan")) {
                if (job.planning()!=null) lines.add(new PlainMessage(status(job.planning()),360));
                if (job.planningActive()) {
                    var quote = new Quote(UUID.randomUUID(),city.cityId(),box,job.worker(),level.getGameTime()+1200,null,job.planning(),"stop");
                    QUOTES.put(player,quote);
                    lines.add(line("prepaid"));
                    actions.add(button(text("refresh"),prefix+"plan"));
                    actions.add(button(text("stop"),prefix+"stop "+quote.token()));
                } else {
                    lines.add(line("instructions"));
                    String point = box.getX()+" "+box.getY()+" "+box.getZ();
                    inputs.add(new Input("area",new TextInput(300,text("coords"),true,point+" "+point,78,Optional.empty())));
                    inputs.add(new Input("rule",new TextInput(300,text("rule"),true,"stone",128,Optional.empty())));
                    for (var name : List.of("scan","REMOVE","FILL","REPLACE")) {
                        String cmd = "/"+prefix+name+" $(area)"+(name.equals("FILL")||name.equals("REPLACE")?" $(rule)":"");
                        actions.add(CityTerritoryPanel.button(GUI+name,CityTerritoryPanel.template(cmd)));
                    }
                }
                show(player,"plan",lines,inputs,actions);
                return 1;
            }
            if (parts.length<10 || job.planningActive()) return 0;
            boolean scan = action.equals("scan");
            Mode mode = scan ? Mode.REMOVE : Mode.valueOf(action);
            var rules = PlannerWork.rules(mode,String.join("",Arrays.copyOfRange(parts,10,parts.length)));
            var a = position(parts,4);
            var b = position(parts,7);
            if (!PlanningOrder.validSelection(box,a,b)
                    || !DistrictPanel.canCover(player,city,a,b)) return message(player,"invalid");
            var survey = PlannerWork.scan(level,city,box,a,b,mode,rules);
            if (survey==null) return message(player,"invalid");
            var counts = scan ? survey.source() : survey.needs();
            if (scan) lines.add(line("scan_result",survey.targets().size(),counts.size()));
            else {
                if (survey.targets().isEmpty()) return message(player,"nothing");
                var order = new PlanningOrder(mode,survey.targets(),0,0,PlanningOrder.State.QUEUED);
                var quote = new Quote(UUID.randomUUID(),city.cityId(),box,job.worker(),level.getGameTime()+1200,null,order,input);
                QUOTES.put(player,quote);
                lines.add(line("quote",text(mode.name()),position(parts,4).toShortString(),position(parts,7).toShortString(),
                        order.cells().size(),BankService.amount(order.charge())));
                lines.add(line("prepaid"));
                actions.add(button(text("start"),prefix+"start "+quote.token()));
            }
            if (!counts.isEmpty()) {
                var summary = Component.empty();
                counts.entrySet().stream().limit(12).forEach(e -> summary.append(e.getKey()+" × "+e.getValue()+"\n"));
                if (counts.size()>12) summary.append(text("more",counts.size()-12));
                lines.add(new PlainMessage(summary,360));
            }
            actions.add(button(text("back"),prefix+"plan"));
            show(player,scan ? "scan" : "plan",lines,inputs,actions);
            return 1;
        } catch (IllegalArgumentException badInput) {
            return message(player,"invalid");
        }
    }
}
