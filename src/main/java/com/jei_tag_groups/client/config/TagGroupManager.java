package com.jei_tag_groups.client.config;

import com.jei_tag_groups.client.element.TagGroupElement;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.constants.RecipeTypes;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.common.util.ImmutableRect2i;
import mezz.jei.gui.overlay.ingredients.IngredientListSlot;
import mezz.jei.gui.overlay.elements.IElement;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.SmithingTrimRecipe;
import java.util.stream.Collectors;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

public final class TagGroupManager {
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    private static volatile List<TagGroupConfig.TagGroupDefinition> definitions = List.of();
    private static final Map<Item, List<Integer>> groupsByItem = new IdentityHashMap<>();
    private static final List<Integer> dynamicGroups = new ArrayList<>();
    private static AutoItemGroupConfig.Settings autoItemSettings = AutoItemGroupConfig.Settings.disabled();
    private static final Set<TagGroupConfig.GroupKey> expandedGroups = new java.util.HashSet<>();
    private static final Map<Integer, ExpandedGroup> expandedMemberGroups = new java.util.HashMap<>();
    private static Integer preferredIndex;
    private static IIngredientManager cachedManager;
    private static final Map<Integer, List<GroupEntry>> entriesByIndex = new java.util.HashMap<>();
    private static boolean[] grouped = new boolean[0];
    private static final AtomicLong REVISION = new AtomicLong();
    private static List<IElement<?>> cachedSource;
    private static long cachedRevision = -1L;
    private static List<IElement<?>> cachedElements = List.of();
    private static TagGroupConfig.GroupKey pendingGroupKey;
    private static IRecipeManager smithingRecipeManager;
    private static Set<Item> smithingTrimTemplates;

    private TagGroupManager() {
    }

    // 资源重载时替换配置并清空玩家当前的展开状态。
    public static synchronized void setDefinitions(List<TagGroupConfig.TagGroupDefinition> newDefinitions, AutoItemGroupConfig.Settings newAutoItemSettings) {
        definitions = List.copyOf(newDefinitions);
        groupsByItem.clear();
        dynamicGroups.clear();
        for (int index = 0; index < definitions.size(); index++) {
            TagGroupConfig.TagGroupDefinition definition = definitions.get(index);
            if (definition.groupKey().type() != TagGroupConfig.TargetType.ITEM) {
                dynamicGroups.add(index);
                continue;
            }
            for (Item item : definition.items()) {
                List<Integer> indexes = groupsByItem.computeIfAbsent(item, ignored -> new ArrayList<>());
                // 同一组即使重复填写物品，也只加入一次。跨组的物品保留所有归属。
                if (indexes.isEmpty() || indexes.get(indexes.size() - 1) != index) {
                    indexes.add(index);
                }
            }
        }
        LOGGER.debug("Indexed JEI item groups: definitions={}, indexedItems={}, dynamicGroups={}",
            definitions.size(), groupsByItem.size(), dynamicGroups.size());
        smithingTrimTemplates = null;
        autoItemSettings = newAutoItemSettings;
        expandedGroups.clear();
        clearVisibleItems();
    }

    // 退出世界时释放物品管理器、图标和搜索结果，保留已加载的配置。
    public static synchronized void clearVisibleItems() {
        expandedMemberGroups.clear();
        preferredIndex = null;
        pendingGroupKey = null;
        cachedSource = null;
        cachedManager = null;
        entriesByIndex.clear();
        grouped = new boolean[0];
        cachedElements = List.of();
        cachedRevision = -1L;
        REVISION.incrementAndGet();
    }

    public static synchronized void setSmithingRecipeManager(IRecipeManager manager) {
        smithingRecipeManager = manager;
        smithingTrimTemplates = null;
        clearVisibleItems();
    }

    private static void loadSmithingTrimTemplates() {
        if (smithingTrimTemplates != null || smithingRecipeManager == null) {
            return;
        }
        smithingTrimTemplates = smithingRecipeManager.createRecipeLookup(RecipeTypes.SMITHING).includeHidden().get()
            .map(holder -> holder.value())
            .filter(recipe -> recipe instanceof SmithingTrimRecipe)
            .flatMap(recipe -> recipe.templateIngredient().stream())
            .flatMap(ingredient -> ingredient.items())
            .map(holder -> holder.value())
            .collect(Collectors.toUnmodifiableSet());
        LOGGER.info("Loaded armor trim template items from JEI smithing recipes: count={}", smithingTrimTemplates.size());
    }

