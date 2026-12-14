package common.cn.nsimu.simukraft.fabric;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import common.cn.nsimu.simukraft.building.BuildingPackageCatalog;
import java.util.Locale;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

final class BuildingPackageControls {
    static final String TEXT = "gui.simukraft.building_packages";
    static final int ISSUE_LIMIT = 3;

    private BuildingPackageControls() {}

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return Commands.literal("reload").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(Commands.literal("buildings").executes(context -> reload(context.getSource())));
    }

    private static int reload(CommandSourceStack source) {
        var result = BuildingPackageCatalog.reload(BuildingPackageCatalog.rootDirectory());
        source.sendSuccess(() -> summary(result), false);
        for (var issue : result.issues().stream().limit(ISSUE_LIMIT).toList()) source.sendFailure(issueText(issue));
        int extra = result.issues().size() - ISSUE_LIMIT;
        if (extra > 0) source.sendFailure(Component.translatable(TEXT + ".more", extra));
        return result.issues().stream().anyMatch(issue -> issue.kind() == BuildingPackageCatalog.IssueKind.ROOT_UNREADABLE) ? 0 : 1;
    }

    static Component summary(BuildingPackageCatalog.CatalogSnapshot result) {
        return Component.translatable(TEXT + ".summary", result.packages().size(), result.totalBuildings());
    }

    static Component issueText(BuildingPackageCatalog.PackageIssue issue) {
        return Component.translatable(TEXT + "." + issue.kind().name().toLowerCase(Locale.ROOT), issue.file(), issue.entry());
    }
}
