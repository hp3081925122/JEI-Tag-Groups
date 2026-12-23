package com.jei_tag_groups.client.config;

import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.ingredients.IIngredientSupplier;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.recipe.vanilla.IJeiAnvilRecipe;
import mezz.jei.gui.recipes.IRecipeLayoutWithButtons;
import mezz.jei.gui.recipes.RecipeGuiLayouts;
import mezz.jei.gui.recipes.layouts.IRecipeLayoutList;
import mezz.jei.gui.recipes.lookups.IFocusedRecipes;
import mezz.jei.gui.recipes.lookups.ILookupState;
import mezz.jei.gui.recipes.lookups.StaticFocusedRecipes;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

public final class RecipeGroupManager {
    private static final int CAROUSEL_INTERVAL_TICKS = 40;
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    private static volatile List<TagGroupConfig.RecipeGroupDefinition> definitions = List.of();
    private static final RecipeMatchCache matchCache = new RecipeMatchCache();
    private static IFocusedRecipes<?> cachedSource;
    private static IFocusedRecipes<?> cachedResult;
    private static final Map<TagGroupConfig.RecipeGroupDefinition, List<Integer>> matchingIndexes = new LinkedHashMap<>();
    private static final Map<Object, List<TagGroupConfig.RecipeGroupDefinition>> groupsByRecipe = new IdentityHashMap<>();
    private static final Map<Object, IFocusedRecipes<?>> cyclesByRecipe = new IdentityHashMap<>();
    private static final Map<Integer, IRecipeLayoutList> visibleCycles = new HashMap<>();
    private static final Map<IRecipeLayoutDrawable<?>, List<TagGroupConfig.RecipeGroupDefinition>> groupsByLayout = new IdentityHashMap<>();
    private static final Map<IRecipeCategory<?>, Set<TagGroupConfig.RecipeGroupDefinition>> collapsibleGroupsByCategory = new IdentityHashMap<>();
    private static List<IRecipeLayoutWithButtons<?>> activeLayouts = List.of();
    private static IRecipeManager recipeManager;
    private static boolean jeiRuntimeAvailable;
    private static final Set<TagGroupConfig.RecipeGroupDefinition> expandedGroups = new LinkedHashSet<>();
    private static int carouselTicks;
    private static int carouselOffset;
    private static long revision;
    private static IRecipeLayoutDrawable<?> hoveredLayout;
    private static IRecipeCategory<?> pendingCategory;
    private static Object pendingRecipe;
    private static boolean pendingExpand;

    private RecipeGroupManager() {
    }

    // 保存配方折叠配置并清空当前页面缓存。
    public static synchronized void setDefinitions(List<TagGroupConfig.RecipeGroupDefinition> newDefinitions) {
        definitions = List.copyOf(newDefinitions);
        clearRecipeCache();
        collapsibleGroupsByCategory.clear();
        expandedGroups.clear();
        revision++;
    }

    // 记录当前 JEI 配方管理器，供单类别配方页面创建临时布局以读取输入和输出。
    public static synchronized void setRecipeManager(IRecipeManager newRecipeManager) {
        if (recipeManager != newRecipeManager) {
            recipeManager = newRecipeManager;
            clearRecipeCache();
            collapsibleGroupsByCategory.clear();
            expandedGroups.clear();
        }
    }

    public static long revision() {
        return revision;
    }

    public static synchronized void setJeiRuntimeAvailable(boolean available) {
        if (jeiRuntimeAvailable == available) {
            return;
        }
        jeiRuntimeAvailable = available;
        clearRecipeCache();
        collapsibleGroupsByCategory.clear();
        revision++;
        LOGGER.debug("JEI recipe group runtime availability changed: available={}, revision={}", available, revision);
    }

    // 只保留当前查询，避免取消定时清缓存后长期持有历史查询和界面。
    private static void clearRecipeCache() {
        matchCache.clear();
        cachedSource = null;
        pendingCategory = null;
        pendingRecipe = null;
        matchingIndexes.clear();
        groupsByRecipe.clear();
        clearVisibleRecipes();
    }

    private static void clearVisibleRecipes() {
        cachedResult = null;
        cyclesByRecipe.clear();
        visibleCycles.clear();
        groupsByLayout.clear();
        activeLayouts = List.of();
        hoveredLayout = null;
        carouselTicks = 0;
        carouselOffset = 0;
    }

