package com.jei_tag_groups.client.element;

import com.jei_tag_groups.client.config.TagGroupManager;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.gui.overlay.elements.IElement;
import mezz.jei.gui.overlay.ingredients.IIngredientGridSource;

import java.util.List;

public record GroupedIngredientSource(IIngredientGridSource source, IIngredientManager manager) implements IIngredientGridSource {
    @Override
    public List<IElement<?>> getElements() {
        return TagGroupManager.aggregate(source.getElements(), manager);
    }

    @Override
    public void addSourceListChangedListener(SourceListChangedListener listener) {
        source.addSourceListChangedListener(listener);
    }
}