    public static synchronized void toggle(TagGroupConfig.GroupKey groupKey) {
        boolean expanded = expandedGroups.add(groupKey);
        if (!expanded) {
            expandedGroups.remove(groupKey);
        }
        pendingGroupKey = groupKey;
        preferredIndex = null;
        expandedMemberGroups.clear();
        cachedElements = List.of();
        cachedRevision = -1L;
        REVISION.incrementAndGet();
        LOGGER.debug("Item group toggled: group={}, expanded={}, revision={}", groupKey, expanded, REVISION.get());
    }

    public static long revision() {
        return REVISION.get();
    }

    public static synchronized List<IElement<?>> aggregate(List<IElement<?>> source, IIngredientManager ingredientManager) {
        long revision = REVISION.get();
        if (source != cachedSource || ingredientManager != cachedManager) {
            indexVisibleItems(source, ingredientManager);
            cachedSource = source;
            cachedManager = ingredientManager;
        } else if (cachedRevision == revision) {
            return cachedElements;
        }
        expandedMemberGroups.clear();
        preferredIndex = null;
        cachedElements = entriesByIndex.isEmpty() ? source : buildVisibleList(source);
        pendingGroupKey = null;
        cachedRevision = revision;
        return cachedElements;
    }

    // 展开和收起只调整显示顺序，不重复匹配标签、名称和自动分组，也不重新生成图标。
    private static List<IElement<?>> buildVisibleList(List<IElement<?>> source) {
        List<IElement<?>> result = new ArrayList<>(source.size());
        for (int index = 0; index < source.size(); index++) {
            if (!grouped[index]) {
                result.add(source.get(index));
                continue;
            }
            List<GroupEntry> entries = entriesByIndex.get(index);
            if (entries == null) {
                continue;
            }
            for (GroupEntry entry : entries) {
                if (entry.group().groupKey().equals(pendingGroupKey)) {
                    preferredIndex = result.size();
                }
                result.add(entry.icon());
            }
            for (GroupEntry entry : entries) {
                if (expandedGroups.contains(entry.group().groupKey())) {
                    for (IElement<?> member : entry.members()) {
                        expandedMemberGroups.put(result.size(), entry.group());
                        result.add(member);
                    }
                }
            }
        }
        return List.copyOf(result);
    }

    // 只缓存当前搜索结果的成员和图标，搜索变化或资源重载时整体替换。
    private static void indexVisibleItems(List<IElement<?>> source, IIngredientManager ingredientManager) {
        entriesByIndex.clear();
        grouped = new boolean[0];
        if (definitions.isEmpty() && !autoItemSettings.enabled()) {
            return;
        }
        if (definitions.stream().anyMatch(definition -> definition.groupKey().type() == TagGroupConfig.TargetType.SMITHING_TRIM_TEMPLATE)) {
            loadSmithingTrimTemplates();
        }
        List<List<SourceItem>> membersByGroup = new ArrayList<>(definitions.size());
        for (int index = 0; index < definitions.size(); index++) {
            membersByGroup.add(new ArrayList<>());
        }
        List<SourceItem> sourceItems = new ArrayList<>();
        for (int index = 0; index < source.size(); index++) {
            IElement<?> element = source.get(index);
            Optional<ItemStack> itemStack = element.getTypedIngredient().getIngredient(VanillaTypes.ITEM_STACK);
            if (itemStack.isEmpty() || itemStack.get().isEmpty()) {
                continue;
            }
            ItemStack stack = itemStack.get();
            List<Integer> indexes = groupsByItem.get(stack.getItem());
            if (indexes == null && dynamicGroups.isEmpty() && !autoItemSettings.enabled()) {
                continue;
            }
            SourceItem member = new SourceItem(index, element, stack);
            if (autoItemSettings.enabled()) {
                sourceItems.add(member);
            }
            if (indexes != null) {
                for (int groupIndex : indexes) {
                    membersByGroup.get(groupIndex).add(member);
                }
            }
            String name = null;
            for (int groupIndex : dynamicGroups) {
                TagGroupConfig.TagGroupDefinition definition = definitions.get(groupIndex);
                if (definition.itemNameContains() != null && name == null) {
                    name = stack.getHoverName().getString();
                }
                if (matchesDynamicItem(definition, stack, name)) {
                    membersByGroup.get(groupIndex).add(member);
                }
            }
        }

        // 按配置顺序插入分组，组内始终使用当前搜索结果中的顺序和具体变体。
        List<MatchingGroup> matchingGroups = new ArrayList<>();
        for (int index = 0; index < definitions.size(); index++) {
            TagGroupConfig.TagGroupDefinition definition = definitions.get(index);
            List<SourceItem> members = membersByGroup.get(index);
            if (members.size() > 1) {
                matchingGroups.add(new MatchingGroup(definition, members));
            }
        }
        addAutomaticItemGroups(sourceItems, matchingGroups);
        if (matchingGroups.isEmpty()) {
            return;
        }
        grouped = new boolean[source.size()];
        for (MatchingGroup group : matchingGroups) {
            ExpandedGroup key = new ExpandedGroup(group.definition().groupKey(), group.definition().borderColor());
            List<IElement<?>> elements = new ArrayList<>(group.members().size());
            for (SourceItem member : group.members()) {
                grouped[member.index()] = true;
                elements.add(member.element());
            }
            GroupEntry entry = new GroupEntry(key, createElement(group, ingredientManager), List.copyOf(elements));
            entriesByIndex.computeIfAbsent(group.members().get(0).index(), ignored -> new ArrayList<>()).add(entry);
        }
        LOGGER.debug("Indexed visible JEI groups: entries={}, groups={}", source.size(), matchingGroups.size());
    }

