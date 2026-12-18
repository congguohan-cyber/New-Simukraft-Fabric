package common.cn.nsimu.simukraft.fabric;

import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

public final class CitizenVoiceTest {
    public static void main(String[] args) throws Exception {
        try (var input = CitizenVoiceTest.class.getResourceAsStream("/assets/simukraft/sounds.json")) {
            var events = JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
            assert events.keySet().stream().noneMatch(name -> name.startsWith("npc."));
            assert !events.toString().contains("simukraft:npc/");
            assert events.has("ui.city_core.open") && events.has("construction.complete") && events.has("music.first_dream");
        }
        System.out.println("SIMUKRAFT_NO_NPC_VOICE_PASSED");
    }
}
