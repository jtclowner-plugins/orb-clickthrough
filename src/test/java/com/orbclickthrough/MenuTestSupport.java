package com.orbclickthrough;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import net.runelite.api.Client;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.widgets.Widget;
import static org.mockito.Mockito.*;

final class MenuTestSupport
{
    static MenuEntry entry(MenuAction type, Widget widget, int id)
    {
        Map<String, Object> values = new HashMap<>();
        values.put("Type", type);
        values.put("Widget", widget);
        values.put("Param1", id);
        return mock(MenuEntry.class, call -> {
            String name = call.getMethod().getName();
            if (name.equals("createSubMenu"))
            {
                Menu submenu = new State().menu;
                values.put("SubMenu", submenu);
                return submenu;
            }
            if (name.equals("onClick"))
            {
                if (call.getArguments().length == 0) return values.get("Callback");
                values.put("Callback", call.getArgument(0));
                return call.getMock();
            }
            if (name.startsWith("set"))
            {
                values.put(name.substring(3), call.getArgument(0));
                return call.getMock();
            }
            if (name.startsWith("get") || name.startsWith("is"))
            {
                Object value = values.get(name.substring(name.startsWith("get") ? 3 : 2));
                if (value != null) return value;
                if (call.getMethod().getReturnType() == int.class) return 0;
                if (call.getMethod().getReturnType() == boolean.class) return false;
                return null;
            }
            return RETURNS_DEFAULTS.answer(call);
        });
    }

    static State install(Client client, MenuEntry... entries)
    {
        State state = new State(entries);
        when(client.getMenu()).thenReturn(state.menu);
        return state;
    }

    static final class State
    {
        final Menu menu = mock(Menu.class);
        final AtomicReference<MenuEntry[]> entries;
        State(MenuEntry... original)
        {
            entries = new AtomicReference<>(original);
            when(menu.getMenuEntries()).thenAnswer(i -> entries.get());
            doAnswer(i -> { entries.set(i.getArgument(0)); return null; }).when(menu).setMenuEntries(any());
            when(menu.createMenuEntry(anyInt())).thenAnswer(i -> {
                MenuEntry created = entry(MenuAction.UNKNOWN, null, 0);
                ArrayList<MenuEntry> updated = new ArrayList<>(Arrays.asList(entries.get()));
                int index = i.getArgument(0);
                updated.add(index < 0 ? updated.size() + index + 1 : index, created);
                entries.set(updated.toArray(new MenuEntry[0]));
                return created;
            });
            doAnswer(i -> {
                MenuEntry removed = i.getArgument(0);
                entries.set(Arrays.stream(entries.get()).filter(entry -> entry != removed).toArray(MenuEntry[]::new));
                return null;
            }).when(menu).removeMenuEntry(any());
        }
    }
}