    // 返回本次展开或折叠后目标物品组入口在新列表中的位置。
    public static synchronized Integer preferredItemIndex(List<IElement<?>> elements) {
        return elements == cachedElements ? preferredIndex : null;
    }

    // 仅在 JEI 更新网格内容或滚动位置时计算轮廓。同一物品出现在多个组时按显示下标区分。
    public static synchronized List<Border> buildBorders(int index, List<IElement<?>> elements, List<IngredientListSlot> slots) {
        if (expandedMemberGroups.isEmpty() || elements != cachedElements) {
            return List.of();
        }
        Map<ExpandedGroup, List<IngredientListSlot>> slotsByGroup = new java.util.LinkedHashMap<>();
        for (IngredientListSlot slot : slots) {
            if (slot.isBlocked()) {
                continue;
            }
            IElement<?> element = slot.getOptionalElement().orElse(null);
            if (element == null) {
                continue;
            }
            // JEI 可以跳过不可见条目和被其他界面遮挡的槽位。
            while (index < elements.size() && elements.get(index) != element) {
                index++;
            }
            if (index == elements.size()) {
                break;
            }
            ExpandedGroup group = expandedMemberGroups.get(index++);
            if (group != null) {
                slotsByGroup.computeIfAbsent(group, ignored -> new ArrayList<>()).add(slot);
            }
        }
        List<Border> borders = new ArrayList<>();
        // 只绘制展开成员集合的外轮廓，相邻成员之间不重复绘制内部线条。
        for (Map.Entry<ExpandedGroup, List<IngredientListSlot>> entry : slotsByGroup.entrySet()) {
            Set<SlotPosition> positions = new java.util.HashSet<>();
            for (IngredientListSlot slot : entry.getValue()) {
                ImmutableRect2i slotArea = slot.getArea();
                positions.add(new SlotPosition(slotArea.getX(), slotArea.getY()));
            }
            for (IngredientListSlot slot : entry.getValue()) {
                ImmutableRect2i slotArea = slot.getArea();
                int x = slotArea.getX();
                int y = slotArea.getY();
                int width = slotArea.getWidth();
                int height = slotArea.getHeight();
                int color = entry.getKey().borderColor();
                if (!positions.contains(new SlotPosition(slotArea.getX() - width, slotArea.getY()))) {
                    borders.add(new Border(x, y, x + 1, y + height, color));
                }
                if (!positions.contains(new SlotPosition(slotArea.getX() + width, slotArea.getY()))) {
                    borders.add(new Border(x + width - 1, y, x + width, y + height, color));
                }
                if (!positions.contains(new SlotPosition(slotArea.getX(), slotArea.getY() - height))) {
                    borders.add(new Border(x, y, x + width, y + 1, color));
                }
                if (!positions.contains(new SlotPosition(slotArea.getX(), slotArea.getY() + height))) {
                    borders.add(new Border(x, y + height - 1, x + width, y + height, color));
                }
            }
        }
        return List.copyOf(borders);
    }

    public record Border(int left, int top, int right, int bottom, int color) {
    }

