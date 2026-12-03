package com.orbclickthrough;

import java.awt.Rectangle;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.Point;
import net.runelite.api.events.MenuEntryAdded;
import net.runelite.api.events.MenuShouldLeftClick;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.eventbus.EventBus;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import static com.orbclickthrough.MenuTestSupport.entry;
import static com.orbclickthrough.OrbAppearanceTest.set;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class OrbPluginMenusTest
{
    private final Client client = mock(Client.class);
    private final OrbClickthroughConfig config = mock(OrbClickthroughConfig.class);
    private final OrbClickthroughPlugin plugin = new OrbClickthroughPlugin();
    private final OrbInputController input = new OrbInputController(new OrbCompatibilityRegistry(client), plugin, client);
    private final EventBus bus = new EventBus(error -> { throw new AssertionError(error); });
    private final MenuEntry cancel = entry(MenuAction.CANCEL, null, 0);
    private final MenuEntry walk = entry(MenuAction.WALK, null, 0);
    private final MenuEntry source = entry(MenuAction.CC_OP, null, InterfaceID.Orbs.ORB_PRAYER).setOption("Native orb");
    private MenuTestSupport.State state;

    @Before public void setup() throws Exception
    {
        when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
        when(client.getMouseCanvasPosition()).thenReturn(new Point(20, 20));
        when(config.activationMode()).thenReturn(OrbClickthroughActivationMode.HOLD_TO_RESTORE_CLICKS);
        when(config.managePrayerOrb()).thenReturn(true);
        Widget prayer = mock(Widget.class);
        when(prayer.getId()).thenReturn(InterfaceID.Orbs.ORB_PRAYER);
        when(prayer.getBounds()).thenReturn(new Rectangle(10, 10, 40, 40));
        when(client.getWidget(InterfaceID.Orbs.ORB_PRAYER)).thenReturn(prayer);
        set(plugin, "client", client);
        set(plugin, "config", config);
        set(plugin, "running", true);
        set(plugin, "orbInput", input);
        bus.register(plugin);
        bus.register(MenuEntryAdded.class, plugin::onMenuEntryAddedStart, Float.POSITIVE_INFINITY);
        bus.register(MenuEntryAdded.class, plugin::onMenuEntryAddedEnd, Float.NEGATIVE_INFINITY);
        bus.register(PostMenuSort.class, plugin::onPostMenuSortStart, Float.POSITIVE_INFINITY);
        state = MenuTestSupport.install(client, cancel, walk, source);
    }

    @Test public void widgetlessOrbEntriesLosePriorityButUnrelatedPluginActionsKeepIt()
    {
        MenuEntry unrelated = entry(MenuAction.RUNELITE_HIGH_PRIORITY, null, 0).setOption("Scene plugin command");
        state.entries.set(new MenuEntry[]{cancel, walk, unrelated, source});
        AtomicInteger callbacks = new AtomicInteger();
        Consumer<MenuEntry> callback = e -> callbacks.incrementAndGet();
        bus.register(MenuEntryAdded.class, event -> {
            for (MenuAction type : new MenuAction[]{MenuAction.RUNELITE, MenuAction.RUNELITE_HIGH_PRIORITY,
                MenuAction.RUNELITE_LOW_PRIORITY, MenuAction.RUNELITE_OVERLAY, MenuAction.RUNELITE_OVERLAY_CONFIG})
                state.menu.createMenuEntry(-1).setType(type).setOption("An arbitrary future option")
                    .setForceLeftClick(true).onClick(callback);
        }, 0);
        bus.post(new MenuEntryAdded(source));
        bus.post(new PostMenuSort());
        assertEquals(9, state.entries.get().length);
        assertSame(walk, state.entries.get()[7]);
        assertSame(unrelated, state.entries.get()[8]);
        assertFalse(unrelated.isDeprioritized());
        for (MenuEntry option : state.entries.get())
            if (option.onClick() == callback)
            {
                assertTrue(option.isDeprioritized());
                assertFalse(option.isForceLeftClick());
                option.onClick().accept(option);
            }
        assertEquals(5, callbacks.get());
        verify(state.menu, never()).removeMenuEntry(any());
    }

    @Test public void rewrittenSourceAndSubmenuKeepTheirOriginAndCallbacks()
    {
        AtomicInteger called = new AtomicInteger();
        Consumer<MenuEntry> callback = e -> called.incrementAndGet();
        bus.register(MenuEntryAdded.class, event -> {
            source.setType(MenuAction.RUNELITE_HIGH_PRIORITY).setParam1(0).setOption("Changed by producer")
                .setWorldViewId(7).setItemId(42).setForceLeftClick(true).onClick(callback);
            Menu children = source.createSubMenu();
            children.createMenuEntry(-1).setType(MenuAction.RUNELITE).setOption("Child").onClick(callback);
        }, 0);
        bus.post(new MenuEntryAdded(source));
        Menu children = source.getSubMenu();
        bus.post(new PostMenuSort());
        assertArrayEquals(new MenuEntry[]{cancel, source, walk}, state.entries.get());
        assertSame(children, source.getSubMenu());
        assertEquals(7, source.getWorldViewId());
        assertEquals(42, source.getItemId());
        source.onClick().accept(source);
        children.getMenuEntries()[0].onClick().accept(children.getMenuEntries()[0]);
        assertEquals(2, called.get());
    }

    @Test public void nestedEventsKeepDifferentOrbsAndUnrelatedActionsSeparate()
    {
        MenuEntry map = entry(MenuAction.CC_OP, null, InterfaceID.Orbs.ORB_WORLDMAP);
        MenuEntry unrelated = entry(MenuAction.RUNELITE, null, 0).setOption("Scene plugin");
        state.entries.set(new MenuEntry[]{cancel, walk, unrelated, map, source});
        bus.register(MenuEntryAdded.class, event -> {
            if (event.getMenuEntry() == source)
            {
                bus.post(new MenuEntryAdded(map));
                bus.post(new MenuEntryAdded(unrelated));
                state.menu.createMenuEntry(-1).setType(MenuAction.RUNELITE).setOption("Prayer child");
            }
            else state.menu.createMenuEntry(-1).setType(MenuAction.RUNELITE)
                .setOption(event.getMenuEntry() == map ? "Map child" : "Scene child");
        }, 0);
        bus.post(new MenuEntryAdded(source));
        bus.post(new PostMenuSort());
        assertEquals(8, state.entries.get().length);
        assertTrue(option("Prayer child").isDeprioritized());
        assertFalse(option("Map child").isDeprioritized());
        assertFalse(option("Scene child").isDeprioritized());
        assertSame(option("Scene child"), state.entries.get()[7]);
    }

    @Test public void hotkeyAndOrbSelectionControlThePolicyWithoutLosingProvenance() throws Exception
    {
        bus.register(MenuEntryAdded.class, event -> state.menu.createMenuEntry(-1).setType(MenuAction.RUNELITE)
            .setOption("Widgetless option").setForceLeftClick(true), 0);
        set(plugin, "hotkeyHeld", true);
        bus.post(new MenuEntryAdded(source));
        MenuEntry custom = option("Widgetless option");
        bus.post(new PostMenuSort());
        assertFalse(custom.isDeprioritized());
        set(plugin, "hotkeyHeld", false);
        bus.post(new PostMenuSort());
        assertTrue(custom.isDeprioritized());
        assertSame(walk, state.entries.get()[3]);
        set(plugin, "hotkeyHeld", true);
        bus.post(new PostMenuSort());
        assertFalse(custom.isDeprioritized());
        assertTrue(custom.isForceLeftClick());
        assertSame(custom, state.entries.get()[3]);
        when(config.managePrayerOrb()).thenReturn(false);
        set(plugin, "hotkeyHeld", false);
        bus.post(new PostMenuSort());
        assertFalse(custom.isDeprioritized());
    }

    @Test public void nestedSortingCannotDiscardTheProducingOrbEvent()
    {
        bus.register(MenuEntryAdded.class, event -> {
            bus.post(new PostMenuSort());
            input.restore(); // Like a state update during a script run by the producer.
            state.menu.createMenuEntry(-1).setType(MenuAction.RUNELITE).setOption("After nested sort");
        }, 0);
        bus.post(new MenuEntryAdded(source));
        bus.post(new PostMenuSort());
        assertTrue(option("After nested sort").isDeprioritized());
        assertSame(walk, state.entries.get()[3]);
    }

    @Test public void reusedNativeSlotsCannotInheritAnOldOrbOrigin()
    {
        Consumer<MenuEntry> callback = e -> {};
        EventBus.Subscriber producer = bus.register(MenuEntryAdded.class, event -> state.menu.createMenuEntry(-1)
            .setType(MenuAction.RUNELITE).setOption("Same text").onClick(callback), 0);
        bus.post(new MenuEntryAdded(source));
        MenuEntry reused = option("Same text");
        bus.unregister(producer);
        state.entries.set(new MenuEntry[]{cancel, walk, reused});
        // Even identical data is a new native addition, not the old orb's child.
        bus.post(new MenuEntryAdded(reused));
        bus.post(new PostMenuSort());
        assertSame(reused, state.entries.get()[2]);
        assertFalse(reused.isDeprioritized());
    }

    @Test public void changedOrRemovedEntriesCannotRetainStaleOrigins()
    {
        bus.register(MenuEntryAdded.class, event -> state.menu.createMenuEntry(-1).setType(MenuAction.RUNELITE)
            .setOption("Old orb child").onClick(e -> {}), 0);
        bus.post(new MenuEntryAdded(source));
        MenuEntry reused = option("Old orb child");
        reused.setParam0(999).setOption("New unrelated action").onClick(e -> {});
        bus.post(new PostMenuSort());
        assertFalse(reused.isDeprioritized());
        assertSame(reused, state.entries.get()[3]);

        bus.post(new MenuEntryAdded(source));
        MenuEntry removed = option("Old orb child");
        state.menu.removeMenuEntry(removed);
        bus.post(new PostMenuSort());
        state.entries.set(new MenuEntry[]{cancel, walk, removed});
        bus.post(new PostMenuSort());
        assertFalse(removed.isDeprioritized());
        assertSame(removed, state.entries.get()[2]);
    }

    @Test public void cancelAndLifecycleCleanupDiscardPreviousMenuOrigins()
    {
        EventBus.Subscriber producer = bus.register(MenuEntryAdded.class, event -> state.menu.createMenuEntry(-1)
            .setType(MenuAction.RUNELITE).setOption("Old child"), 0);
        bus.post(new MenuEntryAdded(source));
        MenuEntry child = option("Old child");
        bus.unregister(producer);
        bus.post(new MenuEntryAdded(cancel));
        state.entries.set(new MenuEntry[]{cancel, walk, child});
        bus.post(new PostMenuSort());
        assertFalse(child.isDeprioritized());

        state.entries.set(new MenuEntry[]{cancel, walk, source});
        input.entryAddedStart(new MenuEntryAdded(source));
        child = state.menu.createMenuEntry(-1).setType(MenuAction.RUNELITE);
        input.clear(); // Also abandons any partially delivered event from the old session.
        state.entries.set(new MenuEntry[]{cancel, walk, child});
        bus.post(new PostMenuSort());
        assertFalse(child.isDeprioritized());
    }

    @Test public void finalClickCheckRepairsLatePromotionAndRetainsSceneRightClickPreferences()
    {
        bus.post(new PostMenuSort());
        bus.register(MenuShouldLeftClick.class, event -> {
            source.setForceLeftClick(true).setDeprioritized(false);
            state.menu.setMenuEntries(new MenuEntry[]{cancel, walk, source});
            event.setForceRightClick(true); // For example, the user's scene right-click preference.
        }, -2000);
        MenuShouldLeftClick event = new MenuShouldLeftClick();
        bus.post(event);
        assertArrayEquals(new MenuEntry[]{cancel, source, walk}, state.entries.get());
        assertTrue(event.isForceRightClick());
        assertTrue(source.isDeprioritized());
        assertFalse(source.isForceLeftClick());
        input.restore();
        assertArrayEquals(new MenuEntry[]{cancel, walk, source}, state.entries.get());
        assertFalse(source.isDeprioritized());
    }

    @Test public void finalClickCheckLeavesAnOpenMenuAlone()
    {
        when(client.isMenuOpen()).thenReturn(true);
        bus.post(new MenuShouldLeftClick());
        assertArrayEquals(new MenuEntry[]{cancel, walk, source}, state.entries.get());
        verify(state.menu, never()).setMenuEntries(any());
    }

    @Test public void subscribersOutsideTheOldPriorityRangeCannotBypassRecoveryOrOrbPriority()
    {
        bus.register(PostMenuSort.class, event -> state.menu.setMenuEntries(new MenuEntry[]{cancel, source}), 2000);
        bus.register(PostMenuSort.class, event -> state.menu.createMenuEntry(-1).setType(MenuAction.RUNELITE_HIGH_PRIORITY)
            .setParam1(InterfaceID.Orbs.ORB_PRAYER).setOption("Late producer").setForceLeftClick(true), -2000);
        bus.post(new PostMenuSort());
        assertEquals(4, state.entries.get().length);
        assertSame(walk.getType(), state.entries.get()[3].getType());
        assertTrue(option("Late producer").isDeprioritized());
        assertFalse(option("Late producer").isForceLeftClick());
    }

    @Test public void restoringAnAlreadyDeprioritizedOrbAlsoRestoresItsOriginalOrder()
    {
        source.setDeprioritized(true);
        bus.post(new PostMenuSort());
        assertArrayEquals(new MenuEntry[]{cancel, source, walk}, state.entries.get());
        input.restore();
        assertArrayEquals(new MenuEntry[]{cancel, walk, source}, state.entries.get());
        assertTrue(source.isDeprioritized());
    }

    @Test public void everyNativeWorldMapRootBackingAndButtonSupportsPluginEntries()
    {
        when(config.manageWorldMapOrb()).thenReturn(true);
        for (int id : OrbTarget.WORLD_MAP.widgets)
        {
            input.clear();
            MenuEntry custom = entry(MenuAction.RUNELITE_HIGH_PRIORITY, null, id).setForceLeftClick(true);
            state.entries.set(new MenuEntry[]{cancel, walk, custom});
            bus.post(new PostMenuSort());
            assertArrayEquals("Widget " + id, new MenuEntry[]{cancel, custom, walk}, state.entries.get());
            assertTrue(custom.isDeprioritized());
            assertFalse(custom.isForceLeftClick());
        }
    }

    @Test @SuppressWarnings({"unchecked", "rawtypes"})
    public void installedMapPluginOptionsStayBehindTheSceneWithoutChangingItsCallbacks() throws Exception
    {
        Class<?> type;
        try { type = Class.forName("com.hdmapreforged.HdMapReforgedPlugin"); }
        catch (ClassNotFoundException missing) { Assume.assumeNoException(missing); return; }
        Object producer = type.getDeclaredConstructor().newInstance();
        Object mapConfig = mock(Class.forName("com.hdmapreforged.MapConfig"), call -> {
            if (call.getMethod().getName().equals("orbOpensMap")) return true;
            return RETURNS_DEFAULTS.answer(call);
        });
        set(producer, "client", client);
        set(producer, "config", mapConfig);
        when(config.manageWorldMapOrb()).thenReturn(true);
        bus.register(producer);
        for (int id : new int[]{InterfaceID.Orbs.ORB_WORLDMAP, InterfaceID.Orbs.WORLDMAP,
            InterfaceID.OrbsNomap.ORB_WORLDMAP, InterfaceID.OrbsOsm.ORB_WORLDMAP,
            InterfaceID.OrbsOsmNomap.ORB_WORLDMAP})
        {
            input.clear();
            MenuEntry nativeMap = entry(MenuAction.CC_OP, null, id).setOption("World map");
            state.entries.set(new MenuEntry[]{cancel, walk, nativeMap});
            bus.post(new MenuEntryAdded(nativeMap));
            MenuEntry[] created = Arrays.stream(state.entries.get()).filter(e -> e.onClick() != null).toArray(MenuEntry[]::new);
            assertEquals("Installed plugin should add its two map commands", 2, created.length);
            Consumer[] callbacks = Arrays.stream(created).map(MenuEntry::onClick).toArray(Consumer[]::new);
            bus.post(new PostMenuSort());
            assertSame(walk, state.entries.get()[state.entries.get().length - 1]);
            assertEquals(5, state.entries.get().length);
            for (int i = 0; i < created.length; i++)
            {
                assertTrue(Arrays.asList(state.entries.get()).contains(created[i]));
                assertTrue(created[i].isDeprioritized());
                assertSame(callbacks[i], created[i].onClick());
            }
        }
    }

    private MenuEntry option(String text)
    {
        return Arrays.stream(state.entries.get()).filter(e -> text.equals(e.getOption())).findFirst().orElseThrow(AssertionError::new);
    }
}
