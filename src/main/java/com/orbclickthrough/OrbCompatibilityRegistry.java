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

}