    private static void addAutomaticItemGroups(List<SourceItem> sourceItems, List<MatchingGroup> matchingGroups) {
        if (!autoItemSettings.enabled()) {
            return;
        }
        Set<IElement<?>> manualMembers = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (MatchingGroup group : matchingGroups) {
            for (SourceItem member : group.members()) {
                manualMembers.add(member.element());
            }
        }
        List<SourceItem> available = sourceItems.stream().filter(member -> !manualMembers.contains(member.element())).toList();
        Map<String, List<SourceItem>> automaticGroups = autoItemSettings.collect(available,
            member -> BuiltInRegistries.ITEM.getKey(member.stack().getItem()).toString());
        for (Map.Entry<String, List<SourceItem>> entry : automaticGroups.entrySet()) {
            SourceItem first = entry.getValue().get(0);
            TagGroupConfig.GroupKey key = new TagGroupConfig.GroupKey(TagGroupConfig.TargetType.ITEM, entry.getKey());
            TagGroupConfig.TagGroupDefinition definition = new TagGroupConfig.TagGroupDefinition(key, null,
                List.of(first.stack().getItem()), null, null, BuiltInRegistries.ITEM.getKey(first.stack().getItem()),
                0xFF55AAFF, "jei_tag_groups.group.auto_item.name", List.of());
            matchingGroups.add(new MatchingGroup(definition, entry.getValue()));
        }
        LOGGER.debug("Automatic item ID grouping: visibleEntries={}, unassignedEntries={}, groups={}", sourceItems.size(), available.size(), automaticGroups.size());
    }

    private static TagGroupElement createElement(MatchingGroup group, IIngredientManager ingredientManager) {
        Item iconItem = BuiltInRegistries.ITEM.getValue(group.definition().iconId());
        ItemStack iconStack = findMemberIconStack(group, iconItem);
        if (!iconStack.isEmpty()) {
            LOGGER.debug("Using visible member stack as group icon: group={}, iconId={}, hasComponentsPatch={}",
                group.definition().groupKey(), group.definition().iconId(), !iconStack.getComponentsPatch().isEmpty());
        } else {
            iconStack = iconItem == null
                ? ItemStack.EMPTY
                : iconItem.getDefaultInstance();
        }
        if (iconStack.isEmpty() || iconStack.is(Items.AIR)) {
            iconStack = copySingleStack(group.members().get(0).stack());
            LOGGER.warn("Configured icon {} is invalid for group {}; using the first visible member", group.definition().iconId(), group.definition().groupKey());
        }

        ITypedIngredient<ItemStack> typedIcon = ingredientManager.createTypedIngredient(VanillaTypes.ITEM_STACK, iconStack).orElseThrow();
        List<ITypedIngredient<?>> memberIngredients = group.members().stream()
            .<ITypedIngredient<?>>map(member -> member.element().getTypedIngredient())
            .toList();
        return new TagGroupElement(typedIcon, group.definition(), memberIngredients, ingredientManager);
    }

    // 优先使用组内同 ID 的首个可见成员作为封面，保留其数据组件，避免依赖数据组件材质的变体物品显示为紫黑块。
    private static ItemStack findMemberIconStack(MatchingGroup group, Item iconItem) {
        if (iconItem == null || iconItem == Items.AIR) {
            return ItemStack.EMPTY;
        }
        for (SourceItem member : group.members()) {
            ItemStack stack = member.stack();
            if (!stack.isEmpty() && stack.is(iconItem)) {
                return copySingleStack(stack);
            }
        }
        return ItemStack.EMPTY;
    }

    private static ItemStack copySingleStack(ItemStack stack) {
        ItemStack copy = stack.copy();
        copy.setCount(1);
        return copy;
    }

    // 仅对无法预先按物品建立索引的条件执行动态匹配。
    private static boolean matchesDynamicItem(TagGroupConfig.TagGroupDefinition definition, ItemStack stack, String name) {
        if (definition.groupKey().type() == TagGroupConfig.TargetType.SMITHING_TRIM_TEMPLATE) {
            return smithingTrimTemplates != null && smithingTrimTemplates.contains(stack.getItem());
        }
        if (definition.tagKey() != null) {
            return stack.is(definition.tagKey());
        }
        if (definition.itemNameContains() != null) {
            return name.contains(definition.itemNameContains());
        }
        if (definition.itemClass() != null) {
            return definition.itemClass().isInstance(stack.getItem());
        }
        return false;
    }

    private record SourceItem(int index, IElement<?> element, ItemStack stack) {
    }

    private record MatchingGroup(TagGroupConfig.TagGroupDefinition definition, List<SourceItem> members) {
    }

    private record GroupEntry(ExpandedGroup group, IElement<?> icon, List<IElement<?>> members) {
    }

    private record ExpandedGroup(TagGroupConfig.GroupKey groupKey, int borderColor) {
    }

    private record SlotPosition(int x, int y) {
    }
}
