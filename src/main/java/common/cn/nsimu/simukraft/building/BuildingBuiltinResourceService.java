package common.cn.nsimu.simukraft.building;


import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class BuildingBuiltinResourceService {
    private static final String RESOURCE_PATH = "assets/simukraft/building/" + BuildingPackageCatalog.OFFICIAL_PACKAGE_NAME;
    private static final Set<String> COPIED_ROOTS = ConcurrentHashMap.newKeySet();

    private BuildingBuiltinResourceService() {
    }

    /**
     * ensureCopied: 将官方建筑 zip 原样复制到建筑包目录，已存在时不覆盖。
     */
    public static void ensureCopied(Path rootDirectory) {
        if (rootDirectory == null) {
            return;
        }
        Path normalizedRoot = rootDirectory.toAbsolutePath().normalize();
        String rootKey = normalizedRoot.toString().toLowerCase(Locale.ROOT);
        if (COPIED_ROOTS.contains(rootKey)) {
            return;
        }
        synchronized (BuildingBuiltinResourceService.class) {
            if (COPIED_ROOTS.contains(rootKey)) {
                return;
            }
            try {
                if (copyOfficialPackage(normalizedRoot)) {
                    COPIED_ROOTS.add(rootKey);
                }
            } catch (RuntimeException exception) {
                BuildingPackageCatalog.LOGGER.error("Simukraft: Failed to copy official building package into {}", normalizedRoot, exception);
            }
        }
    }

    /**
     * clearCache: 清理已复制目录标记，测试和重载时允许重新检查官方包。
     */
    public static void clearCache() {
        COPIED_ROOTS.clear();
    }

    private static boolean copyOfficialPackage(Path rootDirectory) {
        try {
            Files.createDirectories(rootDirectory);
        } catch (IOException exception) {
            BuildingPackageCatalog.LOGGER.error("Simukraft: Failed to create building package directory {}", rootDirectory, exception);
            return false;
        }
        Path target = officialTarget(rootDirectory);
        if (target == null) {
            return false;
        }
        if (Files.isRegularFile(target)) {
            BuildingPackageCatalog.LOGGER.info("Simukraft: Kept existing official building package {}", target);
            return true;
        }
        try (InputStream inputStream = openResource()) {
            if (inputStream == null) {
                BuildingPackageCatalog.LOGGER.warn("Simukraft: Missing built-in official building package {}", RESOURCE_PATH);
                return false;
            }
            Files.copy(inputStream, target);
            BuildingPackageCatalog.LOGGER.info("Simukraft: Copied official building package to {}", target);
            return true;
        } catch (IOException exception) {
            BuildingPackageCatalog.LOGGER.error("Simukraft: Failed to copy official building package to {}", target, exception);
            return false;
        }
    }

    private static InputStream openResource() {
        ClassLoader classLoader = BuildingBuiltinResourceService.class.getClassLoader();
        return classLoader == null
                ? ClassLoader.getSystemResourceAsStream(RESOURCE_PATH)
                : classLoader.getResourceAsStream(RESOURCE_PATH);
    }

    private static Path officialTarget(Path rootDirectory) {
        Path target = rootDirectory.resolve(BuildingPackageCatalog.OFFICIAL_PACKAGE_NAME).normalize();
        if (!target.startsWith(rootDirectory)) {
            BuildingPackageCatalog.LOGGER.error("Simukraft: Refused unsafe official building package path {}", target);
            return null;
        }
        return target;
    }
}
