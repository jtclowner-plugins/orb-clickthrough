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
import net.runelite.api.events.MenuShouldLeftClick;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import org.junit.Before;
import org.junit.Test;
import static com.orbclickthrough.OrbAppearanceTest.set;
import static com.orbclickthrough.MenuTestSupport.entry;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class OrbMenuPriorityTest
{
    private final Client client = mock(Client.class);
    private final OrbClickthroughConfig config = mock(OrbClickthroughConfig.class);
    private final OrbClickthroughPlugin plugin = new OrbClickthroughPlugin();
    private final OrbInputController input = new OrbInputController(new OrbCompatibilityRegistry(client), plugin, client);
    private final Widget prayer = mock(Widget.class);

    @Before public void setup() throws Exception
    {
        when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
        when(client.getMouseCanvasPosition()).thenReturn(new Point(20, 20));
        when(config.activationMode()).thenReturn(OrbClickthroughActivationMode.HOLD_TO_RESTORE_CLICKS);
        when(config.managePrayerOrb()).thenReturn(true);
        when(client.getWidget(InterfaceID.Orbs.ORB_PRAYER)).thenReturn(prayer);
        when(prayer.getId()).thenReturn(InterfaceID.Orbs.ORB_PRAYER);
        when(prayer.getBounds()).thenReturn(new Rectangle(10, 10, 40, 40));
        set(plugin, "client", client);
        set(plugin, "config", config);
        set(plugin, "running", true);
        set(plugin, "orbInput", input);
    }

    @Test public void reusedSlotsCannotTurnRestoredWalkAndBankActionsIntoOrbActions()
    {
        AtomicInteger walks = new AtomicInteger(), banks = new AtomicInteger(), edits = new AtomicInteger();
        Consumer<MenuEntry> walkCallback = entry -> walks.incrementAndGet();
        Consumer<MenuEntry> bankCallback = entry -> banks.incrementAndGet();
        Consumer<MenuEntry> editCallback = entry -> edits.incrementAndGet();
        MenuEntry walk = entry(MenuAction.WALK, null, 73).setOption("Walk here").setParam0(45).setWorldViewId(7)
            .setItemId(-1).onClick(walkCallback);
        MenuEntry bank = entry(MenuAction.NPC_THIRD_OPTION, null, 0).setOption("Bank").setIdentifier(123).onClick(bankCallback);
        MenuEntry orb = orb();
        MenuTestSupport.State state = MenuTestSupport.install(client, cancel(), walk, bank, orb);
        input.beginMenu();
        // Like a removed native slot being reused for a projected replacement orb.
        walk.setType(MenuAction.CC_OP).setParam1(InterfaceID.Orbs.ORB_PRAYER).setOption("New orb action").onClick(editCallback);
        state.entries.set(new MenuEntry[]{cancel(), walk});
        input.finishMenu();
        assertArrayEquals(new MenuAction[]{MenuAction.CANCEL, MenuAction.CC_OP, MenuAction.WALK, MenuAction.NPC_THIRD_OPTION}, types(state));
        assertSame(walk, state.entries.get()[1]);
        MenuEntry restoredWalk = state.entries.get()[2], restoredBank = state.entries.get()[3];
        assertEquals(45, restoredWalk.getParam0());
        assertEquals(73, restoredWalk.getParam1());
        assertEquals(7, restoredWalk.getWorldViewId());
        assertEquals(-1, restoredWalk.getItemId());
        assertEquals(123, restoredBank.getIdentifier());
        assertSame(walkCallback, restoredWalk.onClick());
        assertSame(bankCallback, restoredBank.onClick());
        restoredWalk.onClick().accept(restoredWalk);
        restoredBank.onClick().accept(restoredBank);
        walk.onClick().accept(walk);
        assertEquals(1, walks.get()); assertEquals(1, banks.get()); assertEquals(1, edits.get());
        verify(state.menu, never()).removeMenuEntry(any());
    }

    @Test public void worldOrderingAndExistingRightClickPreferencesArePreserved()
    {
        MenuEntry attack = entry(MenuAction.NPC_SECOND_OPTION, null, 0).setDeprioritized(true);
        MenuEntry walk = entry(MenuAction.WALK, null, 0);
        MenuEntry bank = entry(MenuAction.NPC_THIRD_OPTION, null, 0).setForceLeftClick(true);
        MenuEntry orb = orb();
        MenuTestSupport.State state = MenuTestSupport.install(client, cancel(), attack, walk, bank, orb);
        input.beginMenu();
        state.entries.set(new MenuEntry[]{cancel(), bank, walk, orb}); // Another menu plugin chooses Walk.
        input.finishMenu();
        assertSame(walk, state.entries.get()[state.entries.get().length - 1]);
        assertSame(bank, state.entries.get()[2]);
        assertTrue(bank.isForceLeftClick());
        assertTrue(Arrays.stream(state.entries.get()).filter(e -> e.getType() == MenuAction.NPC_SECOND_OPTION)
            .findFirst().get().isDeprioritized());
    }

    @Test public void genericOverlaySubmenusRemainIntactAndBelowTheScene()
    {
        MenuEntry first = entry(MenuAction.RUNELITE_OVERLAY, null, 0).setOption("Future action A");
        MenuEntry second = entry(MenuAction.RUNELITE_OVERLAY_CONFIG, null, 0).setOption("Future action B");
        MenuEntry header = entry(MenuAction.RUNELITE, null, 0);
        Menu children = new MenuTestSupport.State(first, second).menu;
        when(header.getSubMenu()).thenReturn(children);
        MenuEntry walk = entry(MenuAction.WALK, null, 0);
        MenuTestSupport.State state = MenuTestSupport.install(client, cancel(), walk, header);
        input.beginMenu(); input.finishMenu();
        assertSame(walk, state.entries.get()[2]);
        assertSame(children, header.getSubMenu());
        assertArrayEquals(new MenuEntry[]{first, second}, children.getMenuEntries());
        assertTrue(header.isDeprioritized());
        assertFalse(input.shouldForceMenu());
    }

    @Test public void restoringTheHotkeyRestoresPriorityForceClickAndOrder()
    {
        MenuEntry orb = orb().setForceLeftClick(true);
        MenuEntry walk = entry(MenuAction.WALK, null, 0);
        MenuEntry cancel = cancel();
        MenuTestSupport.State state = MenuTestSupport.install(client, cancel, walk, orb);
        input.beginMenu(); input.finishMenu();
        assertTrue(orb.isDeprioritized()); assertFalse(orb.isForceLeftClick());
        input.restore();
        assertArrayEquals(new MenuEntry[]{cancel, walk, orb}, state.entries.get());
        assertFalse(orb.isDeprioritized()); assertTrue(orb.isForceLeftClick());
    }

    @Test public void restorationDoesNotOverwriteAReusedSlotOrAnAlreadyOpenMenu()
    {
        MenuEntry orb = orb();
        MenuTestSupport.State state = MenuTestSupport.install(client, cancel(), entry(MenuAction.WALK, null, 0), orb);
        input.beginMenu(); input.finishMenu();
        MenuEntry[] shown = state.entries.get();
        when(client.isMenuOpen()).thenReturn(true);
        input.restore();
        assertArrayEquals(shown, state.entries.get());
        when(client.isMenuOpen()).thenReturn(false);
        input.beginMenu(); input.finishMenu();
        orb.setType(MenuAction.NPC_FIRST_OPTION).setParam1(99).setDeprioritized(false);
        input.restore();
        assertEquals(MenuAction.NPC_FIRST_OPTION, orb.getType());
        assertFalse(orb.isDeprioritized());
    }

    @Test public void inactiveOrUnselectedOrbsAndUnrelatedOverlaysAreUnchanged() throws Exception
    {
        MenuEntry orb = orb(), overlay = entry(MenuAction.RUNELITE_OVERLAY, null, 0), walk = entry(MenuAction.WALK, null, 0);
        MenuEntry[] original = {cancel(), walk, orb, overlay};
        MenuTestSupport.State state = MenuTestSupport.install(client, original);
        when(config.managePrayerOrb()).thenReturn(false);
        input.beginMenu(); input.finishMenu();
        assertArrayEquals(original, state.entries.get());
        when(config.managePrayerOrb()).thenReturn(true);
        set(plugin, "hotkeyHeld", true);
        plugin.onPostMenuSortStart(new PostMenuSort()); plugin.onPostMenuSort(new PostMenuSort());
        assertArrayEquals(original, state.entries.get());
        assertFalse(orb.isDeprioritized()); assertFalse(overlay.isDeprioritized());
    }

    @Test public void onlyOrbOptionsForceAMenuWhileSceneDefaultsStayLeftClickable()
    {
        MenuTestSupport.State state = MenuTestSupport.install(client, cancel(), orb());
        plugin.onPostMenuSortStart(new PostMenuSort()); plugin.onPostMenuSort(new PostMenuSort());
        MenuShouldLeftClick onlyOrb = new MenuShouldLeftClick();
        plugin.onMenuShouldLeftClick(onlyOrb);
        assertTrue(onlyOrb.isForceRightClick());
        state.entries.set(new MenuEntry[]{cancel(), entry(MenuAction.WALK, null, 0), orb()});
        plugin.onPostMenuSortStart(new PostMenuSort()); plugin.onPostMenuSort(new PostMenuSort());
        MenuShouldLeftClick scene = new MenuShouldLeftClick();
        plugin.onMenuShouldLeftClick(scene);
        assertFalse(scene.isForceRightClick());
    }

    @Test public void nestedSortsAndOtherScriptsCannotDiscardTheSceneSnapshot()
    {
        MenuTestSupport.State state = MenuTestSupport.install(client, cancel(), entry(MenuAction.WALK, null, 0), orb());
        input.beginMenu(); input.beginMenu();
        state.entries.set(new MenuEntry[]{cancel(), orb()});
        input.finishMenu();
        assertEquals(2, state.entries.get().length);
        input.finishMenu();
        assertArrayEquals(new MenuAction[]{MenuAction.CANCEL, MenuAction.CC_OP, MenuAction.WALK}, types(state));
    }

    @Test public void playerPluginActionsWithOrbLikeCoordinatesStaySceneActions()
    {
        MenuEntry player = entry(MenuAction.RUNELITE_PLAYER, null, InterfaceID.Orbs.ORB_PRAYER);
        MenuEntry orb = orb();
        MenuTestSupport.State state = MenuTestSupport.install(client, cancel(), player, orb);
        input.beginMenu(); input.finishMenu();
        assertSame(player, state.entries.get()[2]);
        assertFalse(player.isDeprioritized());
    }

    @Test public void cosmeticWorldMenuChangesDoNotRestoreDuplicateActions()
    {
        MenuEntry bank = entry(MenuAction.NPC_THIRD_OPTION, null, 0).setIdentifier(42).setOption("Bank");
        MenuTestSupport.State state = MenuTestSupport.install(client, cancel(), bank, orb());
        input.beginMenu();
        bank.setOption("<col=ffffff>Bank").setTarget("Banker (changed by another plugin)").onClick(e -> {});
        input.finishMenu();
        assertEquals(3, state.entries.get().length);
        assertSame(bank, state.entries.get()[2]);
        verify(state.menu, never()).createMenuEntry(anyInt());
    }

    @Test public void recoveryIncludesPluginActionsWithoutAWorldActionWhitelist()
    {
        AtomicInteger called = new AtomicInteger();
        Consumer<MenuEntry> callback = e -> called.incrementAndGet();
        MenuEntry first = entry(MenuAction.RUNELITE_HIGH_PRIORITY, null, 0).setOption("Future action one").onClick(callback);
        MenuEntry second = entry(MenuAction.RUNELITE, null, 0).setOption("Future action two").onClick(callback);
        MenuEntry third = entry(MenuAction.RUNELITE, null, 0).setOption("Future action three").onClick(callback);
        MenuEntry orb = orb();
        MenuTestSupport.State state = MenuTestSupport.install(client, cancel(), first, second, third, orb);
        input.beginMenu();
        state.entries.set(new MenuEntry[]{cancel(), third, orb});
        input.finishMenu();
        assertEquals(5, state.entries.get().length);
        assertSame(orb, state.entries.get()[1]);
        assertEquals("Future action one", state.entries.get()[2].getOption());
        assertEquals("Future action two", state.entries.get()[3].getOption());
        assertSame(third, state.entries.get()[4]);
        for (int i = 2; i < 5; i++) state.entries.get()[i].onClick().accept(state.entries.get()[i]);
        assertEquals(3, called.get());
    }

    @Test public void recoveryDoesNotUndoAnotherWidgetsOwnMenuFiltering()
    {
        Widget inventory = mock(Widget.class);
        when(inventory.getId()).thenReturn(149 << 16 | 5);
        MenuEntry unrelated = entry(MenuAction.CC_OP, inventory, 149 << 16 | 5);
        MenuEntry orb = orb();
        MenuTestSupport.State state = MenuTestSupport.install(client, cancel(), entry(MenuAction.WALK, null, 0), unrelated, orb);
        input.beginMenu();
        state.entries.set(new MenuEntry[]{cancel(), orb});
        input.finishMenu();
        assertArrayEquals(new MenuAction[]{MenuAction.CANCEL, MenuAction.CC_OP, MenuAction.WALK}, types(state));
        assertSame(orb, state.entries.get()[1]);
    }

    @Test public void pluginEntriesAttachedToTheWorldMapContainerAreDeprioritized()
    {
        when(config.managePrayerOrb()).thenReturn(false);
        when(config.manageWorldMapOrb()).thenReturn(true);
        Widget map = mock(Widget.class);
        when(map.getId()).thenReturn(InterfaceID.Orbs.ORB_WORLDMAP);
        when(map.getBounds()).thenReturn(new Rectangle(10, 10, 40, 40));
        when(client.getWidget(InterfaceID.Orbs.ORB_WORLDMAP)).thenReturn(map);
        MenuEntry pluginOption = entry(MenuAction.RUNELITE, null, InterfaceID.Orbs.ORB_WORLDMAP)
            .setOption("Any plugin's map command").setForceLeftClick(true).onClick(e -> {});
        MenuEntry walk = entry(MenuAction.WALK, null, 0);
        MenuTestSupport.State state = MenuTestSupport.install(client, cancel(), walk, pluginOption);
        input.beginMenu(); input.finishMenu();
        assertSame(walk, state.entries.get()[2]);
        assertTrue(pluginOption.isDeprioritized());
        assertFalse(pluginOption.isForceLeftClick());
    }

    private MenuEntry orb() { return entry(MenuAction.CC_OP, prayer, InterfaceID.Orbs.ORB_PRAYER); }
    private MenuEntry cancel() { return entry(MenuAction.CANCEL, null, 0); }
    private MenuAction[] types(MenuTestSupport.State state) { return Arrays.stream(state.entries.get()).map(MenuEntry::getType).toArray(MenuAction[]::new); }
}
