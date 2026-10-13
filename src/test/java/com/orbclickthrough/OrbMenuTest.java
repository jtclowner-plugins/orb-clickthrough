package com.orbclickthrough;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.MenuOpened;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import org.junit.Test;

import static org.mockito.Mockito.*;
import static org.junit.Assert.*;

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

    private List<MenuEntry> liveMenu(MenuEntry... entries)
    {
        List<MenuEntry> live = new ArrayList<>(Arrays.asList(entries));
        when(menu.getMenuEntries()).thenAnswer(invocation -> live.toArray(new MenuEntry[0]));
        doAnswer(invocation -> {
            live.clear();
            live.addAll(Arrays.asList(invocation.getArgument(0)));
            return null;
        }).when(menu).setMenuEntries(any());
        when(menu.createMenuEntry(anyInt())).thenAnswer(invocation -> {
            MenuEntry created = mock(MenuEntry.class, RETURNS_SELF);
            live.add(invocation.getArgument(0), created);
            return created;
        });
        return live;
    }

    private void enableMenuRestore() throws Exception
    {
        configure(true);
        set("running", true);
        when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
    }

    @Test
    public void rightClickRestoresSnapshotBelowWorldActionsWithOriginalParametersAndCallback() throws Exception
    {
        enableMenuRestore();
        MenuEntry cancel = entry("Cancel", "", 0);
        when(cancel.getType()).thenReturn(MenuAction.CANCEL);
        MenuEntry pickup = entry("Take", "Coins", 0);
        MenuEntry talk = entry("Talk-to", "Guide", 0);
        MenuEntry release = entry("Release", "Wind mote", InterfaceID.Orbs.SPECBUTTON);
        when(release.getType()).thenReturn(MenuAction.CC_OP);
        when(release.getIdentifier()).thenReturn(1);
        when(release.getParam0()).thenReturn(-1);
        when(release.getItemId()).thenReturn(-1);
        when(release.getWorldViewId()).thenReturn(42);
        Consumer<MenuEntry> callback = mock(Consumer.class);
        when(release.onClick()).thenReturn(callback);
        List<MenuEntry> live = liveMenu(cancel, pickup, talk, release);

        plugin.onPostMenuSort(new PostMenuSort());
        assertEquals(Arrays.asList(cancel, pickup, talk), live);
        // Simulate the client reusing the removed entry for a different action.
        when(release.getOption()).thenReturn("Attack");
        when(release.getParam1()).thenReturn(999);
        MenuOpened opened = new MenuOpened();
        plugin.onMenuOpened(opened);

        assertEquals(4, live.size());
        assertSame(cancel, live.get(0));
        assertSame(pickup, live.get(2));
        assertSame(talk, live.get(3));
        MenuEntry restored = live.get(1);
        verify(restored).setOption("Release");
        verify(restored).setTarget("Wind mote");
        verify(restored).setType(MenuAction.CC_OP);
        verify(restored).setIdentifier(1);
        verify(restored).setParam0(-1);
        verify(restored).setParam1(InterfaceID.Orbs.SPECBUTTON);
        verify(restored).setItemId(-1);
        verify(restored).setWorldViewId(42);
        verify(restored).setForceLeftClick(false);
        verify(restored).setDeprioritized(true);
        verify(restored).onClick(callback);
        assertArrayEquals(live.toArray(new MenuEntry[0]), opened.getMenuEntries());
        // Repeated notifications must not duplicate the restored options.
        plugin.onMenuOpened(opened);
        assertEquals(4, live.size());
    }

    @Test
    public void orbCannotBecomeDefaultLeftClickWhenNoWorldActionsExist() throws Exception
    {
        enableMenuRestore();
        MenuEntry cancel = entry("Cancel", "", 0);
        when(cancel.getType()).thenReturn(MenuAction.CANCEL);
        MenuEntry release = entry("Release", "Wind mote", InterfaceID.Orbs.SPECBUTTON);
        List<MenuEntry> live = liveMenu(cancel, release);
        plugin.onPostMenuSort(new PostMenuSort());
        assertEquals(Arrays.asList(cancel), live);
        plugin.onMenuOpened(new MenuOpened());
        assertEquals(2, live.size());
        assertSame(cancel, live.get(0));
    }

    @Test
    public void restoringClicksBeforeOpeningMenuDoesNotReinsertCachedActions() throws Exception
    {
        enableMenuRestore();
        MenuEntry release = entry("Release", "Wind mote", InterfaceID.Orbs.SPECBUTTON);
        List<MenuEntry> live = liveMenu(release);
        plugin.onPostMenuSort(new PostMenuSort());
        set("hotkeyHeld", true);
        plugin.onMenuOpened(new MenuOpened());
        assertTrue(live.isEmpty());
        verify(menu, never()).createMenuEntry(anyInt());
    }
}
