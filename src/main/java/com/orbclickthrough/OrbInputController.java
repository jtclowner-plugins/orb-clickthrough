package com.orbclickthrough;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Client;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.Point;
import net.runelite.api.events.MenuEntryAdded;
import net.runelite.api.widgets.Widget;

/** Keeps orb actions available while giving the scene priority in a selected orb's input area. */
@Singleton
class OrbInputController
{
    private final OrbCompatibilityRegistry registry;
    private final OrbClickthroughPlugin plugin;
    private final Client client;
    private final OrbMenuOrigins origins;
    private final Map<MenuEntry, SavedEntry> changed = new IdentityHashMap<>();
    private final List<SavedEntry> preserved = new ArrayList<>();
    private Menu sortingMenu, orderedMenu;
    private MenuEntry[] beforeOrder, afterOrder;
    private int depth;
    private boolean orbContext;

    @Inject
    OrbInputController(OrbCompatibilityRegistry registry, OrbClickthroughPlugin plugin, Client client)
    {
        this.registry = registry;
        this.plugin = plugin;
        this.client = client;
        origins = new OrbMenuOrigins(client, registry);
    }

    void entryAddedStart(MenuEntryAdded event) { origins.begin(event); }
    void entryAddedEnd(MenuEntryAdded event) { origins.finish(event); }

    void beginMenu()
    {
        if (client.isMenuOpen()) return;
        if (depth++ != 0) return;
        restoreEdits();
        sortingMenu = client.getMenu();
        if (sortingMenu == null) return;
        orbContext = overManagedOrb();
        MenuEntry[] entries = sortingMenu.getMenuEntries();
        origins.prune(sortingMenu, entries);
        for (MenuEntry entry : entries) orbContext = orbContext || owned(entry);
        for (MenuEntry entry : entries)
        {
            // Leave unrelated widget menus under their owner's control. Preserve
            // every non-widget, non-orb action without enumerating world opcodes.
            if (entry.getWidget() == null && !orbAction(entry, orbContext, 0)) preserved.add(new SavedEntry(entry));
        }
    }

    void finishMenu()
    {
        if (depth == 0 || --depth != 0) return;
        try
        {
            if (sortingMenu == null || sortingMenu != client.getMenu() || client.isMenuOpen()) return;
            MenuEntry[] current = sortingMenu.getMenuEntries();
            for (MenuEntry entry : current) orbContext = orbContext || owned(entry);
            if (!orbContext) return;

            // RuneLite entries refer to reusable menu slots. Snapshot action data
            // before replacement-orb subscribers remove or reuse those slots.
            Map<SavedEntry, MenuEntry> surviving = new HashMap<>();
            Map<MenuEntry, SavedEntry> retained = new IdentityHashMap<>();
            for (MenuEntry entry : current)
                if (!orbAction(entry, orbContext, 0))
                {
                    SavedEntry saved = new SavedEntry(entry);
                    surviving.put(saved, entry);
                    retained.put(entry, saved);
                }
            Map<MenuEntry, ArrayDeque<SavedEntry>> missing = new IdentityHashMap<>();
            MenuEntry next = null;
            for (int i = preserved.size() - 1; i >= 0; i--)
            {
                SavedEntry saved = preserved.get(i);
                MenuEntry present = surviving.get(saved);
                SavedEntry sameObject = retained.get(saved.source);
                if (present == null && sameObject != null && saved.sameTarget(sameObject)) present = saved.source;
                if (present != null) next = present;
                else missing.computeIfAbsent(next, key -> new ArrayDeque<>()).addFirst(saved);
            }
            List<MenuEntry> combined = new ArrayList<>(current.length + preserved.size());
            for (MenuEntry entry : current)
            {
                restoreMissing(missing.get(entry), combined);
                combined.add(entry);
            }
            restoreMissing(missing.get(null), combined);

            prioritize(sortingMenu, current, combined.toArray(new MenuEntry[0]), orbContext);
        }
        finally { abort(); }
    }

