package com.orbclickthrough;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Client;
import net.runelite.api.Point;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.SpriteID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;

@Singleton
public class OrbWidgetTransformer
{
    // Small always-on trims so noclick regions do not overlap exposed orb edges.
    private static final int MAP_NOCLICK_1_SHRINK_LEFT = 4;
    private static final int MAP_NOCLICK_2_SHRINK_LEFT = 4;
    private static final int MAP_NOCLICK_4_SHRINK_LEFT = 6;

    private static final int MAP_NOCLICK_3_SHRINK_RIGHT = 20;
    private static final int MAP_NOCLICK_4_SHRINK_RIGHT = 33;
    private static final int MAP_NOCLICK_5_SHRINK_RIGHT = 40;

    private static final int MAP_NOCLICK_0_SHRINK_WIDTH = 37;
    private static final int MAP_NOCLICK_0_MOVE_LEFT = 11;
    private static final int MAP_NOCLICK_0_SHIFT_DOWN = 24;
    private static final int MAP_NOCLICK_0_HEIGHT = 24;

    // Extra dynamic blocker created by this plugin.
    // Needed because shrinking MAP_NOCLICK_0 exposes part of the minimap between the logout/radar widget areas.
    private static final int MAP_NOCLICK_EXTRA_MOVE_LEFT = 18;
    private static final int MAP_NOCLICK_EXTRA_MOVE_UP = 22;
    private static final int MAP_NOCLICK_EXTRA_EXTRA_WIDTH = -34;
    private static final int MAP_NOCLICK_EXTRA_HEIGHT = 23;

    private final Client client;

    private final Set<Integer> extraNoClickRegionPatched = new HashSet<>();
    private final Map<Integer, Widget> extraNoClickRegions = new HashMap<>();

    private final Set<Widget> hiddenByUs = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Widget> noClickThroughChangedByUs = Collections.newSetFromMap(new IdentityHashMap<>());
    private final List<Widget> clickThroughWidgets = new ArrayList<>();
    private final Set<Widget> discoveredWidgets = Collections.newSetFromMap(new IdentityHashMap<>());
    private boolean discovering;
    private final Set<Widget> transparencyExcluded = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Widget> targetVerbChangedByUs = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Widget> actionsChangedByUs = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Integer> boundsChangedByUs = new HashSet<>();

    private final Map<Widget, Boolean> originalNoClickThrough = new IdentityHashMap<>();
    private final Map<Widget, String> originalTargetVerb = new IdentityHashMap<>();
    private final Map<Widget, String[]> originalActions = new IdentityHashMap<>();
    private final Map<Widget, Integer> originalOpacity = new IdentityHashMap<>();
    private final Map<Widget, Integer> appliedOpacity = new IdentityHashMap<>();
    private final Map<Widget, Boolean> transparencyVisibility = new IdentityHashMap<>();
    private final Map<Widget, Integer> hoverSprites = new IdentityHashMap<>();
    private final Map<Widget, Boolean> hoverTooltipVisibility = new IdentityHashMap<>();
    private final Map<Integer, WidgetBounds> originalBounds = new HashMap<>();

    @Inject
    public OrbWidgetTransformer(Client client)
    {
        this.client = client;
    }

    public void hideWidget(int widgetId)
    {
        hideWidget(client.getWidget(widgetId));
    }

    public void hideWidget(Widget widget)
    {
        if (widget == null || widget.isHidden())
        {
            return;
        }

        widget.setHidden(true);
        hiddenByUs.add(widget);
    }

    public void allowClickThrough(int widgetId)
    {
        allowClickThrough(client.getWidget(widgetId));
    }

    /**
     * Makes a widget and every current descendant click-through.
     *
     * Targeting the whole orb subtree makes this resilient to Jagex inserting a
     * new visual or blocking layer beneath an existing, stable orb container.
     * Calling this repeatedly is safe: allowClickThrough(Widget) records the
     * observed baseline for each widget instance, including resets by other plugins.
     */
    public void allowClickThroughTree(int widgetId)
    {
        allowClickThroughTree(client.getWidget(widgetId));
    }

