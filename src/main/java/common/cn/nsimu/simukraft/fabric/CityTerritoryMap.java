package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;

final class CityTerritoryMap {
    static final String TITLE = "gui.simukraft.territory.map";
    static final int SIDE = 15;
    static final int RADIUS = SIDE / 2;

    private CityTerritoryMap() {}

    static void register() {
        PayloadTypeRegistry.clientboundPlay().register(Snapshot.TYPE, Snapshot.CODEC);
    }

    static boolean canOpen(ServerPlayer player) {
        return ServerPlayNetworking.canSend(player, Snapshot.TYPE);
    }

    static boolean open(ServerPlayer player, CityData city, ChunkPos center) {
        if (!canOpen(player)) return false;
        if (!center.isValid()) {
            player.sendSystemMessage(Component.translatable("message.simukraft.territory.outside_world"));
            return false;
        }
        var level = player.level();
        var border = level.getWorldBorder();
        var ledger = CityLedger.get(level);
        var core = ChunkPos.containing(city.cityCorePos());
        byte[] cells = new byte[SIDE * SIDE];
        for (int row = 0; row < SIDE; row++) {
            for (int column = 0; column < SIDE; column++) {
                var chunk = new ChunkPos(center.x() - RADIUS + column, center.z() - RADIUS + row);
                Cell type;
                if (!chunk.isValid() || !border.isWithinBounds(chunk)) type = Cell.OUTSIDE;
                else if (chunk.equals(core)) type = Cell.CORE;
                else if (ledger.canConstructInOwnedChunk(city, chunk.x(), chunk.z())) type = Cell.OWNED;
                else if (ledger.isClaimed(city.dimensionId(), chunk.x(), chunk.z())) type = Cell.OTHER;
                else type = Cell.UNCLAIMED;
                cells[row * SIDE + column] = (byte) type.ordinal();
            }
        }
        ServerPlayNetworking.send(player, new Snapshot(city.cityCorePos(), center.x(), center.z(), cells));
        return true;
    }

    static String command(BlockPos core, ChunkPos center) {
        return CityTerritoryPanel.coordinates(core) + " batch map " + center.x() + " " + center.z();
    }

    enum Cell { UNCLAIMED, OWNED, OTHER, CORE, OUTSIDE }

    record Snapshot(BlockPos core, int centerX, int centerZ, byte[] cells) implements CustomPacketPayload {
        static final Type<Snapshot> TYPE = new Type<>(Identifier.fromNamespaceAndPath("simukraft", "territory_map"));
        static final StreamCodec<RegistryFriendlyByteBuf, Snapshot> CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, Snapshot::core, ByteBufCodecs.VAR_INT, Snapshot::centerX,
                ByteBufCodecs.VAR_INT, Snapshot::centerZ, ByteBufCodecs.byteArray(SIDE * SIDE),
                Snapshot::cells, Snapshot::new);
        private static final Cell[] CELL_TYPES = Cell.values();

        Snapshot {
            if (cells.length != SIDE * SIDE || !ChunkPos.isValid(centerX, centerZ)) {
                throw new IllegalArgumentException("Invalid city map dimensions or center");
            }
            cells = cells.clone();
        }

        Cell cell(int column, int row) {
            int type = Byte.toUnsignedInt(cells[row * SIDE + column]);
            return type < CELL_TYPES.length ? CELL_TYPES[type] : Cell.OUTSIDE;
        }

        ChunkPos chunk(int column, int row) {
            return new ChunkPos(centerX - RADIUS + column, centerZ - RADIUS + row);
        }

        @Override
        public Type<Snapshot> type() { return TYPE; }
    }
}
