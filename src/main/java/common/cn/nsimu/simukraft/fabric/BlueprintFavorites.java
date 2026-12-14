package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.building.BuildingCatalog.BuildingDefinition;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.loader.api.FabricLoader;

/** Local client preferences, shared across worlds in the same instance. */
final class BlueprintFavorites {
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("simukraft-favorites.txt");
    private static final Set<String> keys = new TreeSet<>();
    private static boolean loaded;

    private BlueprintFavorites() {}
    private static String key(BuildingDefinition def) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                (def.packageName()+"\n"+def.category()+"\n"+def.metaFileName()).getBytes(StandardCharsets.UTF_8));
    }

    private static void load() throws IOException {
        if (!loaded) {
            if (Files.exists(FILE)) keys.addAll(Files.readAllLines(FILE));
            loaded = true;
        }
    }

    static boolean contains(BuildingDefinition def) {
        try { load(); return keys.contains(key(def)); }
        catch (IOException ex) { return false; }
    }

    static boolean toggle(BuildingDefinition def) {
        Path temporary = null;
        try {
            load();
            var updated = new TreeSet<>(keys);
            String id = key(def);
            if (!updated.remove(id)) updated.add(id);
            Files.createDirectories(FILE.getParent());
            temporary = Files.createTempFile(FILE.getParent(),"simukraft-favorites-",".tmp");
            Files.write(temporary,updated);
            try { Files.move(temporary,FILE,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException ex) { Files.move(temporary,FILE,StandardCopyOption.REPLACE_EXISTING); }
            keys.clear();
            keys.addAll(updated);
            return true;
        } catch (IOException ex) {
            if (temporary != null) try { Files.deleteIfExists(temporary); } catch (IOException ignored) {}
            return false;
        }
    }
}