    public void allowClickThroughTree(Widget widget)
    {
        allowClickThroughTree(widget, Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    void beginDiscovery()
    {
        discoveredWidgets.clear();
        transparencyExcluded.clear();
        discovering = true;
    }

    void endDiscovery()
    {
        discovering = false;
        clickThroughWidgets.removeIf(widget -> {
            if (discoveredWidgets.contains(widget)) return false;
            releaseClickThroughWidget(widget);
            return true;
        });
        discoveredWidgets.clear();
    }

    public void excludeTransparencyTree(Widget root)
    {
        excludeTransparencyTree(root, Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    private void excludeTransparencyTree(Widget root, Set<Widget> visited)
    {
        if (root == null || !visited.add(root)) return;
        transparencyExcluded.add(root);
        Widget[] dynamic = root.getDynamicChildren();
        for (Widget[] children : new Widget[][]{root.getStaticChildren(), dynamic == null ? root.getChildren() : dynamic, root.getNestedChildren()})
            if (children != null)
                for (Widget child : children) excludeTransparencyTree(child, visited);
    }

    private void allowClickThroughTree(Widget root, Set<Widget> visited)
    {
        if (root == null || !visited.add(root))
        {
            return;
        }

        allowClickThrough(root);

        allowClickThroughChildren(root.getStaticChildren(), visited);
        Widget[] dynamic = root.getDynamicChildren();
        allowClickThroughChildren(dynamic == null ? root.getChildren() : dynamic, visited);
        allowClickThroughChildren(root.getNestedChildren(), visited);
    }

    private void allowClickThroughChildren(Widget[] descendants, Set<Widget> visited)
    {
        if (descendants == null)
        {
            return;
        }

        for (Widget descendant : descendants)
        {
            allowClickThroughTree(descendant, visited);
        }
    }

    /** Repairs known widgets between scripts without rebuilding static/nested child arrays. */
    void repairClickThrough()
    {
        // getChildren() is the live sparse dynamic array. New script-created children
        // join the indexed work list, including their descendants, without a tree scan.
        for (int i = 0; i < clickThroughWidgets.size(); i++)
        {
            Widget widget = clickThroughWidgets.get(i);
            allowClickThrough(widget);
            Widget[] children = widget.getChildren();
            if (children == null) continue;
            boolean excluded = transparencyExcluded.contains(widget);
            for (Widget child : children)
            {
                if (child == null) continue;
                allowClickThrough(child);
                if (excluded) transparencyExcluded.add(child);
            }
        }
    }

    public void applyTransparency(int percent)
    {
        transparencyVisibility.forEach(Widget::setHidden);
        transparencyVisibility.clear();
        int clampedPercent = Math.max(0, Math.min(100, percent));
        if (clampedPercent == 0)
        {
            restoreTransparency();
            return;
        }

        for (Widget widget : noClickThroughChangedByUs)
        {
            // Layers do not draw; apply alpha to their individual visual children.
            if (widget.getType() == WidgetType.LAYER || transparencyExcluded.contains(widget))
            {
                continue;
            }
            Integer previous = appliedOpacity.get(widget);
            if (previous != null && widget.getOpacity() != previous)
                originalOpacity.put(widget, widget.getOpacity());
            int original = originalOpacity.computeIfAbsent(widget, Widget::getOpacity);
            int opacity = original + Math.round((255 - original) * clampedPercent / 100f);
            widget.setOpacity(opacity);
            appliedOpacity.put(widget, opacity);
            // Native sprite alpha is 256 - opacity: opacity 255 still draws at 1/256.
            // Hide visual widgets for an exact 100%, and restore before scripts run again.
            if (clampedPercent == 100)
            {
                transparencyVisibility.computeIfAbsent(widget, Widget::isSelfHidden);
                widget.setHidden(true);
            }
        }
    }

    public void restoreTransparency()
    {
        originalOpacity.forEach((widget, opacity) -> {
            if (java.util.Objects.equals(appliedOpacity.get(widget), widget.getOpacity())) widget.setOpacity(opacity);
        });
        originalOpacity.clear();
        appliedOpacity.clear();
        transparencyVisibility.forEach(Widget::setHidden);
        transparencyVisibility.clear();
    }

    public boolean isMouseOverManagedOrb()
    {
        Point mouse = client.getMouseCanvasPosition();
        if (mouse == null)
        {
            return false;
        }
        for (Widget widget : noClickThroughChangedByUs)
        {
            if (!widget.isHidden() && widget.contains(mouse))
            {
                return true;
            }
        }
        return false;
    }

    public void suppressHoverEffects()
    {
        // Only normalize hover sprites for drawing. Disabling widget listeners
        // would also stop stat/var/timer updates, freezing the live orb contents.
        for (Widget widget : noClickThroughChangedByUs)
        {
            int sprite = widget.getSpriteId();
            int normal = normalOrbSprite(sprite);
            if (normal != sprite)
            {
                hoverSprites.putIfAbsent(widget, sprite);
                widget.setSpriteId(normal);
            }
        }
        if (isMouseOverManagedOrb())
        {
            hideHoverTooltip(client.getWidget(InterfaceID.Orbs.TOOLTIP));
            hideHoverTooltip(client.getWidget(InterfaceID.Orbs.WORLDMAP_TOOLTIP));
        }
    }

    private void hideHoverTooltip(Widget widget)
    {
        if (widget != null)
        {
            hoverTooltipVisibility.putIfAbsent(widget, widget.isSelfHidden());
            widget.setHidden(true);
        }
    }

    public void restoreHoverEffects()
    {
        hoverSprites.forEach(Widget::setSpriteId);
        hoverSprites.clear();
        hoverTooltipVisibility.forEach(Widget::setHidden);
        hoverTooltipVisibility.clear();
    }

    static int normalOrbSprite(int sprite)
    {
        switch (sprite)
        {
            case SpriteID.OrbFrame.FRAME_HOVERED: return SpriteID.OrbFrame.FRAME;
            case SpriteID.OrbXp.HOVERED: return SpriteID.OrbXp.ORB;
            case SpriteID.OrbXp.ACTIVATED_HOVERED: return SpriteID.OrbXp.ACTIVATED;
            case SpriteID.WorldmapIcon._1: return SpriteID.WorldmapIcon._0;
            case SpriteID.WorldmapIcon._3: return SpriteID.WorldmapIcon._2;
            case SpriteID.WorldmapIcon._5: return SpriteID.WorldmapIcon._4;
            case SpriteID.WorldmapIcon._7: return SpriteID.WorldmapIcon._6;
            case SpriteID.WorldmapIconLarge._1: return SpriteID.WorldmapIconLarge._0;
            case SpriteID.WorldmapIconLarge._3: return SpriteID.WorldmapIconLarge._2;
            case SpriteID.WorldmapIconLarge._5: return SpriteID.WorldmapIconLarge._4;
            case SpriteID.WorldmapIconLarge._7: return SpriteID.WorldmapIconLarge._6;
            case SpriteID.WikiIcon.SELECTED: return SpriteID.WikiIcon.DESELECTED;
            case SpriteID.Ring34._1: return SpriteID.Ring34._0;
            default: return sprite;
        }
    }

    public void allowClickThrough(Widget widget)
    {
        if (widget == null)
        {
            return;
        }

        if (discovering) discoveredWidgets.add(widget);

        if (!noClickThroughChangedByUs.contains(widget) || widget.getNoClickThrough())
        {
            originalNoClickThrough.put(widget, widget.getNoClickThrough());
        }

        if (widget.getNoClickThrough()) widget.setNoClickThrough(false);
        if (noClickThroughChangedByUs.add(widget)) clickThroughWidgets.add(widget);
    }

    public void clearTargetVerb(int widgetId)
    {
        clearTargetVerb(client.getWidget(widgetId));
    }

    public void clearTargetVerb(Widget widget)
    {
        if (widget == null)
        {
            return;
        }

        if (!targetVerbChangedByUs.contains(widget))
        {
            originalTargetVerb.put(widget, widget.getTargetVerb());
        }

        widget.setTargetVerb("");
        targetVerbChangedByUs.add(widget);
    }

    public void clearActions(int widgetId)
    {
        clearActions(client.getWidget(widgetId));
    }

    public void clearActions(Widget widget)
    {
        if (widget == null)
        {
            return;
        }

        if (!actionsChangedByUs.contains(widget))
        {
            String[] actions = widget.getActions();
            originalActions.put(widget, actions == null ? null : Arrays.copyOf(actions, actions.length));
        }

        widget.clearActions();
        actionsChangedByUs.add(widget);
    }

    public void updateNoClickRegions(
            int mapNoClick1,
            int mapNoClick2,
            int mapNoClick3,
            int mapNoClick4,
            int mapNoClick5
    )
    {
        shrinkFromLeft(mapNoClick1, MAP_NOCLICK_1_SHRINK_LEFT);
        shrinkFromLeft(mapNoClick2, MAP_NOCLICK_2_SHRINK_LEFT);
        shrinkFromRight(mapNoClick3, MAP_NOCLICK_3_SHRINK_RIGHT);
        shrinkFromLeftAndRight(mapNoClick4, MAP_NOCLICK_4_SHRINK_LEFT, MAP_NOCLICK_4_SHRINK_RIGHT);
        shrinkFromRight(mapNoClick5, MAP_NOCLICK_5_SHRINK_RIGHT);
    }

    public void restoreNoClickRegions(
            int modernMapNoClick0,
            int modernMapNoClick1,
            int modernMapNoClick2,
            int modernMapNoClick3,
            int modernMapNoClick4,
            int modernMapNoClick5,
            int classicMapNoClick0,
            int classicMapNoClick1,
            int classicMapNoClick2,
            int classicMapNoClick3,
            int classicMapNoClick4,
            int classicMapNoClick5
    )
    {
        restoreExtraNoClickRegion(modernMapNoClick0);
        restoreWidgetBounds(modernMapNoClick1);
        restoreWidgetBounds(modernMapNoClick2);
        restoreWidgetBounds(modernMapNoClick3);
        restoreWidgetBounds(modernMapNoClick4);
        restoreWidgetBounds(modernMapNoClick5);

        restoreExtraNoClickRegion(classicMapNoClick0);
        restoreWidgetBounds(classicMapNoClick1);
        restoreWidgetBounds(classicMapNoClick2);
        restoreWidgetBounds(classicMapNoClick3);
        restoreWidgetBounds(classicMapNoClick4);
        restoreWidgetBounds(classicMapNoClick5);
    }

    /*
     * Shrinks the widget from the visual left edge:
     * - normal left-anchored widgets: move X right and reduce width
     * - right-anchored widgets: reduce width only
     *
     * This keeps the visual right edge roughly fixed.
     */
    private void shrinkFromLeft(int widgetId, int pixels)
    {
        Widget widget = client.getWidget(widgetId);

        if (widget == null)
        {
            return;
        }

        if (!boundsChangedByUs.contains(widgetId))
        {
            originalBounds.put(
                    widgetId,
                    new WidgetBounds(
                            widget.getOriginalX(),
                            widget.getOriginalY(),
                            widget.getOriginalWidth(),
                            widget.getOriginalHeight()
                    )
            );
        }

        WidgetBounds originalValue = originalBounds.get(widgetId);

        if (originalValue == null)
        {
            return;
        }

        if (widget.getXPositionMode() == 2)
        {
            widget.setOriginalX(originalValue.originalX);
        }
        else
        {
            widget.setOriginalX(originalValue.originalX + pixels);
        }

        widget.setOriginalWidth(Math.max(0, originalValue.originalWidth - pixels));
        widget.revalidate();

        boundsChangedByUs.add(widgetId);
    }

    /*
     * Shrinks the widget from the visual right edge:
     * - normal left-anchored widgets: reduce width only
     * - right-anchored widgets: move X right and reduce width
     *
     * This keeps the visual left edge roughly fixed.
     */
    private void shrinkFromRight(int widgetId, int pixels)
    {
        Widget widget = client.getWidget(widgetId);

        if (widget == null)
        {
            return;
        }

        if (!boundsChangedByUs.contains(widgetId))
        {
            originalBounds.put(
                    widgetId,
                    new WidgetBounds(
                            widget.getOriginalX(),
                            widget.getOriginalY(),
                            widget.getOriginalWidth(),
                            widget.getOriginalHeight()
                    )
            );
        }

        WidgetBounds originalValue = originalBounds.get(widgetId);

        if (originalValue == null)
        {
            return;
        }

        if (widget.getXPositionMode() == 2)
        {
            widget.setOriginalX(originalValue.originalX + pixels);
        }
        else
        {
            widget.setOriginalX(originalValue.originalX);
        }

        widget.setOriginalWidth(Math.max(0, originalValue.originalWidth - pixels));
        widget.revalidate();

        boundsChangedByUs.add(widgetId);
    }

    /*
     * Applies both edge trims from the same saved original bounds.
     */
    private void shrinkFromLeftAndRight(int widgetId, int shrinkLeftPixels, int shrinkRightPixels)
    {
        Widget widget = client.getWidget(widgetId);

        if (widget == null)
        {
            return;
        }

        if (!boundsChangedByUs.contains(widgetId))
        {
            originalBounds.put(
                    widgetId,
                    new WidgetBounds(
                            widget.getOriginalX(),
                            widget.getOriginalY(),
                            widget.getOriginalWidth(),
                            widget.getOriginalHeight()
                    )
            );
        }

        WidgetBounds originalValue = originalBounds.get(widgetId);

        if (originalValue == null)
        {
            return;
        }

        int newWidth = Math.max(0, originalValue.originalWidth - shrinkLeftPixels - shrinkRightPixels);

        if (widget.getXPositionMode() == 2)
        {
            // Right-anchored mode.
            widget.setOriginalX(originalValue.originalX + shrinkRightPixels);
        }
        else
        {
            // Normal left-anchored mode.
            widget.setOriginalX(originalValue.originalX + shrinkLeftPixels);
        }

        widget.setOriginalWidth(newWidth);
        widget.revalidate();

        boundsChangedByUs.add(widgetId);
    }

    public void patchExtraNoClickRegion(int mapNoClick0WidgetId)
    {
        if (!client.isResized())
        {
            restoreExtraNoClickRegion(mapNoClick0WidgetId);
            return;
        }

        Widget mapNoClick0 = client.getWidget(mapNoClick0WidgetId);

        if (mapNoClick0 == null || isHiddenOrAncestorHidden(mapNoClick0))
        {
            restoreExtraNoClickRegion(mapNoClick0WidgetId);
            return;
        }

        /*
         * This check must happen after the visibility/null check.
         * Other plugins can hide/remove the minimap after we already patched it.
         */
        if (extraNoClickRegionPatched.contains(mapNoClick0WidgetId))
        {
            return;
        }

        if (!boundsChangedByUs.contains(mapNoClick0WidgetId))
        {
            originalBounds.put(
                    mapNoClick0WidgetId,
                    new WidgetBounds(
                            mapNoClick0.getOriginalX(),
                            mapNoClick0.getOriginalY(),
                            mapNoClick0.getOriginalWidth(),
                            mapNoClick0.getOriginalHeight()
                    )
            );
        }

        WidgetBounds originalValue = originalBounds.get(mapNoClick0WidgetId);

        if (originalValue == null)
        {
            return;
        }

        if (mapNoClick0.getXPositionMode() == 2)
        {
            // Right-anchored mode:
            // larger OriginalX = visually left.
            mapNoClick0.setOriginalX(originalValue.originalX + MAP_NOCLICK_0_MOVE_LEFT);
        }
        else
        {
            // Normal left-anchored mode:
            // smaller OriginalX = visually left.
            mapNoClick0.setOriginalX(originalValue.originalX - MAP_NOCLICK_0_MOVE_LEFT);
        }

        mapNoClick0.setOriginalY(originalValue.originalY + MAP_NOCLICK_0_SHIFT_DOWN);
        mapNoClick0.setOriginalWidth(Math.max(0, originalValue.originalWidth - MAP_NOCLICK_0_SHRINK_WIDTH));
        mapNoClick0.setOriginalHeight(MAP_NOCLICK_0_HEIGHT);

        mapNoClick0.setHidden(false);
        mapNoClick0.setNoClickThrough(true);
        mapNoClick0.setNoScrollThrough(true);
        mapNoClick0.revalidate();

        boundsChangedByUs.add(mapNoClick0WidgetId);

        createExtraNoClickRegion(mapNoClick0WidgetId, mapNoClick0);
        extraNoClickRegionPatched.add(mapNoClick0WidgetId);
    }

    public void restoreExtraNoClickRegion(int mapNoClick0WidgetId)
    {
        restoreExtraNoClickRegionWidget(mapNoClick0WidgetId);
        restoreWidgetBounds(mapNoClick0WidgetId);
        extraNoClickRegionPatched.remove(mapNoClick0WidgetId);
    }

    private void createExtraNoClickRegion(int mapNoClick0WidgetId, Widget mapNoClick0)
    {
        Widget parent = mapNoClick0.getParent();

        if (parent == null)
        {
            restoreExtraNoClickRegion(mapNoClick0WidgetId);
            return;
        }

        Widget extra = extraNoClickRegions.get(mapNoClick0WidgetId);

        if (extra != null && extra.getParent() != parent)
        {
            extra.setHidden(true);
            extra.revalidate();
            extra = null;
        }

        if (extra == null)
        {
            extra = parent.createChild(-1, WidgetType.LAYER);
            extraNoClickRegions.put(mapNoClick0WidgetId, extra);
        }

        /*
         * This widget is a sibling of MAP_NOCLICK_0.
         * Sibling positioning is needed because child widgets
         * did not reliably block scene clicks.
         */
        extra.setXPositionMode(mapNoClick0.getXPositionMode());
        extra.setYPositionMode(mapNoClick0.getYPositionMode());
        extra.setWidthMode(mapNoClick0.getWidthMode());
        extra.setHeightMode(mapNoClick0.getHeightMode());

        if (extra.getXPositionMode() == 2)
        {
            // Right-anchored mode:
            // larger OriginalX = visually left.
            extra.setOriginalX(mapNoClick0.getOriginalX() + MAP_NOCLICK_EXTRA_MOVE_LEFT);
        }
        else
        {
            // Normal left-anchored mode:
            // smaller OriginalX = visually left.
            extra.setOriginalX(mapNoClick0.getOriginalX() - MAP_NOCLICK_EXTRA_MOVE_LEFT);
        }

        extra.setOriginalY(mapNoClick0.getOriginalY() - MAP_NOCLICK_EXTRA_MOVE_UP);
        extra.setOriginalWidth(Math.max(0, mapNoClick0.getOriginalWidth() + MAP_NOCLICK_EXTRA_EXTRA_WIDTH));
        extra.setOriginalHeight(MAP_NOCLICK_EXTRA_HEIGHT);

        extra.setHidden(false);
        extra.setNoClickThrough(true);
        extra.setNoScrollThrough(true);
        extra.setHasListener(false);
        extra.revalidate();
    }

    private void restoreExtraNoClickRegionWidget(int mapNoClick0WidgetId)
    {
        Widget extra = extraNoClickRegions.remove(mapNoClick0WidgetId);

        if (extra != null)
        {
            extra.setHidden(true);
            extra.revalidate();
        }
    }

    private boolean isHiddenOrAncestorHidden(Widget widget)
    {
        Widget current = widget;

        while (current != null)
        {
            if (current.isHidden())
            {
                return true;
            }

            current = current.getParent();
        }

        return false;
    }

    public void restoreEverythingChangedByUs()
    {
        for (Integer widgetId : new HashSet<>(extraNoClickRegions.keySet()))
        {
            restoreExtraNoClickRegionWidget(widgetId);
        }

        extraNoClickRegionPatched.clear();

        restoreOrbWidgetsChangedByUs();
        restoreWidgetBounds();
    }

    public void restoreOrbWidgetsChangedByUs()
    {
        transparencyExcluded.clear();
        restoreTransparency();
        restoreHoverEffects();
        restoreHiddenWidgets();
        restoreClickThroughWidgets();
        restoreTargetVerbs();
        restoreActions();
    }

    private void restoreHiddenWidgets()
    {
        for (Widget widget : new HashSet<>(hiddenByUs))
        {
            if (widget != null)
            {
                widget.setHidden(false);
            }

            hiddenByUs.remove(widget);
        }
    }

    private void restoreClickThroughWidgets()
    {
        for (Widget widget : clickThroughWidgets) releaseClickThroughWidget(widget);
        clickThroughWidgets.clear();
        discoveredWidgets.clear();
        discovering = false;
    }

    private void releaseClickThroughWidget(Widget widget)
    {
        Boolean originalValue = originalNoClickThrough.remove(widget);
        if (originalValue != null && !widget.getNoClickThrough()) widget.setNoClickThrough(originalValue);
        noClickThroughChangedByUs.remove(widget);
        transparencyExcluded.remove(widget);
        Integer opacity = originalOpacity.remove(widget), applied = appliedOpacity.remove(widget);
        if (opacity != null && applied != null && widget.getOpacity() == applied) widget.setOpacity(opacity);
        Boolean hidden = transparencyVisibility.remove(widget);
        if (hidden != null) widget.setHidden(hidden);
        Integer sprite = hoverSprites.remove(widget);
        if (sprite != null) widget.setSpriteId(sprite);
        hidden = hoverTooltipVisibility.remove(widget);
        if (hidden != null) widget.setHidden(hidden);
    }

    private void restoreWidgetBounds()
    {
        for (Integer widgetId : new HashSet<>(boundsChangedByUs))
        {
            restoreWidgetBounds(widgetId);
        }
    }

    private void restoreWidgetBounds(int widgetId)
    {
        Widget widget = client.getWidget(widgetId);
        WidgetBounds originalValue = originalBounds.remove(widgetId);

        if (widget != null && originalValue != null)
        {
            widget.setOriginalX(originalValue.originalX);
            widget.setOriginalY(originalValue.originalY);
            widget.setOriginalWidth(originalValue.originalWidth);
            widget.setOriginalHeight(originalValue.originalHeight);
            widget.revalidate();
        }

        boundsChangedByUs.remove(widgetId);
    }

    private void restoreTargetVerbs()
    {
        for (Widget widget : new HashSet<>(targetVerbChangedByUs))
        {
            String originalValue = originalTargetVerb.remove(widget);

            if (widget != null)
            {
                widget.setTargetVerb(originalValue);
            }

            targetVerbChangedByUs.remove(widget);
        }
    }

    private void restoreActions()
    {
        for (Widget widget : new HashSet<>(actionsChangedByUs))
        {
            String[] originalValue = originalActions.remove(widget);

            if (widget != null)
            {
                widget.clearActions();

                if (originalValue != null)
                {
                    for (int i = 0; i < originalValue.length; i++)
                    {
                        widget.setAction(i, originalValue[i]);
                    }
                }
            }

            actionsChangedByUs.remove(widget);
        }
    }

    private static final class WidgetBounds
    {
        private final int originalX;
        private final int originalY;
        private final int originalWidth;
        private final int originalHeight;

        private WidgetBounds(int originalX, int originalY, int originalWidth, int originalHeight)
        {
            this.originalX = originalX;
            this.originalY = originalY;
            this.originalWidth = originalWidth;
            this.originalHeight = originalHeight;
        }
    }
}
