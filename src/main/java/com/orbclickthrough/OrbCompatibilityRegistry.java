package com.orbclickthrough;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Client;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.widgets.Widget;

/** Automatic orb ownership from native widget trees and exclusive draw hooks. */
@Singleton
class OrbCompatibilityRegistry
{
    private final Client client;

    @Inject
    OrbCompatibilityRegistry(Client client)
    {
        this.client = client;
    }

    OrbTarget owning(int widgetId)
    {
        OrbTarget orb = OrbTarget.owning(widgetId);
        if (orb != null) return orb;
        return owning(client.getWidget(widgetId));
    }

    OrbTarget owning(Widget widget)
    {
        if (widget == null) return null;
        OrbTarget direct = OrbTarget.owning(widget.getId());
        if (direct != null) return direct;
        Set<Widget> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (; widget != null && visited.add(widget); widget = widget.getParent())
        {
            OrbTarget orb = OrbTarget.owning(widget.getId());
            if (orb != null) return orb;
        }
        return null;
    }

    OrbTarget forHooks(Collection<Integer> hooks)
    {
        OrbTarget result = null;
        for (int id : hooks)
        {
            // Whole interfaces and unrelated hooks are not evidence that an overlay
            // belongs exclusively to an orb, even when other hooks do.
            if ((id & 0xffff) == 0xffff) return null;
            OrbTarget orb = owning(id);
            if (orb == null || result != null && result != orb) return null;
            result = orb;
        }
        return result;
    }

    List<Widget> roots(OrbTarget orb)
    {
        List<Widget> roots = new ArrayList<>();
        for (int id : orb.widgets)
        {
            Widget widget = client.getWidget(id);
            if (widget != null) roots.add(widget);
        }
        return roots;
    }

    boolean isMouseOver(OrbTarget orb)
    {
        net.runelite.api.Point mouse = client.getMouseCanvasPosition();
        if (mouse == null) return false;
        for (int id : orb.widgets)
        {
            Widget widget = client.getWidget(id);
            if (widget == null || widget.isHidden()) continue;
            java.awt.Rectangle bounds = widget.getBounds();
            if (bounds != null && bounds.contains(mouse.getX(), mouse.getY())) return true;
        }
        return false;
    }

    OrbTarget forMenu(MenuEntry entry)
    {
        MenuAction action = entry.getType();
        if (action == null || action == MenuAction.CANCEL || action == MenuAction.RUNELITE_PLAYER) return null;
        // Actor/object menu coordinates can numerically equal a widget ID.
        // Only widget and plugin actions can claim widget ownership.
        String name = action.name();
        if (name.startsWith("WIDGET_TARGET_ON_")) return null;
        if (action != MenuAction.CC_OP && action != MenuAction.CC_OP_LOW_PRIORITY
            && !name.startsWith("WIDGET_") && !name.startsWith("RUNELITE")) return null;
        OrbTarget orb = owning(entry.getWidget());
        return orb != null ? orb : owning(entry.getParam1());
    }
}