    void prioritizeForClick()
    {
        // Some plugins promote their entry after PostMenuSort. Recheck the final
        // default without repeating recovery or changing other actions' order.
        if (!shouldForceMenu()) return;
        Menu menu = client.getMenu();
        MenuEntry[] entries = menu.getMenuEntries();
        prioritize(menu, entries, entries, true);
    }

    private void prioritize(Menu menu, MenuEntry[] current, MenuEntry[] combined, boolean context)
    {
        List<MenuEntry> low = new ArrayList<>(), normal = new ArrayList<>(), cancel = new ArrayList<>();
        for (MenuEntry entry : combined)
        {
            if (entry.getType() == MenuAction.CANCEL) cancel.add(entry);
            else if (orbAction(entry, context, 0))
            {
                SavedEntry previous = changed.get(entry);
                if (previous == null || !previous.matches(entry)) changed.put(entry, new SavedEntry(entry));
                entry.setDeprioritized(true);
                entry.setForceLeftClick(false);
                low.add(entry);
            }
            else normal.add(entry);
        }
        cancel.addAll(low);
        cancel.addAll(normal);
        MenuEntry[] ordered = cancel.toArray(new MenuEntry[0]);
        if (!sameOrder(current, ordered)) menu.setMenuEntries(ordered);
        if (orderedMenu != menu || !sameOrder(current, afterOrder)) beforeOrder = combined;
        orderedMenu = menu;
        afterOrder = ordered;
    }

    private void restoreMissing(ArrayDeque<SavedEntry> missing, List<MenuEntry> combined)
    {
        if (missing != null)
            for (SavedEntry saved : missing) combined.add(saved.copyTo(sortingMenu.createMenuEntry(-1)));
    }

    boolean shouldForceMenu()
    {
        Menu menu = client.getMenu();
        if (menu == null || client.isMenuOpen()) return false;
        MenuEntry[] entries = menu.getMenuEntries();
        if (entries.length == 0) return false;
        MenuEntry top = entries[entries.length - 1];
        return orbAction(top, overManagedOrb(), 0);
    }

    void abort()
    {
        sortingMenu = null;
        preserved.clear();
        orbContext = false;
        depth = 0;
    }

    void restore()
    {
        abort();
        restoreEdits();
    }

    void clear()
    {
        restore();
        origins.clear();
    }

    private void restoreEdits()
    {
        boolean stillApplied = false;
        for (Map.Entry<MenuEntry, SavedEntry> change : changed.entrySet())
        {
            MenuEntry entry = change.getKey();
            SavedEntry saved = change.getValue();
            if (entry.isDeprioritized() && saved.matches(entry))
            {
                stillApplied = true;
                entry.setDeprioritized(saved.deprioritized);
                if (!entry.isForceLeftClick()) entry.setForceLeftClick(saved.forceLeftClick);
            }
        }
        if (stillApplied && orderedMenu != null && orderedMenu == client.getMenu() && !client.isMenuOpen()
            && sameOrder(orderedMenu.getMenuEntries(), afterOrder)) orderedMenu.setMenuEntries(beforeOrder);
        changed.clear();
        orderedMenu = null;
        beforeOrder = afterOrder = null;
    }

    private boolean owned(MenuEntry entry)
    {
        OrbTarget orb = registry.forMenu(entry);
        if (orb == null) orb = origins.owning(entry);
        return orb != null && plugin.isOrbClickThrough(orb.key);
    }

    private static boolean sameOrder(MenuEntry[] first, MenuEntry[] second)
    {
        if (second == null || first.length != second.length) return false;
        for (int i = 0; i < first.length; i++) if (first[i] != second[i]) return false;
        return true;
    }

