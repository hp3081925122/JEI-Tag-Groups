package com.jei_tag_groups.mixin.client;

import com.jei_tag_groups.client.config.TagGroupManager;
import mezz.jei.gui.overlay.elements.IElement;
import mezz.jei.gui.overlay.ingredients.IngredientGrid;
import mezz.jei.gui.overlay.ingredients.IngredientListRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(value = IngredientGrid.class, remap = false)
public abstract class IngredientGridMixin {
    @Shadow
    @Final
    private IngredientListRenderer ingredientListRenderer;

    @Unique
    private List<TagGroupManager.Border> jeiTagGroups$borders = List.of();

    @Inject(method = "updateSlots", at = @At("HEAD"))
    private void jeiTagGroups$clearBorders(CallbackInfo callback) {
        jeiTagGroups$borders = List.of();
    }

    @Inject(method = "set(IILjava/util/List;)V", at = @At("RETURN"))
    private void jeiTagGroups$cacheBorders(int first, int offset, List<IElement<?>> elements, CallbackInfo callback) {
        jeiTagGroups$borders = TagGroupManager.buildBorders(first, elements, ingredientListRenderer.getAllSlots());
    }

    @Inject(method = "drawContents", at = @At(value = "INVOKE", target = "Lmezz/jei/gui/overlay/ingredients/IngredientListRenderer;render(Lnet/minecraft/client/gui/GuiGraphics;)V", shift = At.Shift.AFTER, remap = false), remap = false)
    // 在物品绘制完成后追加展开组的连续外轮廓。
    private void jeiTagGroups$drawExpandedBorders(Minecraft minecraft, GuiGraphics graphics, int mouseX, int mouseY, boolean drawSlotBackgrounds, CallbackInfo callback) {
        for (int index = 0; index < jeiTagGroups$borders.size(); index++) {
            TagGroupManager.Border border = jeiTagGroups$borders.get(index);
            graphics.fill(border.left(), border.top(), border.right(), border.bottom(), border.color());
        }
    }
}
