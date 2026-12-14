package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.CityPermissionLevel;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

/** Only the server knows the current permissions, funds and outstanding work. */
final class CityHudNetwork {
    private CityHudNetwork() {}
    private static final int MAX_MARKERS = 256;
    private static final Map<ServerPlayer, State> LAST = new WeakHashMap<>();

    record State(int day, int worldPopulation, String cityName, String district, String permission,
                 String funds, int population, int unread, BlockPos core, String status,
                 List<BlockPos> buildings) implements CustomPacketPayload {
        static final Type<State> TYPE = new Type<>(Identifier.fromNamespaceAndPath("simukraft","city_hud"));
        static final StreamCodec<RegistryFriendlyByteBuf,State> CODEC = StreamCodec.of(State::encode, State::decode);
        public Type<State> type() { return TYPE; }

        private static void encode(RegistryFriendlyByteBuf b, State s) {
            b.writeVarInt(s.day);
            b.writeVarInt(s.worldPopulation);
            b.writeUtf(s.cityName);
            b.writeUtf(s.district);
            b.writeUtf(s.permission);
            b.writeUtf(s.funds);
            b.writeVarInt(s.population);
            b.writeVarInt(s.unread);
            b.writeBlockPos(s.core);
            b.writeUtf(s.status);
            b.writeVarInt(s.buildings.size());
            s.buildings.forEach(b::writeBlockPos);
        }

        private static State decode(RegistryFriendlyByteBuf b) {
            int day = b.readVarInt(), world = b.readVarInt();
            var city = b.readUtf();
            var district = b.readUtf();
            var role = b.readUtf();
            var funds = b.readUtf();
            int population = b.readVarInt(), alerts = b.readVarInt();
            var core = b.readBlockPos();
            var status = b.readUtf();
            int n = b.readVarInt();
            if (n < 0 || n > MAX_MARKERS) throw new IllegalArgumentException("Invalid building count");
            var buildings = new java.util.ArrayList<BlockPos>(n);
            for (int i=0; i<n; i++) buildings.add(b.readBlockPos());
            return new State(day,world,city,district,role,funds,population,alerts,core,status,List.copyOf(buildings));
        }
    }

    static void register() {
        PayloadTypeRegistry.clientboundPlay().register(State.TYPE, State.CODEC);
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % 20 != 0 || server.getPlayerList().getPlayers().isEmpty()) return;
            var ledger = CityLedger.get(server.overworld());
            int population = 0;
            for (var world : server.getAllLevels())
                for (var city : ledger.citiesIn(world.dimension().identifier().toString())) population += city.population();
            for (var player : server.getPlayerList().getPlayers()) {
                if (!ServerPlayNetworking.canSend(player,State.TYPE)) continue;
                var current = snapshot(player, population);
                if (!current.equals(LAST.put(player,current))) ServerPlayNetworking.send(player,current);
            }
        });
    }

    static State snapshot(ServerPlayer player, int worldPopulation) {
        var level = player.level();
        var ledger = CityLedger.get(level);
        int day = (int)Math.max(1, level.getOverworldClockTime() / 24000L + 1);
        var pos = player.blockPosition();
        var id = player.getUUID();
        var cities = ledger.citiesIn(level.dimension().identifier().toString());
        CityData city = cities.stream().filter(c -> ledger.canConstructInOwnedChunk(c,pos.getX()>>4,pos.getZ()>>4))
                .findFirst().orElse(null);
        if (city == null) return new State(day,worldPopulation,"","","","",0,0,BlockPos.ZERO,"",List.of());
        var district = city.districtAt(pos);
        var area = district == null ? "" : district.name();
        var role = city.member(id).map(m -> switch(m.permissionLevel()) {
            case MAYOR -> "市长";
            case OFFICIAL -> "官员";
            case CITIZEN -> "市民";
        }).orElse("访客");
        if (district != null && district.role(id) != null)
            role += "·" + switch(district.role(id)) {
                case MAYOR -> "区长";
                case OFFICIAL -> "区官";
                case RESIDENT -> "区民";
            };
        boolean official = city.hasPermission(id,CityPermissionLevel.OFFICIAL);
        if (!official) return new State(day,worldPopulation,city.cityName(),area,role,"—",city.population(),
                0,BlockPos.ZERO,"",List.of());
        int care = 0, waiting = 0, working = 0;
        for (var person : city.people()) if (city.life(person).needsCare()) care++;
        for (var job : city.constructionJobs()) {
            if (job.site() == null) continue;
            switch(job.phase()) {
                case COMPLETE, RESTING -> {}
                case WORKING, FINISHING, QUEUED -> working++;
                default -> waiting++;
            }
        }
        var status = "施工 " + working + "  停工 " + waiting + "  需照护 " + care;
        var markers = city.buildings().stream().map(s -> s.origin())
                .filter(p -> pos.closerThan(p,192) && level.hasChunkAt(p)).distinct().limit(MAX_MARKERS).toList();
        return new State(day,worldPopulation,city.cityName(),area,role,BankService.amount(BankService.balance(city)),
                city.population(),care+waiting,city.cityCorePos(),status,markers);
    }
}
