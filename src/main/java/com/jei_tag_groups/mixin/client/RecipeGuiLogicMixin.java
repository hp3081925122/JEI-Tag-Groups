package com.jei_tag_groups.mixin.client;

import com.jei_tag_groups.client.config.RecipeGroupManager;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.common.util.ImmutableSize2i;
import mezz.jei.gui.bookmarks.BookmarkList;
import net.minecraft.world.inventory.AbstractContainerMenu;
import mezz.jei.common.transfer.RecipeTransferService;
import mezz.jei.gui.recipes.RecipesGui;
import mezz.jei.gui.recipes.IRecipeLayoutWithButtons;
import mezz.jei.gui.recipes.RecipeGuiLogic;
import mezz.jei.gui.recipes.layouts.IRecipeLayoutList;
import mezz.jei.gui.recipes.lookups.ILookupState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.Set;

@Mixin(value = RecipeGuiLogic.class, remap = false)
public abstract class RecipeGuiLogicMixin {
    @Shadow
    @Final
    private IRecipeManager recipeManager;

    @Shadow
    @Final
    private RecipeTransferService recipeTransferService;

    @Shadow
    private IRecipeCategory<?> cachedRecipeCategory;

    @Shadow
    private IRecipeLayoutList cachedRecipeLayoutsWithButtons;

    @Shadow
    private ILookupState state;

    @Unique
    private long jeiTagGroups$recipeGroupRevision = -1L;

    @Inject(method = "<init>", at = @At("RETURN"))
    // 保存 JEI 管理器，供单类别配方状态读取输入和输出条件。
    private void jeiTagGroups$captureRecipeManager(CallbackInfo callback) {
        RecipeGroupManager.setRecipeManager(recipeManager);
    }

    @Inject(method = "getVisibleRecipeLayoutsWithButtons", at = @At("HEAD"))
    // 配方组展开状态变化后让 JEI 重新创建布局和分页数据。
    private void jeiTagGroups$invalidateRecipeLayouts(CallbackInfoReturnable<?> callback) {
        long revision = RecipeGroupManager.revision();
        if (jeiTagGroups$recipeGroupRevision != revision) {
            jeiTagGroups$recipeGroupRevision = revision;
            cachedRecipeLayoutsWithButtons = null;
            cachedRecipeCategory = null;
            jeiTagGroups$anchorPending = true;
        }
    }

    @Unique
    private boolean jeiTagGroups$anchorPending;

    @Inject(method = "getVisibleRecipeLayoutsWithButtons", at = @At(value = "INVOKE",
        target = "Lmezz/jei/gui/recipes/RecipeGuiScrollState;update(IIII)V", shift = At.Shift.AFTER))
    private void jeiTagGroups$anchorRecipe(CallbackInfoReturnable<?> callback) {
        if (jeiTagGroups$anchorPending) {
            jeiTagGroups$anchorPending = false;
            RecipeGroupManager.adjustRecipePage(state);
        }
    }

    @Inject(method = "getVisibleRecipeLayoutsWithButtons", at = @At("RETURN"))
    // 记录已完成创建的布局，供当前页面绘制边框并识别点击位置。
    private void jeiTagGroups$registerRecipeLayouts(ImmutableSize2i availableSize, AbstractContainerMenu container,
            BookmarkList bookmarks, RecipesGui gui, CallbackInfoReturnable<List<IRecipeLayoutWithButtons<?>>> callback) {
        RecipeGroupManager.registerRecipeLayouts(callback.getReturnValue(), recipes -> IRecipeLayoutList.create(
            Set.of(), container, recipes, state.getFocuses(), bookmarks, recipeManager, recipeTransferService, gui));
    }
}
