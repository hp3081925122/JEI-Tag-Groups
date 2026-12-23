package com.jei_tag_groups.mixin.client;

import com.jei_tag_groups.client.element.GroupedIngredientSource;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.gui.overlay.ingredients.IIngredientGridSource;
import mezz.jei.gui.startup.OverlayHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(value = OverlayHelper.class, remap = false)
public abstract class OverlayHelperMixin {
    // 只包装主物品栏的数据源，历史记录、书签和对外搜索接口继续读取原始结果。
    @ModifyVariable(method = "createIngredientListOverlay", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static IIngredientGridSource jeiTagGroups$groupMainGrid(IIngredientGridSource source, IIngredientManager manager) {
        return new GroupedIngredientSource(source, manager);
    }
}
