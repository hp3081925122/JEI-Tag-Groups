package com.jei_tag_groups.mixin.client;

import com.jei_tag_groups.client.config.RecipeGroupManager;
import com.mojang.logging.LogUtils;
import mezz.jei.common.input.IInternalKeyMappings;
import mezz.jei.gui.recipes.RecipeGuiLayouts;
import mezz.jei.gui.recipes.RecipesGui;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.slf4j.Logger;

@Mixin(value = RecipesGui.class, remap = false)
public abstract class RecipesGuiMixin {
    @Unique
    private static final Logger jeiTagGroups$logger = LogUtils.getLogger();

    @Shadow(remap = false)
    @Final
    private IInternalKeyMappings keyBindings;

    @Shadow(remap = false)
    @Final
    private RecipeGuiLayouts layouts;

    @Inject(method = "tick", at = @At("TAIL"))
    // 跟随 JEI 自己的暂停键设置，浏览原料浮窗期间保持配方不变。
    private void jeiTagGroups$rotateVisibleCards(CallbackInfo callback) {
        if (!keyBindings.getPauseRecipeCycling().isDown()) {
            RecipeGroupManager.tickCarousel(layouts);
        }
    }

    @Shadow
    private void updateLayout() {
    }

    @Unique
    private long jeiTagGroups$recipeGroupRevision = -1L;

    @Inject(method = "extractRenderState", at = @At("HEAD"))
    // 配置或展开状态变化后重建 JEI 配方页，但保留当前页码。
    private void jeiTagGroups$refreshRecipePage(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks, CallbackInfo callback) {
        long revision = RecipeGroupManager.revision();
        if (jeiTagGroups$recipeGroupRevision != revision) {
            jeiTagGroups$recipeGroupRevision = revision;
            updateLayout();
            jeiTagGroups$logger.debug("Refreshing JEI recipe layouts without resetting page: revision={}", revision);
        }
    }
}
