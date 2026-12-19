package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.advancement.CityStory;
import common.cn.nsimu.simukraft.building.ConstructionPhase;
import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;

final class BuildBoxNetwork {
    private BuildBoxNetwork() {}

    static void register() {
        PayloadTypeRegistry.clientboundPlay().register(State.TYPE, State.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(SetEmployee.TYPE, SetEmployee.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(SetEmployee.TYPE, (packet, context) ->
                context.player().level().getServer().execute(() -> changeEmployee(context.player(), packet)));
    }

    private static void changeEmployee(ServerPlayer player, SetEmployee packet) {
        var level = player.level();
        var pos = packet.pos();
        if (!player.blockPosition().closerThan(pos, 16.0D) || !level.hasChunkAt(pos)
                || !(level.getBlockState(pos).getBlock() instanceof BuildBoxBlock)) {
            player.sendOverlayMessage(Component.translatable("message.simukraft.build_box.too_far"));
            return;
        }
        CityLedger ledger = CityLedger.get(level);
        String dimension = level.dimension().identifier().toString();
        CityData managed = managedCity(ledger, player, pos);
        if (managed != null) {
            if (packet.worker().isPresent()) {
                if (ledger.assignBuilder(managed, pos, packet.worker().get())) {
                    CityStory.HIRED.grant(player);
                    var worker = level.getEntity(packet.worker().get());
                    if (worker instanceof CitizenEntity citizen) {
                        var person = managed.life(citizen.getUUID());
                        if (person != null) citizen.display(person);
                    }
                }
            } else if (managed.constructionJob(pos) != null && DistrictPanel.canRelease(player, managed, pos)) {
                ledger.releaseBuildBox(dimension, pos);
            } else {
                player.sendOverlayMessage(Component.translatable("message.simukraft.build_box.no_permission"));
            }
        }
        sendState(player, pos, false);
    }

    static void sendState(ServerPlayer player, BlockPos pos, boolean open) {
        if (!ServerPlayNetworking.canSend(player, State.TYPE)) {
            return;
        }
        var level = player.level();
        CityLedger ledger = CityLedger.get(level);
        String dimension = level.dimension().identifier().toString();
        CityData assigned = ledger.employeeAtBuildBox(dimension, pos);
        CityData managed = managedCity(ledger, player, pos);
        var job = assigned == null ? null : assigned.constructionJob(pos);
        List<Candidate> available = job == null && managed != null
                ? candidates(level, managed) : List.of();
        Optional<Component> employee = job == null
                ? Optional.empty() : Optional.of(citizenName(level, assigned, job.worker()));
        int cityLevel = assigned == null ? 0 : assigned.cityLevel();
        var site = job == null ? null : job.site();
        Component siteSummary = site == null ? Component.empty()
                : Component.translatable("gui.simukraft.build_box.progress", site.displayName(),
                        job.entries(), site.totalBlocks(),
                        Component.translatable("gui.simukraft.build_box.phase."
                                + job.phase().getSerializedName()));
        if (job != null && job.planning() != null) {
            siteSummary = WorksPanel.status(job.planning());
        } else if (site != null && assigned == managed && job.phase() == ConstructionPhase.MATERIALS
                && player.blockPosition().closerThan(pos, 16.0D) && ProductionWork.accessible(level, assigned, pos)) {
            var step = ConstructionStock.nextStep(level, assigned, job);
            if (step != null) {
                siteSummary = Component.translatable("gui.simukraft.build_box.order", site.displayName(),
                        job.entries(), site.totalBlocks()).append("\n").append(step);
            }
        }
        ServerPlayNetworking.send(player, new State(pos, open, employee, available,
                assigned != null && assigned == managed, cityLevel, siteSummary,
                site != null && !job.planningActive() && job.entries() < site.totalBlocks()));
    }

    static List<Candidate> candidates(ServerLevel level, CityData city) {
        List<Candidate> list = new ArrayList<>();
        if (city.availableForWork(city.builderId())) {
            list.add(new Candidate(city.builderId(), citizenName(level, city, city.builderId())));
        }
        List<UUID> residents = city.residents();
        for (int index = 0; index < residents.size(); index++) {
            UUID resident = residents.get(index);
            if (city.availableForWork(resident)) {
                list.add(new Candidate(resident, citizenName(level, resident, index + 1)));
            }
        }
        return List.copyOf(list);
    }

    static Component citizenName(ServerLevel level, CityData city, UUID id) {
        return citizenName(level, id, city.residents().indexOf(id) + 1);
    }

    private static Component citizenName(ServerLevel level, UUID id, int residentNumber) {
        var citizen = level.getEntity(id);
        boolean founder = residentNumber == 0;
        Component name = citizen != null ? citizen.getName()
                : Component.translatable(founder ? "entity.simukraft.citizen" : "entity.simukraft.resident");
        return founder ? name : Component.translatable("gui.simukraft.build_box.candidate_number",
                name, residentNumber);
    }

    private static CityData managedCity(CityLedger ledger, ServerPlayer player, BlockPos pos) {
        CityData city = ledger.memberCity(player.getUUID());
        return city != null && DistrictPanel.canBuild(player.level(),city,player.getUUID(),pos) ? city : null;
    }

    record Candidate(UUID worker, Component label) {
        private static final StreamCodec<RegistryFriendlyByteBuf, Candidate> CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, Candidate::worker, ComponentSerialization.STREAM_CODEC, Candidate::label, Candidate::new);
    }

    record State(BlockPos pos, boolean open, Optional<Component> employee, List<Candidate> candidates,
                 boolean canFire, int cityLevel, Component siteSummary, boolean needsMaterials)
            implements CustomPacketPayload {
        static final Type<State> TYPE = new Type<>(Identifier.fromNamespaceAndPath("simukraft", "build_box_state_v3"));
        static final StreamCodec<RegistryFriendlyByteBuf, State> CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, State::pos, ByteBufCodecs.BOOL, State::open,
                ByteBufCodecs.optional(ComponentSerialization.STREAM_CODEC), State::employee,
                Candidate.CODEC.apply(ByteBufCodecs.list()), State::candidates, ByteBufCodecs.BOOL, State::canFire,
                ByteBufCodecs.VAR_INT, State::cityLevel, ComponentSerialization.STREAM_CODEC, State::siteSummary,
                ByteBufCodecs.BOOL, State::needsMaterials, State::new);

        boolean assigned() { return employee.isPresent(); }
        boolean canHire() { return !candidates.isEmpty(); }

        @Override
        public Type<State> type() { return TYPE; }
    }

    record SetEmployee(BlockPos pos, Optional<UUID> worker) implements CustomPacketPayload {
        static final Type<SetEmployee> TYPE = new Type<>(Identifier.fromNamespaceAndPath("simukraft", "build_box_employee_v2"));
        static final StreamCodec<RegistryFriendlyByteBuf, SetEmployee> CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, SetEmployee::pos, ByteBufCodecs.optional(UUIDUtil.STREAM_CODEC),
                SetEmployee::worker, SetEmployee::new);

        @Override
        public Type<SetEmployee> type() { return TYPE; }
    }
}
