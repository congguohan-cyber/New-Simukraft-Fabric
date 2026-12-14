package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.building.BuildingBlockData;
import common.cn.nsimu.simukraft.building.BuildingCatalog;
import common.cn.nsimu.simukraft.building.BuildingStructureService;
import common.cn.nsimu.simukraft.building.ConstructionPhase;
import common.cn.nsimu.simukraft.building.ConstructionSite;
import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.CityPermissionLevel;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

final class ConstructionNetwork {
    private ConstructionNetwork() {}

    static void register() {
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE, Request.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Reply.TYPE, Reply.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Request.TYPE, (request, context) ->
                context.player().level().getServer().execute(() -> confirm(context.player(), request)));
    }

    private static void confirm(ServerPlayer player, Request request) {
        ServerLevel level = player.level();
        BlockPos box = request.box();
        if (!player.blockPosition().closerThan(box, 24.0D) || !level.hasChunkAt(box)
                || !(level.getBlockState(box).getBlock() instanceof BuildBoxBlock)) {
            reject(player, request, "message.simukraft.build_box.too_far");
            return;
        }
        CityLedger ledger = CityLedger.get(level);
        CityData city = ledger.employeeAtBuildBox(level.dimension().identifier().toString(), box);
        var job = city == null ? null : city.constructionJob(box);
        if (job == null) {
            reject(player, request, "message.simukraft.hire_npc.not_found");
            return;
        }
        if (!DistrictPanel.canBuild(level, city, player.getUUID(), box)) {
            reject(player, request, "message.simukraft.build_box.no_permission");
            return;
        }
        int rotation = request.rotation();
        if (rotation < 0 || rotation >= 360 || rotation % 90 != 0) {
            reject(player, request, "message.simukraft.build_box.structure_not_found");
            return;
        }

        var building = BuildingCatalog.findBuilding(request.category(), request.buildingFile()).orElse(null);
        if (building == null) {
            reject(player, request, "message.simukraft.build_box.structure_not_found");
            return;
        }
        if (building.unlockLevel() > city.cityLevel()) {
            reject(player, request, "message.simukraft.build_box.level_locked", building.unlockLevel());
            return;
        }
        var structure = BuildingStructureService.loadStructure(building).orElse(null);
        if (structure == null) {
            reject(player, request, "message.simukraft.build_box.structure_not_found");
            return;
        }
        long price = ConstructionSite.priceCents(structure.amount());
        if (!structure.sha256().equals(request.structureHash()) || price != request.priceCents()) {
            reject(player, request, "message.simukraft.building_packages.preview_changed");
            return;
        }
        var planned = BuildingStructureService.resolvePlacedBlocks(structure, request.origin(), rotation);
        if (!validSite(level, ledger, city, request.origin(), planned)) {
            reject(player, request, "message.simukraft.construction.outside_city");
            return;
        }
        BoundingBox bounds = bounds(planned);
        if (!DistrictPanel.canBuild(level, city, player.getUUID(), request.origin())
                || !DistrictPanel.canCoverBlocks(player, city, planned)) {
            reject(player, request, "message.simukraft.build_box.no_permission");
            return;
        }
        boolean overlaps = city.constructionJobs().stream().filter(other -> other != job && other.site() != null
                        && other.phase() != ConstructionPhase.COMPLETE)
                .anyMatch(other -> overlaps(other.site(), bounds));
        if (overlaps) {
            reject(player, request, "message.simukraft.construction.worksite_overlap");
            return;
        }

        long balance = Math.round(city.funds() * 100);
        if (!request.acceptShortfall() && price > balance) {
            send(player, new Reply(request.id(), Result.SHORTFALL, price, balance, Component.empty()));
            return;
        }
        var proposed = new ConstructionSite(UUID.randomUUID(), job.worker(), box,
                building.category(), building.metaFileName(), structure.structureFileName(), structure.displayName(),
                request.origin(), rotation, request.replaceWithAir(), price, structure.blockCount(), structure.sha256());
        if (!city.hasPermission(player.getUUID(), CityPermissionLevel.OFFICIAL) && !structure.entities().isEmpty()) {
            var decor = ConstructionDecorations.prepare(level, ledger, city, proposed, structure);
            if (decor.isEmpty() || decor.get().stream().anyMatch(entry -> !DistrictPanel.canCover(player, city,
                    ConstructionDecorations.corner(entry.entity(), false), ConstructionDecorations.corner(entry.entity(), true)))) {
                reject(player, request, "message.simukraft.build_box.no_permission");
                return;
            }
        }
        // Even a queued order with zero entries may belong to a different district.
        if (!DistrictPanel.canRelease(player, city, box)) {
            reject(player, request, "message.simukraft.build_box.no_permission");
            return;
        }
        var site = ledger.queueConstruction(city, proposed);
        if (site == null) {
            reject(player, request, "message.simukraft.fabric.construction.in_progress");
            return;
        }
        Component message = Component.translatable("message.simukraft.fabric.construction.queued", structure.displayName());
        send(player, new Reply(request.id(), Result.QUEUED, price, balance, message));
        player.sendOverlayMessage(message);
    }

    private static boolean overlaps(ConstructionSite other, BoundingBox bounds) {
        var structure = BuildingStructureService.loadStructure(other.category(), other.buildingFile()).orElse(null);
        if (structure == null || !structure.sha256().equals(other.structureHash())
                || !structure.structureFileName().equals(other.structureFile()) || structure.blockCount() != other.totalBlocks()) {
            return false;
        }
        var otherBlocks = BuildingStructureService.resolvePlacedBlocks(structure, other.origin(), other.rotationDegrees());
        return bounds.intersects(bounds(otherBlocks));
    }

    private static BoundingBox bounds(List<BuildingBlockData> blocks) {
        return BoundingBox.encapsulatingPositions(blocks.stream().map(BuildingBlockData::relativePos).toList()).orElseThrow();
    }

    private static boolean validSite(ServerLevel level, CityLedger ledger, CityData city, BlockPos origin, List<BuildingBlockData> blocks) {
        if (blocks.isEmpty() || !level.getWorldBorder().isWithinBounds(origin) || level.isOutsideBuildHeight(origin)) {
            return false;
        }
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (var block : blocks) {
            BlockPos pos = block.relativePos();
            if (level.isOutsideBuildHeight(pos) || !level.getWorldBorder().isWithinBounds(pos)) {
                return false;
            }
            int x = pos.getX() >> 4;
            int z = pos.getZ() >> 4;
            minX = Math.min(minX, x);
            minZ = Math.min(minZ, z);
            maxX = Math.max(maxX, x);
            maxZ = Math.max(maxZ, z);
        }
        long coveredChunks = (maxX - (long) minX + 1) * (maxZ - (long) minZ + 1);
        if (coveredChunks > city.claimedChunkCount()) {
            return false;
        }
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!ledger.canConstructInOwnedChunk(city, x, z)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static void reject(ServerPlayer player, Request request, String key, Object... args) {
        send(player, new Reply(request.id(), Result.REJECTED, 0, 0, Component.translatable(key, args)));
    }

    private static void send(ServerPlayer player, Reply reply) {
        if (ServerPlayNetworking.canSend(player, Reply.TYPE)) {
            ServerPlayNetworking.send(player, reply);
        }
    }

    enum Result { REJECTED, SHORTFALL, QUEUED }

    record Request(UUID id, BlockPos box, String category, String buildingFile, BlockPos origin,
                   int rotation, boolean replaceWithAir, boolean acceptShortfall,
                   String structureHash, long priceCents) implements CustomPacketPayload {
        static final Type<Request> TYPE = new Type<>(Identifier.fromNamespaceAndPath("simukraft", "build_box_start_construction_v2"));
        static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(
                (buffer, request) -> {
                    buffer.writeUUID(request.id());
                    buffer.writeBlockPos(request.box());
                    buffer.writeUtf(request.category(), 32);
                    buffer.writeUtf(request.buildingFile(), 256);
                    buffer.writeBlockPos(request.origin());
                    buffer.writeVarInt(request.rotation());
                    buffer.writeBoolean(request.replaceWithAir());
                    buffer.writeBoolean(request.acceptShortfall());
                    buffer.writeUtf(request.structureHash(), 64);
                    buffer.writeVarLong(request.priceCents());
                },
                buffer -> new Request(buffer.readUUID(), buffer.readBlockPos(), buffer.readUtf(32), buffer.readUtf(256),
                        buffer.readBlockPos(), buffer.readVarInt(), buffer.readBoolean(), buffer.readBoolean(),
                        buffer.readUtf(64), buffer.readVarLong()));

        @Override
        public Type<Request> type() { return TYPE; }
    }

    record Reply(UUID id, Result result, long priceCents, long balanceCents, Component message) implements CustomPacketPayload {
        static final Type<Reply> TYPE = new Type<>(Identifier.fromNamespaceAndPath("simukraft", "build_box_construction_reply"));
        static final StreamCodec<RegistryFriendlyByteBuf, Reply> CODEC = StreamCodec.of(
                (buffer, reply) -> {
                    buffer.writeUUID(reply.id());
                    buffer.writeEnum(reply.result());
                    buffer.writeVarLong(reply.priceCents());
                    buffer.writeVarLong(reply.balanceCents());
                    ComponentSerialization.STREAM_CODEC.encode(buffer, reply.message());
                },
                buffer -> new Reply(buffer.readUUID(), buffer.readEnum(Result.class), buffer.readVarLong(),
                        buffer.readVarLong(), ComponentSerialization.STREAM_CODEC.decode(buffer)));

        @Override
        public Type<Reply> type() { return TYPE; }
    }
}
