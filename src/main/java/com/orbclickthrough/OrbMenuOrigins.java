package com.orbclickthrough;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import net.runelite.api.Client;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.MenuEntryAdded;

/** Remembers which orb's menu event produced an entry, even without a widget ID. */
final class OrbMenuOrigins
{
    private final Client client;
    private final OrbCompatibilityRegistry registry;
    private final Map<MenuEntry, Origin> origins = new IdentityHashMap<>();
    private final Deque<Scope> scopes = new ArrayDeque<>();

    OrbMenuOrigins(Client client, OrbCompatibilityRegistry registry)
    {
        this.client = client;
        this.registry = registry;
    }

    void begin(MenuEntryAdded event)
    {
        MenuEntry source = event.getMenuEntry();
        // A native addition can reuse the same Java object for a different action.
        if (source.getType() == MenuAction.CANCEL && scopes.isEmpty()) origins.clear();
        origins.remove(source);
        if (client.isMenuOpen()) return;
        OrbTarget orb = registry.forMenu(source);
        Scope parent = scopes.peek();
        Menu menu = client.getMenu();
        if (menu == null) return;
        if (orb == null && parent != null && parent.menu == menu
            && !parent.before.contains(source) && !parent.nested.contains(source)) orb = parent.orb;
        // The usual scene-entry path needs no snapshots or scope allocations.
        if (orb == null && parent == null) return;
        scopes.push(new Scope(event, menu, orb));
    }

    void finish(MenuEntryAdded event)
    {
        Scope scope = scopes.peek();
        if (scope == null || scope.event != event) return;
        scopes.pop();
        if (scope.menu != client.getMenu() || client.isMenuOpen()) return;
        Scope parent = scopes.peek();
        for (MenuEntry entry : scope.menu.getMenuEntries())
        {
            if (entry != event.getMenuEntry() && scope.before.contains(entry)) continue;
            if (!scope.nested.contains(entry))
            {
                origins.remove(entry);
                if (scope.orb != null && entry.getType() != MenuAction.CANCEL)
                    origins.put(entry, new Origin(scope.menu, scope.orb, entry));
            }
            // Nested events have their own origin; the outer event must not claim them.
            if (parent != null && parent.menu == scope.menu) parent.nested.add(entry);
        }
        if (parent != null && parent.menu == scope.menu) parent.nested.addAll(scope.nested);
    }

    OrbTarget owning(MenuEntry entry)
    {
        Origin origin = origins.get(entry);
        if (origin == null) return null;
        if (origin.menu == client.getMenu() && origin.matches(entry)) return origin.orb;
        origins.remove(entry);
        return null;
    }

    void prune(Menu menu, MenuEntry[] entries)
    {
        if (origins.isEmpty()) return;
        Set<MenuEntry> present = identitySet();
        Collections.addAll(present, entries);
        origins.entrySet().removeIf(e -> e.getValue().menu != menu || !present.contains(e.getKey())
            || !e.getValue().matches(e.getKey()));
    }

    void clear() { scopes.clear(); origins.clear(); }

    private static Set<MenuEntry> identitySet()
    {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }

    private static final class Scope
    {
        final MenuEntryAdded event;
        final Menu menu;
        final OrbTarget orb;
        final Set<MenuEntry> before = identitySet(), nested = identitySet();

        Scope(MenuEntryAdded event, Menu menu, OrbTarget orb)
        {
            this.event = event;
            this.menu = menu;
            this.orb = orb;
            Collections.addAll(before, menu.getMenuEntries());
        }
    }

    private static final class Origin
    {
        final Menu menu, submenu;
        final OrbTarget orb;
        final MenuAction type;
        final int identifier, param0, param1, worldView, item;
        final String option, target;
        final Consumer<MenuEntry> callback;

        Origin(Menu menu, OrbTarget orb, MenuEntry entry)
        {
            this.menu = menu;
            this.orb = orb;
            type = entry.getType();
            identifier = entry.getIdentifier(); param0 = entry.getParam0(); param1 = entry.getParam1();
            worldView = entry.getWorldViewId(); item = entry.getItemId();
            option = entry.getOption(); target = entry.getTarget(); callback = entry.onClick(); submenu = entry.getSubMenu();
        }

        boolean matches(MenuEntry entry)
        {
            // Text is compared only to detect recycled slots, never to classify an action.
            return type == entry.getType() && identifier == entry.getIdentifier() && param0 == entry.getParam0()
                && param1 == entry.getParam1() && worldView == entry.getWorldViewId() && item == entry.getItemId()
                && Objects.equals(option, entry.getOption()) && Objects.equals(target, entry.getTarget())
                && callback == entry.onClick() && submenu == entry.getSubMenu();
        }
    }
}
