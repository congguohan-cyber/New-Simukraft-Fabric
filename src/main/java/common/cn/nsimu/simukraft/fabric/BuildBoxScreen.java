package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.building.BuildingCatalog;
import common.cn.nsimu.simukraft.building.BuildingMetadataReader;
import common.cn.nsimu.simukraft.building.BuildingPackageCatalog;
import common.cn.nsimu.simukraft.building.BuildingStructureService;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

final class BuildBoxScreen extends Screen {
    private static final int PANEL = 0xF0212529;
    private static final int INSET = 0xFF16191C;
    private static final int WHITE = 0xFFF4F0E8;
    private static final int SECONDARY = 0xFFB7BFC7;
    private static final int LOCKED = 0xFFFFCB71;
    private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:\\.\\d+)?");

    private BuildBoxNetwork.State state;
    private View view = View.WORKPLACE;
    private String category = "";
    private String query = "";
    private int page;
    private int candidatePage;
    private boolean descending;
    private Sort sort = Sort.NAME;
    private final List<Button> entries = new ArrayList<>();
    private BuildingCatalog.BuildingDefinition selected;
    private Button previewButton, favoriteButton;
    private Component previewError;
    private int left;
    private int top;
    private int panelWidth;
    private int panelHeight;
    private int listWidth;
    private int pages;
    private int resultCount;

    BuildBoxScreen(BuildBoxNetwork.State state) {
        super(Component.translatable("gui.build_box.title"));
        this.state = state;
    }

    void refresh(BuildBoxNetwork.State value) {
        if (!state.pos().equals(value.pos())) {
            return;
        }
        state = value;
        show(View.WORKPLACE);
    }

    @Override
    protected void init() {
        panelWidth = Math.min(width - 20, 474);
        panelHeight = Math.min(height - 16, view == View.CATALOG ? 312 : view == View.CANDIDATES ? 222 : 176);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        entries.clear();
        previewButton = null;
        switch (view) {
            case WORKPLACE -> initWorkplace();
            case CANDIDATES -> initCandidates();
            case CONFIRM_FIRE -> button(left + 20, top + 54, panelWidth - 40, Component.translatable("gui.build_box.fire_employee"),
                    () -> changeEmployment(Optional.empty()));
            case CATEGORIES -> initCategories();
            case CATALOG -> initCatalog();
        }
        button(left + 12, top + panelHeight - 28, 74, Component.translatable(view == View.WORKPLACE ? "gui.button.done" : "gui.button.back"),
                this::goBack);
        if (view == View.WORKPLACE || view == View.CATEGORIES) {
            button(left + panelWidth - 116, top + panelHeight - 28, 104, Component.translatable(BuildingPackageControls.TEXT),
                    () -> minecraft.setScreen(new BuildingPackagesScreen(this)));
        }
    }

    private void initWorkplace() {
        int rowWidth = panelWidth - 28;
        int columnWidth = (rowWidth - 16) / 3;
        int y = top + 64;
        button(left + 14, y, columnWidth, Component.translatable("gui.build_box.hire_builder"),
                () -> {
                    candidatePage = 0;
                    show(View.CANDIDATES);
                }).active = state.canHire();
        button(left + 22 + columnWidth, y, columnWidth, Component.translatable("gui.build_box.select_building"),
                () -> show(View.CATEGORIES)).active = state.assigned();
        button(left + 30 + columnWidth * 2, y, columnWidth, Component.translatable("gui.build_box.fire_employee"),
                () -> show(View.CONFIRM_FIRE)).active = state.canFire();
        if (state.canFire() && state.needsMaterials()) {
            button(left + 14, y + 54, rowWidth, WorksPanel.text("shortage"), () -> tools("shortage 0"));
        }
        button(left+14,y+29,(rowWidth-8)/2,WorksPanel.text("plan"),() -> tools("plan")).active = state.canFire();
        button(left+18+rowWidth/2,y+29,(rowWidth-8)/2,WorksPanel.text("list"),() -> tools("list 0"));
    }

    private void tools(String action) {
        if (minecraft.player == null) return;
        onClose();
        minecraft.player.connection.sendCommand(WorksPanel.prefix(state.pos())+action);
    }

    private void initCandidates() {
        int rows = Math.max(1, (panelHeight - 73) / 23);
        int start = candidatePage * rows;
        int count = state.candidates().size();
        for (int index = start; index < Math.min(start + rows, count); index++) {
            var candidate = state.candidates().get(index);
            button(left + 20, top + 37 + 23 * (index - start), panelWidth - 40, candidate.label(),
                    () -> changeEmployment(Optional.of(candidate.worker())));
        }
        if (count > rows) {
            int bottom = top + panelHeight - 28;
            button(left + 104, bottom, 34, Component.literal("‹"), () -> {
                candidatePage--;
                rebuildWidgets();
            }).active = start > 0;
            button(left + 142, bottom, 34, Component.literal("›"), () -> {
                candidatePage++;
                rebuildWidgets();
            }).active = start + rows < count;
        }
    }

    private void initCategories() {
        int buttonWidth = (panelWidth - 48) / 3;
        var categories = new ArrayList<>(BuildingPackageCatalog.categories());
        categories.add("favorites");
        for (int i = 0; i < categories.size(); i++) {
            String name = categories.get(i);
            button(left + 16 + (buttonWidth + 8) * (i % 3), top + 55 + 28 * (i / 3), buttonWidth, categoryName(name), () -> {
                category = name;
                query = "";
                page = 0;
                selected = null;
                previewError = null;
                show(View.CATALOG);
            });
        }
    }

    private void initCatalog() {
        listWidth = Math.max(100, (panelWidth - 24) / 2);
        var search = addRenderableWidget(new EditBox(font, left + 12, top + 30, listWidth - 2, 20,
                Component.translatable("gui.simukraft.build_box.search")));
        search.setHint(Component.translatable("gui.simukraft.build_box.search"));
        search.setValue(query);
        search.setResponder(value -> {
            query = value;
            page = 0;
            updateEntries();
        });
        int available = panelWidth - listWidth - 24;
        button(left + listWidth + 16, top + 30, available * 2 / 3 - 3,
                Component.translatable("gui.building_list.sort_button", sort.label()), () -> {
                    sort = Sort.values()[(sort.ordinal() + 1) % Sort.values().length];
                    page = 0;
                    rebuildWidgets();
                });
        button(left + listWidth + 16 + available * 2 / 3, top + 30, available / 3,
                Component.translatable(descending ? "gui.building_list.sort_desc" : "gui.building_list.sort_asc"), () -> {
                    descending = !descending;
                    page = 0;
                    rebuildWidgets();
                });
        int starWidth = Math.min(80,(panelWidth-158)/2);
        favoriteButton = button(left+panelWidth-14-starWidth*2-4,top+panelHeight-28,starWidth,WorksPanel.text("favorite"),() -> {
            if (selected == null) return;
            previewError = BlueprintFavorites.toggle(selected) ? null : WorksPanel.text("save_error");
            updateEntries();
        });
        previewButton = button(left + panelWidth - 14 - starWidth, top + panelHeight - 28, starWidth,
                Component.translatable("gui.building_confirm.preview"), this::showPreview);
        updateEntries();
    }

    private void updateEntries() {
        entries.forEach(this::removeWidget);
        entries.clear();
        String search = query.trim().toLowerCase(Locale.ROOT);
        Comparator<BuildingCatalog.BuildingDefinition> comparator = sort.comparator
                .thenComparing(BuildingCatalog.BuildingDefinition::localizedDisplayName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(BuildingCatalog.BuildingDefinition::structureFileName, String.CASE_INSENSITIVE_ORDER);
        var catalog = category.equals("favorites") ? BuildingPackageCatalog.categories().stream()
                .flatMap(c -> BuildingCatalog.listBuildings(c).stream()).filter(BlueprintFavorites::contains)
                : BuildingCatalog.listBuildings(category).stream();
        var results = catalog
                .filter(building -> search.isEmpty() || matchesSearch(building, search))
                .sorted(descending ? comparator.reversed() : comparator).toList();
        resultCount = results.size();
        int perPage = Math.max(1, Math.min(12, (panelHeight - 111) / 22));
        pages = Math.max(1, (resultCount + perPage - 1) / perPage);
        page = Math.clamp(page, 0, pages - 1);
        if (selected != null && !results.contains(selected)) {
            selected = null;
            previewError = null;
        }
        refreshFavorite();
        previewButton.active = selected != null && selected.unlockLevel() <= state.cityLevel();
        int end = Math.min(resultCount, (page + 1) * perPage);
        for (int index = page * perPage; index < end; index++) {
            var building = results.get(index);
            var label = Component.literal(font.plainSubstrByWidth((BlueprintFavorites.contains(building) ? "★ " : "")
                    + building.localizedDisplayName(), listWidth - 14));
            entries.add(button(left + 12, top + 61 + 22 * (index % perPage), listWidth - 2, label, () -> {
                selected = building;
                refreshFavorite();
                previewError = null;
                previewButton.active = selected.unlockLevel() <= state.cityLevel();
            }));
        }
        int bottom = top + panelHeight - 28;
        Button previous = button(left + 89, bottom, 24, Component.literal("‹"), () -> { page--; updateEntries(); });
        previous.active = page > 0;
        Button next = button(left + 116, bottom, 24, Component.literal("›"), () -> { page++; updateEntries(); });
        next.active = page + 1 < pages;
        entries.add(previous);
        entries.add(next);
    }

    private void refreshFavorite() {
        favoriteButton.active = selected != null;
        favoriteButton.setMessage(WorksPanel.text(selected != null && BlueprintFavorites.contains(selected) ? "unfavorite":"favorite"));
    }

    private void showPreview() {
        if (selected == null || selected.unlockLevel() > state.cityLevel() || minecraft.level == null || minecraft.player == null) {
            return;
        }
        var structure = BuildingStructureService.loadPreviewStructure(selected);
        if (structure.isEmpty()) {
            previewError = Component.translatable("message.simukraft.building_packages.preview_failed",
                    selected.packageName(), selected.structureFileName());
            return;
        }
        minecraft.setScreen(new BuildingPreviewScreen(this, minecraft.level, state.pos(), selected, structure.get()));
    }

    private boolean matchesSearch(BuildingCatalog.BuildingDefinition building, String search) {
        return List.of(building.localizedDisplayName(), building.displayName(), building.displayNameEn(), building.size(),
                        building.amount(), building.author(), building.metaFileName(), building.structureFileName(), category,
                        categoryName(category).getString()).stream()
                .anyMatch(value -> value.toLowerCase(Locale.ROOT).contains(search));
    }

    private void show(View next) {
        view = next;
        rebuildWidgets();
    }

    private void changeEmployment(Optional<UUID> worker) {
        if (ClientPlayNetworking.canSend(BuildBoxNetwork.SetEmployee.TYPE)) {
            ClientPlayNetworking.send(new BuildBoxNetwork.SetEmployee(state.pos(), worker));
        }
    }

    private void goBack() {
        switch (view) {
            case WORKPLACE -> onClose();
            case CANDIDATES, CATEGORIES, CONFIRM_FIRE -> show(View.WORKPLACE);
            case CATALOG -> show(View.CATEGORIES);
        }
    }

    private Button button(int x, int y, int width, Component label, Runnable action) {
        return addRenderableWidget(Button.builder(label, button -> action.run()).bounds(x, y, width, 20).build());
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void tick() {
        if (minecraft.level == null || !(minecraft.level.getBlockState(state.pos()).getBlock() instanceof BuildBoxBlock)) {
            onClose();
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0x8B101112);
        graphics.fill(left, top, left + panelWidth, top + panelHeight, PANEL);
        graphics.fill(left, top, left + panelWidth, top + 2, 0xFFD89347);
        Component heading = switch (view) {
            case WORKPLACE -> title;
            case CANDIDATES -> Component.translatable("gui.build_box.hire_builder");
            case CONFIRM_FIRE -> Component.translatable("gui.build_box.fire_employee");
            case CATEGORIES -> Component.translatable("gui.select_building.status_working");
            case CATALOG -> Component.translatable("gui.building_list.title", categoryName(category));
        };
        graphics.centeredText(font, heading, width / 2, top + 12, WHITE);
        if (view == View.WORKPLACE) {
            String site = state.siteSummary().getString();
            state.employee().ifPresent(employee ->
                    graphics.centeredText(font, employee, width / 2, top + 48, SECONDARY));
            if (site.isEmpty()) {
                graphics.centeredText(font, Component.translatable(state.assigned() ? "gui.build_box.status_working" : "gui.build_box.status_idle"),
                        width / 2, top + 36, SECONDARY);
            } else {
                int split = site.indexOf('\n');
                if (split >= 0) {
                    graphics.centeredText(font, font.plainSubstrByWidth(site.substring(0, split), panelWidth - 24),
                            width / 2, top + 24, WHITE);
                    site = site.substring(split + 1);
                }
                graphics.centeredText(font, font.plainSubstrByWidth(site, panelWidth - 24), width / 2, top + 36, LOCKED);
            }
        } else if (view == View.CATALOG) {
            renderDetails(graphics, left + listWidth + 16);
            String count = (page + 1) + "/" + pages + "   " + Component.translatable("gui.building_list.status", resultCount).getString();
            graphics.text(font, font.plainSubstrByWidth(count,Math.max(0,panelWidth-332)),left+147,top+panelHeight-22,SECONDARY);
        }
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    private void renderDetails(GuiGraphicsExtractor graphics, int x) {
        int right = left + panelWidth - 12;
        int y = top + 61;
        graphics.fill(x, y, right, top + panelHeight - 38, INSET);
        if (selected == null) {
            return;
        }
        int textWidth = right - x - 14;
        int textX = x + 7;
        for (Component value : List.of(Component.literal(selected.localizedDisplayName()),
                Component.translatable("gui.simukraft.build_box.price", selected.amount()),
                Component.translatable("gui.simukraft.build_box.size", selected.size()),
                Component.translatable("gui.simukraft.build_box.author", selected.author()))) {
            graphics.text(font, font.plainSubstrByWidth(value.getString(), textWidth), textX, y += 15, WHITE);
        }
        if (selected.unlockLevel() > state.cityLevel()) {
            graphics.text(font, Component.translatable("gui.simukraft.build_box.locked", selected.unlockLevel()), textX, y += 15, LOCKED);
        }
        y += 14;
        for (var line : font.split(Component.literal(selected.localizedDescription()), textWidth)) {
            if (y > top + panelHeight - (previewError == null ? 54 : 85)) {
                break;
            }
            graphics.text(font, line, textX, y, SECONDARY);
            y += font.lineHeight + 1;
        }
        if (previewError != null) {
            var lines = font.split(previewError, textWidth);
            int messageY = top + panelHeight - 43 - Math.min(2, lines.size()) * (font.lineHeight + 1);
            for (var line : lines.stream().limit(2).toList()) {
                graphics.text(font, line, textX, messageY, LOCKED);
                messageY += font.lineHeight + 1;
            }
        }
    }

    private static Component categoryName(String category) {
        if (category.equals("favorites")) return WorksPanel.text("favorites");
        return Component.translatable("gui.category." + (category.equals("industry") ? "industrial" : category));
    }

    private static double price(BuildingCatalog.BuildingDefinition building) {
        var match = NUMBER.matcher(building.amount().replace(",", ""));
        return match.find() ? Double.parseDouble(match.group()) : 0;
    }

    private static long volume(BuildingCatalog.BuildingDefinition building) {
        var size = BuildingMetadataReader.parseSize(building.size());
        return (long) size.getX() * size.getY() * size.getZ();
    }

    private enum View { WORKPLACE, CANDIDATES, CONFIRM_FIRE, CATEGORIES, CATALOG }

    private enum Sort {
        NAME(Comparator.comparing(BuildingCatalog.BuildingDefinition::localizedDisplayName, String.CASE_INSENSITIVE_ORDER)),
        PRICE(Comparator.comparingDouble(BuildBoxScreen::price)),
        SIZE(Comparator.comparingLong(BuildBoxScreen::volume)),
        AUTHOR(Comparator.comparing(BuildingCatalog.BuildingDefinition::author, String.CASE_INSENSITIVE_ORDER));

        private final Comparator<BuildingCatalog.BuildingDefinition> comparator;

        Sort(Comparator<BuildingCatalog.BuildingDefinition> comparator) {
            this.comparator = comparator;
        }

        Component label() {
            return Component.translatable("gui.building_list.sort." + name().toLowerCase(Locale.ROOT));
        }
    }
}
