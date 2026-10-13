package com.orbclickthrough;

import java.lang.reflect.Field;
import net.runelite.api.Client;
import net.runelite.api.Menu;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import org.junit.Test;

import static org.mockito.Mockito.*;

public class OrbMenuTest
{
    private final Client client = mock(Client.class);
    private final Menu menu = mock(Menu.class);
    private final OrbClickthroughPlugin plugin = new OrbClickthroughPlugin();

    private void configure(boolean manageSpecial) throws Exception
    {
        set("client", client);
        set("config", new OrbClickthroughConfig()
        {
            @Override public boolean manageSpecialAttackOrb() { return manageSpecial; }
        });
        when(client.getMenu()).thenReturn(menu);
        Widget spec = mock(Widget.class);
        when(spec.getId()).thenReturn(InterfaceID.Orbs.SPECBUTTON);
        when(client.getWidget(InterfaceID.Orbs.SPECBUTTON)).thenReturn(spec);
    }

    private void set(String name, Object value) throws Exception
    {
        Field field = OrbClickthroughPlugin.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(plugin, value);
    }

    private MenuEntry entry(String option, String target, int widgetId)
    {
        MenuEntry entry = mock(MenuEntry.class);
        when(entry.getOption()).thenReturn(option);
        when(entry.getTarget()).thenReturn(target);
        when(entry.getParam1()).thenReturn(widgetId);
        return entry;
    }

    @Test
    public void sailingReleaseIsFilteredWithoutRemovingWorldActions() throws Exception
    {
        configure(true);
        MenuEntry release = entry("Release", "<col=ffffff>Wind mote</col>", InterfaceID.Orbs.SPECBUTTON);
        MenuEntry worldRelease = entry("Release", "Wind mote", 123);
        MenuEntry attack = entry("Attack", "Goblin", 0);
        when(menu.getMenuEntries()).thenReturn(new MenuEntry[]{worldRelease, attack, release});
        plugin.onPostMenuSort(new PostMenuSort());
        verify(menu).setMenuEntries(new MenuEntry[]{worldRelease, attack});
    }

    @Test
    public void unmanagedSailingOrbKeepsItsAction() throws Exception
    {
        configure(false);
        MenuEntry release = entry("Release", "Wind mote", InterfaceID.Orbs.SPECBUTTON);
        when(menu.getMenuEntries()).thenReturn(new MenuEntry[]{release});
        plugin.onPostMenuSort(new PostMenuSort());
        verify(menu, never()).setMenuEntries(any());
    }
}