    private boolean orbAction(MenuEntry entry, boolean context, int depth)
    {
        if (context && overlayAction(entry.getType()) || owned(entry)) return true;
        if (depth >= 16 || entry.getSubMenu() == null) return false;
        boolean hasActions = false;
        for (MenuEntry child : entry.getSubMenu().getMenuEntries())
        {
            if (child.getType() == MenuAction.CANCEL) continue;
            if (!orbAction(child, context, depth + 1)) return false;
            hasActions = true;
        }
        return hasActions;
    }

    private boolean overManagedOrb()
    {
        Point mouse = client.getMouseCanvasPosition();
        if (mouse == null) return false;
        for (OrbTarget orb : OrbTarget.values())
            if (plugin.isOrbClickThrough(orb.key))
                for (Widget root : registry.roots(orb))
                {
                    java.awt.Rectangle bounds = root.getBounds();
                    if (!root.isHidden() && bounds != null && bounds.contains(mouse.getX(), mouse.getY())) return true;
                }
        return false;
    }

    private static boolean overlayAction(MenuAction action)
    {
        return action == MenuAction.RUNELITE_OVERLAY || action == MenuAction.RUNELITE_OVERLAY_CONFIG;
    }

    private static final class SavedEntry
    {
        final MenuEntry source;
        final String option, target;
        final MenuAction type;
        final int identifier, param0, param1, worldView, item;
        final boolean forceLeftClick, deprioritized;
        final Consumer<MenuEntry> callback;
        final Menu submenu;

        SavedEntry(MenuEntry entry)
        {
            source = entry;
            option = entry.getOption(); target = entry.getTarget(); type = entry.getType();
            identifier = entry.getIdentifier(); param0 = entry.getParam0(); param1 = entry.getParam1();
            worldView = entry.getWorldViewId(); item = entry.getItemId();
            forceLeftClick = entry.isForceLeftClick(); deprioritized = entry.isDeprioritized(); callback = entry.onClick();
            submenu = entry.getSubMenu();
        }

        boolean matches(MenuEntry entry)
        {
            return type == entry.getType() && identifier == entry.getIdentifier() && param0 == entry.getParam0()
                && param1 == entry.getParam1() && worldView == entry.getWorldViewId() && item == entry.getItemId()
                && callback == entry.onClick() && submenu == entry.getSubMenu()
                && Objects.equals(option, entry.getOption()) && Objects.equals(target, entry.getTarget());
        }

        boolean sameTarget(SavedEntry other)
        {
            return type == other.type && identifier == other.identifier && param0 == other.param0 && param1 == other.param1
                && worldView == other.worldView && item == other.item;
        }

        MenuEntry copyTo(MenuEntry entry)
        {
            entry.setOption(option).setTarget(target).setType(type).setIdentifier(identifier)
                .setParam0(param0).setParam1(param1).setWorldViewId(worldView).setItemId(item)
                .setForceLeftClick(forceLeftClick).setDeprioritized(deprioritized).onClick(callback);
            if (submenu != null)
            {
                Menu copy = entry.createSubMenu();
                for (MenuEntry child : submenu.getMenuEntries()) new SavedEntry(child).copyTo(copy.createMenuEntry(-1));
            }
            return entry;
        }

        @Override public int hashCode()
        {
            int hash = Objects.hashCode(type);
            hash = 31 * hash + identifier;
            hash = 31 * hash + param0;
            hash = 31 * hash + param1;
            hash = 31 * hash + worldView;
            hash = 31 * hash + item;
            hash = 31 * hash + Objects.hashCode(option);
            hash = 31 * hash + Objects.hashCode(target);
            hash = 31 * hash + System.identityHashCode(callback);
            return 31 * hash + System.identityHashCode(submenu);
        }

        @Override public boolean equals(Object object)
        {
            if (!(object instanceof SavedEntry)) return false;
            SavedEntry other = (SavedEntry) object;
            return sameTarget(other) && callback == other.callback && submenu == other.submenu
                && Objects.equals(option, other.option) && Objects.equals(target, other.target);
        }
    }
}