    // 只替换可见的折叠卡片，不触发 JEI 分类分页、原料浮窗和查询缓存的重置。
    public static synchronized void tickCarousel(RecipeGuiLayouts layouts, AbstractContainerMenu container) {
        if (visibleCycles.isEmpty() || ++carouselTicks < CAROUSEL_INTERVAL_TICKS) {
            return;
        }
        carouselTicks = 0;
        carouselOffset++;
        List<IRecipeLayoutWithButtons<?>> updated = new ArrayList<>(activeLayouts);
        var iterator = visibleCycles.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Integer, IRecipeLayoutList> entry = iterator.next();
            int slot = entry.getKey();
            try {
                IRecipeLayoutList cycle = entry.getValue();
                int index = Math.floorMod(carouselOffset, cycle.size());
                IRecipeLayoutWithButtons<?> replacement = cycle.subList(index, index + 1, container).get(0);
                IRecipeLayoutDrawable<?> previous = updated.get(slot).getRecipeLayout();
                Rect2i area = previous.getRectWithBorder();
                replacement.tick(container, Minecraft.getInstance().player);
                replacement.updateBounds(area.getX(), area.getY());
                registerGroups(replacement.getRecipeLayout());
                groupsByLayout.remove(previous);
                updated.set(slot, replacement);
                if (hoveredLayout == previous) {
                    hoveredLayout = replacement.getRecipeLayout();
                }
            } catch (RuntimeException exception) {
                // 第三方配方初始化失败时保留原卡片，只停用这个位置的轮播。
                iterator.remove();
                LOGGER.warn("Stopped JEI recipe carousel for slot {} after a layout error", slot, exception);
            }
        }
        if (visibleCycles.isEmpty()) {
            return;
        }
        layouts.setRecipeLayoutsWithButtons(updated);
        activeLayouts = updated;
        LOGGER.debug("Rotated visible JEI recipe cards: count={}, offset={}, revision={}", visibleCycles.size(), carouselOffset, revision);
    }

    // 按当前折叠状态返回供 JEI 分页使用的配方集合。
    public static synchronized <T> IFocusedRecipes<T> filterFocusedRecipes(IFocusedRecipes<T> source, IRecipeManager manager, IFocusGroup focuses) {
        if (definitions.isEmpty()) {
            return source;
        }

        if (!jeiRuntimeAvailable && definitions.stream().anyMatch(definition -> definition.inputItemId() != null || definition.outputItemId() != null)) {
            LOGGER.debug("Deferring recipe group layout inspection until the JEI runtime is available");
            return source;
        }

        IRecipeManager activeRecipeManager = manager == null ? recipeManager : manager;
        if (activeRecipeManager == null) {
            LOGGER.warn("Recipe group filtering skipped because the JEI recipe manager is unavailable");
            return source;
        }

        if (source == cachedSource && cachedResult != null) {
            @SuppressWarnings("unchecked")
            IFocusedRecipes<T> typedCached = (IFocusedRecipes<T>) cachedResult;
            return typedCached;
        }
        if (source != cachedSource) {
            indexRecipes(source, activeRecipeManager, focuses);
            cachedSource = source;
        }
        cyclesByRecipe.clear();
        IFocusedRecipes<T> filtered = createFilteredFocusedRecipes(source);
        cachedResult = filtered;
        return filtered;
    }

    // 同一查询只读取一次匹配条件，逐条释放临时布局，展开和收起复用匹配下标。
    private static <T> void indexRecipes(IFocusedRecipes<T> source, IRecipeManager manager, IFocusGroup focuses) {
        IRecipeCategory<T> category = source.getRecipeCategory();
        List<T> recipes = source.getRecipes();
        matchingIndexes.clear();
        groupsByRecipe.clear();
        var categoryId = category.getRecipeType().getUid();
        List<MatchRule> rules = new ArrayList<>();
        for (TagGroupConfig.RecipeGroupDefinition definition : definitions) {
            if (definition.categoryId() != null && !definition.categoryId().equals(categoryId)) {
                continue;
            }
            List<Integer> indexes = new ArrayList<>();
            matchingIndexes.put(definition, indexes);
            rules.add(new MatchRule(definition, resolveItem(definition.inputItemId()), resolveItem(definition.outputItemId()), indexes));
        }
        if (rules.isEmpty() || recipes.size() < 2) {
            matchingIndexes.clear();
            collapsibleGroupsByCategory.put(category, Set.of());
            return;
        }

        boolean needsId = rules.stream().anyMatch(rule -> rule.definition().recipeId() != null || rule.definition().recipeIdContains() != null);
        boolean needsItems = rules.stream().anyMatch(rule -> rule.definition().inputItemId() != null || rule.definition().outputItemId() != null);
        String categoryClass = category.getClass().getName();
        boolean anvil = needsItems && categoryClass.equals("mezz.jei.library.plugins.vanilla.anvil.AnvilRecipeCategory");
        boolean supplier = needsItems && focuses.isEmpty() && supportsIngredientLookup(categoryClass);
        // 自定义配方可能随焦点变化，只有确定不依赖焦点的规则才跨查询缓存。
        boolean cacheable = rules.size() <= RecipeMatchCache.MAX_RULES && (!needsItems || anvil || supplier);
        int hits = 0;
        int directReads = 0;
        int supplierReads = 0;
        int inspected = 0;
        int failed = 0;
        for (int index = 0; index < recipes.size(); index++) {
            T recipe = recipes.get(index);
            long cached = cacheable ? matchCache.get(categoryId, recipe) : RecipeMatchCache.MISS;
            if (cached != RecipeMatchCache.MISS) {
                hits++;
                while (cached != 0) {
                    rules.get(Long.numberOfTrailingZeros(cached)).indexes().add(index);
                    cached &= cached - 1;
                }
                continue;
            }
            ResourceLocation id = null;
            if (needsId) {
                try {
                    id = category.getRegistryName(recipe);
                } catch (RuntimeException ignored) {
                    // 无标识的自定义配方仍可通过输入和输出匹配。
                }
            }
            String idText = id == null ? null : id.toString();
            RecipeItems items = null;
            boolean store = cacheable;
            long matches = 0;
            for (int i = 0; i < rules.size(); i++) {
                MatchRule resolved = rules.get(i);
                TagGroupConfig.RecipeGroupDefinition rule = resolved.definition();
                if (rule.recipeId() != null && !rule.recipeId().equals(id)) {
                    continue;
                }
                if (rule.recipeIdContains() != null && (idText == null || !idText.contains(rule.recipeIdContains()))) {
                    continue;
                }
                if (rule.inputItemId() != null || rule.outputItemId() != null) {
                    if (items == null) {
                        try {
                            if (anvil && recipe instanceof IJeiAnvilRecipe data) {
                                items = anvilItems(data);
                                directReads++;
                            } else if (supplier) {
                                items = suppliedItems(manager.getRecipeIngredients(category, recipe));
                                supplierReads++;
                            }
                        } catch (RuntimeException exception) {
                            LOGGER.debug("Failed to read JEI ingredients directly, falling back to layout: category={}, recipe={}", categoryId, id, exception);
                        }
                        if (items == null) {
                            store = false;
                            inspected++;
                            try {
                                items = layoutItems(manager.createRecipeLayoutDrawable(category, recipe, focuses));
                            } catch (RuntimeException exception) {
                                if (++failed == 1) {
                                    LOGGER.warn("Failed to inspect JEI recipe: category={}, recipe={}", categoryId, id, exception);
                                }
                                items = RecipeItems.EMPTY;
                            }
                        }
                    }
                    if (rule.outputItemId() != null && !items.contains(RecipeIngredientRole.OUTPUT, resolved.output())) {
                        continue;
                    }
                    if (rule.inputItemId() != null && !items.contains(RecipeIngredientRole.INPUT, resolved.input())) {
                        continue;
                    }
                }
                resolved.indexes().add(index);
                if (store) {
                    matches |= 1L << i;
                }
            }
            if (store) {
                matchCache.put(categoryId, recipe, matches);
            }
        }
        matchingIndexes.values().removeIf(indexes -> indexes.size() < 2);
        matchingIndexes.forEach((rule, indexes) -> {
            for (int index : indexes) {
                groupsByRecipe.computeIfAbsent(recipes.get(index), ignored -> new ArrayList<>()).add(rule);
            }
        });
        collapsibleGroupsByCategory.put(category, Set.copyOf(matchingIndexes.keySet()));
        LOGGER.debug("Indexed JEI recipes: category={}, recipes={}, hits={}, direct={}, suppliers={}, layouts={}, failures={}, groups={}",
            categoryId, recipes.size(), hits, directReads, supplierReads, inspected, failed, matchingIndexes.size());
    }

    private static <T> IFocusedRecipes<T> createFilteredFocusedRecipes(IFocusedRecipes<T> source) {
        IRecipeCategory<T> category = source.getRecipeCategory();
        List<T> recipes = source.getRecipes();
        if (matchingIndexes.isEmpty()) {
            return source;
        }

        // 首个成员占据固定分页位置。重叠分组中已展开的配方保持可见，每个隐藏成员只轮播一次。
        Map<Integer, Integer> representative = new HashMap<>();
        for (Map.Entry<TagGroupConfig.RecipeGroupDefinition, List<Integer>> entry : matchingIndexes.entrySet()) {
            int first = entry.getValue().get(0);
            boolean expanded = expandedGroups.contains(entry.getKey());
            for (int index : entry.getValue()) {
                if (expanded || index == first) {
                    representative.put(index, index);
                } else {
                    representative.putIfAbsent(index, first);
                }
            }
        }

        List<T> result = new ArrayList<>();
        Map<Integer, List<T>> cycles = new HashMap<>();
        for (int index = 0; index < recipes.size(); index++) {
            int first = representative.getOrDefault(index, index);
            if (first == index) {
                result.add(recipes.get(index));
            } else {
                cycles.computeIfAbsent(first, key -> {
                    List<T> members = new ArrayList<>();
                    members.add(recipes.get(key));
                    return members;
                }).add(recipes.get(index));
            }
        }
        cycles.forEach((first, members) -> cyclesByRecipe.put(recipes.get(first), new StaticFocusedRecipes<>(category, List.copyOf(members))));
        LOGGER.debug("Filtered JEI recipe groups: category={}, sourceSize={}, resultSize={}, expandedGroups={}, cycles={}",
            category.getClass().getName(), recipes.size(), result.size(), expandedGroups.size(), cycles.size());
        return new StaticFocusedRecipes<>(category, List.copyOf(result));
    }

    private record MatchRule(TagGroupConfig.RecipeGroupDefinition definition, Item input, Item output, List<Integer> indexes) {
    }

    private static Item resolveItem(ResourceLocation id) {
        return id == null ? null : ForgeRegistries.ITEMS.getValue(id);
    }

    private interface RecipeItems {
        RecipeItems EMPTY = (role, item) -> false;

        boolean contains(RecipeIngredientRole role, Item item);
    }

    // 只允许已核对的 JEI 内置实现走轻量查询，第三方重写的同名分类仍使用真实布局。
    private static boolean supportsIngredientLookup(String categoryClass) {
        return switch (categoryClass) {
            case "mezz.jei.library.plugins.vanilla.stonecutting.StoneCuttingRecipeCategory" -> true;
            default -> false;
        };
    }

    private static RecipeItems anvilItems(IJeiAnvilRecipe recipe) {
        List<ItemStack> left = recipe.getLeftInputs();
        List<ItemStack> right = recipe.getRightInputs();
        List<ItemStack> outputs = recipe.getOutputs();
        if (left == null || right == null || outputs == null) {
            return null;
        }
        return (role, item) -> role == RecipeIngredientRole.OUTPUT
            ? containsStack(outputs, item)
            : containsStack(left, item) || containsStack(right, item);
    }

    private static boolean containsStack(List<ItemStack> stacks, Item item) {
        for (ItemStack stack : stacks) {
            if (stack != null && !stack.isEmpty() && stack.getItem() == item) {
                return true;
            }
        }
        return false;
    }

    // JEI 的轻量查询使用空焦点，若配方没有完整的输入输出则回退到实际布局。
    private static RecipeItems suppliedItems(IIngredientSupplier supplier) {
        var inputs = supplier.getIngredients(RecipeIngredientRole.INPUT);
        var outputs = supplier.getIngredients(RecipeIngredientRole.OUTPUT);
        if (inputs.isEmpty() || outputs.isEmpty()) {
            return null;
        }
        return (role, item) -> {
            var ingredients = role == RecipeIngredientRole.OUTPUT ? outputs : inputs;
            for (var ingredient : ingredients) {
                ItemStack stack = ingredient.getItemStack().orElse(null);
                if (stack != null && !stack.isEmpty() && stack.getItem() == item) {
                    return true;
                }
            }
            return false;
        };
    }

    private static RecipeItems layoutItems(Optional<? extends IRecipeLayoutDrawable<?>> layout) {
        if (layout.isEmpty()) {
            return RecipeItems.EMPTY;
        }
        IRecipeSlotsView slots = layout.get().getRecipeSlotsView();
        return (role, item) -> slots.getSlotViews(role).stream()
            .flatMap(slot -> slot.getItemStacks())
            .anyMatch(stack -> stack.getItem() == item);
    }

    // 复用 JEI 的延迟布局工厂，仅为当前页的代表配方建立轮播列表。
    public static synchronized void registerRecipeLayouts(List<IRecipeLayoutWithButtons<?>> layouts,
                                                          Function<IFocusedRecipes<?>, IRecipeLayoutList> factory) {
        groupsByLayout.clear();
        visibleCycles.clear();
        activeLayouts = List.copyOf(layouts);
        hoveredLayout = null;
        carouselTicks = 0;
        carouselOffset = 0;
        if (definitions.isEmpty()) {
            return;
        }
        for (int index = 0; index < layouts.size(); index++) {
            IRecipeLayoutDrawable<?> layout = layouts.get(index).getRecipeLayout();
            registerGroups(layout);
            IFocusedRecipes<?> cycle = cyclesByRecipe.get(layout.getRecipe());
            if (cycle != null && cycle.getRecipeCategory() == layout.getRecipeCategory()) {
                visibleCycles.put(index, factory.apply(cycle));
            }
        }
        LOGGER.debug("Registered JEI recipe cards: visible={}, grouped={}, rotating={}", layouts.size(), groupsByLayout.size(), visibleCycles.size());
    }

    private static void registerGroups(IRecipeLayoutDrawable<?> layout) {
        if (cachedSource == null || layout.getRecipeCategory() != cachedSource.getRecipeCategory()) {
            return;
        }
        List<TagGroupConfig.RecipeGroupDefinition> groups = groupsByRecipe.get(layout.getRecipe());
        if (groups != null) {
            groupsByLayout.put(layout, groups);
        }
    }

    // 记录当前页面实际绘制的布局和鼠标位置，按键只切换鼠标悬停的配方组。
    public static synchronized void setActiveRecipeLayouts(List<IRecipeLayoutWithButtons<?>> layouts, int mouseX, int mouseY) {
        // JEI 可能在绘制失败后就地替换卡片，沿用实际列表以保留它的错误处理结果。
        activeLayouts = layouts;
        IRecipeLayoutDrawable<?> previousHoveredLayout = hoveredLayout;
        hoveredLayout = null;
        for (IRecipeLayoutWithButtons<?> layoutWithButtons : layouts) {
            IRecipeLayoutDrawable<?> layout = layoutWithButtons.getRecipeLayout();
            if (layout.isMouseOver(mouseX, mouseY)) {
                hoveredLayout = layout;
                break;
            }
        }
        if (previousHoveredLayout != hoveredLayout) {
            LOGGER.debug("Recipe group hover changed: hovered={}, mouse=({}, {})",
                hoveredLayout == null ? "none" : groupsByLayout.getOrDefault(hoveredLayout, List.of()), mouseX, mouseY);
        }
    }

    // 根据点击坐标找到当前页中属于折叠组的配方卡片，没有则返回 null。
    public static synchronized IRecipeLayoutDrawable<?> findCollapsibleLayoutAt(double mouseX, double mouseY) {
        for (IRecipeLayoutWithButtons<?> layoutWithButtons : activeLayouts) {
            IRecipeLayoutDrawable<?> layout = layoutWithButtons.getRecipeLayout();
            if (layout.isMouseOver(mouseX, mouseY)) {
                return groupsByLayout.getOrDefault(layout, List.of()).isEmpty() ? null : layout;
            }
        }
        return null;
    }

    // 松开左键时再次确认卡片仍属于折叠组，然后执行切换。
    public static synchronized void toggleRecipeGroup(IRecipeLayoutDrawable<?> layout) {
        if (groupsByLayout.getOrDefault(layout, List.of()).isEmpty()) {
            LOGGER.debug("Recipe group click ignored: layout is no longer collapsible");
            return;
        }
        hoveredLayout = layout;
        toggleHoveredRecipeGroup();
    }

    // 切换鼠标悬停配方对应的折叠组，并保持 JEI 当前页码不变。
    public static synchronized void toggleHoveredRecipeGroup() {
        if (hoveredLayout == null) {
            LOGGER.debug("Recipe group toggle ignored: no hovered recipe layout");
            return;
        }

        List<TagGroupConfig.RecipeGroupDefinition> matchingGroups = groupsByLayout.get(hoveredLayout);
        if (matchingGroups == null || matchingGroups.isEmpty()) {
            LOGGER.debug("Recipe group toggle ignored: hovered layout has no collapsible group");
            return;
        }

        boolean expand = matchingGroups.stream().anyMatch(definition -> !expandedGroups.contains(definition));
        if (expand) {
            expandedGroups.addAll(matchingGroups);
        } else {
            expandedGroups.removeAll(matchingGroups);
        }
        pendingCategory = hoveredLayout.getRecipeCategory();
        pendingRecipe = hoveredLayout.getRecipe();
        if (!expand && cachedSource != null) {
            int first = Integer.MAX_VALUE;
            for (TagGroupConfig.RecipeGroupDefinition group : matchingGroups) {
                List<Integer> indexes = matchingIndexes.get(group);
                if (indexes != null) {
                    first = Math.min(first, indexes.get(0));
                }
            }
            if (first != Integer.MAX_VALUE) {
                pendingRecipe = cachedSource.getRecipes().get(first);
            }
        }
        pendingExpand = expand;
        clearVisibleRecipes();
        revision++;
        LOGGER.debug("Recipe group toggle applied: expand={}, groupCount={}, revision={}", expand, matchingGroups.size(), revision);
    }

    // 等待 JEI 更新滚动范围后直接定位，避免逐页翻动或把已有滚动位置重置到顶部。
    public static synchronized void adjustRecipePage(ILookupState state) {
        IFocusedRecipes<?> focused = state.getFocusedRecipes();
        List<?> recipes = focused.getRecipes();
        int target = -1;
        if (pendingCategory != null && focused.getRecipeCategory() == pendingCategory) {
            target = recipes.indexOf(pendingRecipe);
        }
        pendingCategory = null;
        pendingRecipe = null;
        if (target >= 0) {
            state.setRecipeIndex(target);
            state.getScrollState().scrollToRecipe(target);
            LOGGER.debug("Anchored JEI recipe after toggle: expanded={}, index={}, count={}", pendingExpand, target, recipes.size());
        } else if (state.getRecipeIndex() >= recipes.size()) {
            state.setRecipeIndex(Math.max(0, recipes.size() - 1));
        }
    }

    // 判断指定配方类别是否存在可以被按键展开的折叠组。
    public static synchronized boolean hasCollapsibleGroupForCategory(IRecipeCategory<?> category) {
        Set<TagGroupConfig.RecipeGroupDefinition> groups = collapsibleGroupsByCategory.get(category);
        return groups != null && !groups.isEmpty();
    }

    // 为当前页的折叠配方绘制一圈独立边框，保留 JEI 原生卡片边框。
    public static synchronized void drawRecipeGroupBorders(GuiGraphics graphics) {
        for (IRecipeLayoutWithButtons<?> layoutWithButtons : activeLayouts) {
            IRecipeLayoutDrawable<?> layout = layoutWithButtons.getRecipeLayout();
            List<TagGroupConfig.RecipeGroupDefinition> matchingGroups = groupsByLayout.get(layout);
            if (matchingGroups == null) {
                continue;
            }
            Rect2i area = layout.getRectWithBorder();
            for (TagGroupConfig.RecipeGroupDefinition definition : matchingGroups) {
                int x = area.getX() - 1;
                int y = area.getY() - 1;
                int width = area.getWidth() + 2;
                int height = area.getHeight() + 2;
                int color = definition.borderColor();
                graphics.fill(x, y, x + width, y + 1, color);
                graphics.fill(x, y + height - 1, x + width, y + height, color);
                graphics.fill(x, y + 1, x + 1, y + height - 1, color);
                graphics.fill(x + width - 1, y + 1, x + width, y + height - 1, color);
            }
        }
    }
}
