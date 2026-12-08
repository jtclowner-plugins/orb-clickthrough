package com.orbclickthrough;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.BeforeRender;
import net.runelite.api.events.ClientTick;
import net.runelite.api.events.PostClientTick;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.events.ScriptPreFired;
import net.runelite.api.events.ScriptPostFired;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.tooltip.TooltipManager;
import org.junit.Before;
import org.junit.Test;

import static com.orbclickthrough.OrbAppearanceTest.set;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class GenericOrbCompatibilityTest
{
    private final Client client = mock(Client.class);
    private final OrbClickthroughConfig config = mock(OrbClickthroughConfig.class);
    private final OrbClickthroughPlugin plugin = new OrbClickthroughPlugin();
    private final EventBus bus = new EventBus();
    private final ClientThread thread = mock(ClientThread.class);
    private final OverlayManager manager = mock(OverlayManager.class);
    private final List<Overlay> registered = new ArrayList<>();
    private final OrbCompatibilityRegistry registry = new OrbCompatibilityRegistry(client);
    private final OrbInputController input = new OrbInputController(registry, plugin, client);
    private final OrbWidgetTransformer widgets = new OrbWidgetTransformer(client);
    private final net.runelite.client.ui.DrawManager drawManager = new net.runelite.client.ui.DrawManager();
    private final OrbOverlayCompatibility adapters = new OrbOverlayCompatibility(manager, new TooltipManager(),
        plugin, new OrbOverlayRenderer(client), registry);
    private Widget prayer;

    @Before
    public void setup() throws Exception
    {
        when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
        when(client.getCanvasWidth()).thenReturn(100);
        when(client.getCanvasHeight()).thenReturn(100);
        when(config.activationMode()).thenReturn(OrbClickthroughActivationMode.HOLD_TO_RESTORE_CLICKS);
        when(config.managePrayerOrb()).thenReturn(true);
        when(config.clickThroughTransparency()).thenReturn(80);
        when(config.fadePluginOverlays()).thenReturn(true);
        when(manager.anyMatch(any())).thenAnswer(i -> registered.stream().anyMatch(i.getArgument(0)));
        when(manager.add(any())).thenAnswer(i -> registered.add(i.getArgument(0)));
        when(manager.remove(any())).thenAnswer(i -> registered.remove((Object) i.getArgument(0)));
        doAnswer(i -> { ((Runnable) i.getArgument(0)).run(); return null; }).when(thread).invokeLater(any(Runnable.class));
        doAnswer(i -> { ((Runnable) i.getArgument(0)).run(); return null; }).when(thread).invoke(any(Runnable.class));
        set(plugin, "client", client);
        set(plugin, "config", config);
        set(plugin, "running", true);
        set(plugin, "orbRegistry", registry);
        set(plugin, "orbInput", input);
        set(plugin, "widgetTransformer", widgets);
        set(plugin, "overlayCompatibility", adapters);
        set(plugin, "interfaceLayouts", mock(InterfaceLayoutsCompatibility.class));
        set(plugin, "compassAppearance", mock(CompassAppearance.class));
        set(plugin, "eventBus", bus);
        set(plugin, "drawManager", drawManager);
        bus.register(plugin);
        bus.register(ClientTick.class, plugin::onClientTickStart, Float.POSITIVE_INFINITY);
        bus.register(BeforeRender.class, plugin::onBeforeRenderStart, Float.POSITIVE_INFINITY);
        bus.register(PostMenuSort.class, plugin::onPostMenuSortStart, Float.POSITIVE_INFINITY);
        prayer = widget(InterfaceID.Orbs.ORB_PRAYER, null);
    }

    @Test
    public void orbOptionsStayAvailableBelowWalkAttackAndBankWithTheirCallbacks()
    {
        MenuEntry cancel = entry(MenuAction.CANCEL, null, 0);
        MenuEntry walk = entry(MenuAction.WALK, null, 0);
        MenuEntry attack = entry(MenuAction.NPC_SECOND_OPTION, null, 0);
        MenuEntry bank = entry(MenuAction.NPC_THIRD_OPTION, null, 0);
        MenuEntry orb = entry(MenuAction.CC_OP, prayer, InterfaceID.Orbs.ORB_PRAYER);
        java.util.function.Consumer<MenuEntry> callback = mock(java.util.function.Consumer.class);
        when(orb.onClick()).thenReturn(callback);
        AtomicReference<MenuEntry[]> entries = menu(cancel, walk, attack, bank, orb);
        bus.post(new PostMenuSort());
        assertArrayEquals(new MenuEntry[]{cancel, orb, walk, attack, bank}, entries.get());
        assertTrue(orb.isDeprioritized());
        assertSame(callback, orb.onClick());
        orb.onClick().accept(orb);
        verify(callback).accept(orb);
        assertFalse(walk.isDeprioritized());
        assertFalse(attack.isDeprioritized());
        assertFalse(bank.isDeprioritized());
    }

    @Test
    public void arbitraryShiftOverlayMenusOverAnOrbLosePriorityWithoutMatchingTheirLabels()
    {
        when(prayer.getBounds()).thenReturn(new java.awt.Rectangle(10, 10, 40, 40));
        when(client.getMouseCanvasPosition()).thenReturn(new net.runelite.api.Point(20, 20));
        MenuEntry cancel = entry(MenuAction.CANCEL, null, 0);
        MenuEntry walk = entry(MenuAction.WALK, null, 0);
        MenuEntry editing = entry(MenuAction.RUNELITE_OVERLAY, null, 0);
        when(editing.getOption()).thenReturn("A future editor action we have never seen");
        AtomicReference<MenuEntry[]> entries = menu(cancel, walk, editing);
        bus.post(new PostMenuSort());
        assertArrayEquals(new MenuEntry[]{cancel, editing, walk}, entries.get());
        assertTrue(editing.isDeprioritized());
        when(client.getMouseCanvasPosition()).thenReturn(new net.runelite.api.Point(90, 90));
        entries.set(new MenuEntry[]{cancel, walk, editing});
        bus.post(new PostMenuSort());
        assertArrayEquals(new MenuEntry[]{cancel, walk, editing}, entries.get());
        assertFalse(editing.isDeprioritized());
    }

    @Test
    public void automaticCompanionAdaptersPreserveSourcePrioritiesAndTrackTheirLifecycle()
    {
        Overlay prayerSource = new FutureDecoration(InterfaceID.Orbs.ORB_PRAYER);
        Overlay runSource = new RenamedDecoration(InterfaceID.Orbs.ORB_RUNENERGY);
        for (Overlay overlay : new Overlay[]{prayerSource, runSource}) overlay.setLayer(OverlayLayer.ABOVE_WIDGETS);
        prayerSource.setPriority(Overlay.PRIORITY_HIGHEST);
        registered.addAll(List.of(prayerSource, runSource));
        adapters.sync();
        assertEquals(2, registered.stream().filter(o -> o instanceof OrbOverlayCompatibility.Adapter).count());
        Overlay prayerAdapter = adapter();
        assertEquals(Overlay.PRIORITY_HIGHEST, prayerAdapter.getPriority(), 0f);
        prayerSource.setPriority(Overlay.PRIORITY_HIGHEST + 10);
        adapters.sync();
        assertTrue(registered.stream().anyMatch(o -> o instanceof OrbOverlayCompatibility.Adapter
            && o.getPriority() == prayerSource.getPriority()));
        registered.remove(prayerSource);
        adapters.sync();
        assertEquals(1, registered.stream().filter(o -> o instanceof OrbOverlayCompatibility.Adapter).count());
        assertEquals(Overlay.PRIORITY_DEFAULT, adapter().getPriority(), 0f);
        assertEquals(Overlay.PRIORITY_DEFAULT, runSource.getPriority(), 0f);
        adapters.stop();
        assertEquals(List.of(runSource), registered);
        assertEquals(OverlayLayer.ABOVE_WIDGETS, runSource.getLayer());
        assertEquals(List.of(InterfaceID.Orbs.ORB_RUNENERGY), runSource.getDrawHooks());
    }

    @Test
    public void previouslyUnknownRenderersFollowOrbHooksAcrossClassAndHookChanges()
    {
        int childId = (160 << 16) | 500;
        widget(childId, prayer);
        Overlay first = new FutureDecoration(childId), renamed = new RenamedDecoration(childId);
        for (Overlay source : new Overlay[]{first, renamed})
        {
            registered.add(source);
            adapters.sync();
            Overlay adapter = adapter();
            assertEquals(List.of(childId), adapter.getDrawHooks());
            assertTrue(source.getDrawHooks().isEmpty());
            assertEquals(51, render(adapter));
            setHooks(source, InterfaceID.Orbs.ORB_RUNENERGY);
            adapters.sync();
            assertEquals(255, render(adapter())); // Run is not selected.
            when(config.manageRunOrb()).thenReturn(true);
            assertEquals(51, render(adapter()));
            when(config.manageRunOrb()).thenReturn(false);
            adapters.stop();
            assertEquals(List.of(InterfaceID.Orbs.ORB_RUNENERGY), source.getDrawHooks());
            assertEquals(OverlayLayer.MANUAL, source.getLayer());
            registered.clear();
        }
    }

    @Test
    public void realOverlayManagerTransfersAndRestoresAnUnknownOrbHookExactlyOnce() throws Exception
    {
        java.lang.reflect.Constructor<?> constructor = OverlayManager.class.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        Object[] dependencies = java.util.Arrays.stream(constructor.getParameterTypes()).map(type -> mock(type)).toArray();
        OverlayManager real = (OverlayManager) constructor.newInstance(dependencies);
        Overlay source = new FutureDecoration(InterfaceID.Orbs.ORB_PRAYER);
        real.add(source);
        OrbOverlayCompatibility bridge = new OrbOverlayCompatibility(real, new TooltipManager(), plugin,
            new OrbOverlayRenderer(client), registry);
        bridge.sync();
        java.lang.reflect.Method forLayer = OverlayManager.class.getDeclaredMethod("getForLayer", int.class);
        forLayer.setAccessible(true);
        java.util.Collection<?> routed = (java.util.Collection<?>) forLayer.invoke(real, InterfaceID.Orbs.ORB_PRAYER);
        assertEquals(1, routed.size());
        assertEquals(51, render((Overlay) routed.iterator().next()));
        assertTrue(source.getDrawHooks().isEmpty());
        bridge.stop();
        routed = (java.util.Collection<?>) forLayer.invoke(real, InterfaceID.Orbs.ORB_PRAYER);
        assertEquals(List.of(source), new ArrayList<>(routed));
        assertEquals(255, render(source));
    }

    @Test
    public void unknownOverlayKeepsItsContextMenuAndPublicInteractionCallbacks()
    {
        Overlay source = spy(new FutureDecoration(InterfaceID.Orbs.ORB_PRAYER));
        net.runelite.client.ui.overlay.OverlayMenuEntry entry = source.addMenuEntry(MenuAction.RUNELITE_OVERLAY, "Configure", "Orb");
        java.awt.Rectangle bounds = new java.awt.Rectangle(0, 0, 100, 100);
        when(source.getParentBounds()).thenReturn(bounds);
        when(source.onDrag(source)).thenReturn(true);
        registered.add(source);
        adapters.sync();
        Overlay adapter = adapter();
        assertSame(source.getMenuEntries(), adapter.getMenuEntries());
        assertEquals(bounds, adapter.getParentBounds());
        adapter.onMouseOver();
        verify(source).onMouseOver();
        assertTrue(adapter.onDrag(adapter));
        AtomicInteger handled = new AtomicInteger();
        bus.register(net.runelite.client.events.OverlayMenuClicked.class, event -> {
            if (event.getOverlay() == source && event.getEntry() == entry) handled.incrementAndGet();
        }, 0);
        bus.post(new net.runelite.client.events.OverlayMenuClicked(entry, adapter));
        assertEquals(1, handled.get());
    }

    @Test
    public void unrelatedAndAmbiguousOverlaysKeepTheirRendering()
    {
        Overlay arbitrary = new FutureDecoration();
        Overlay mixed = new FutureDecoration(InterfaceID.Orbs.ORB_PRAYER, InterfaceID.Orbs.ORB_RUNENERGY);
        Overlay wholeInterface = new FutureDecoration((160 << 16) | 0xffff);
        registered.addAll(List.of(arbitrary, mixed, wholeInterface));
        adapters.sync();
        assertEquals(List.of(arbitrary, mixed, wholeInterface), registered);
        assertEquals(255, render(arbitrary));
        assertEquals(List.of(InterfaceID.Orbs.ORB_PRAYER, InterfaceID.Orbs.ORB_RUNENERGY), mixed.getDrawHooks());
    }

    @Test
    public void unknownOrbProducerTooltipsAreSuppressedWithoutRemovingSceneTooltips() throws Exception
    {
        TooltipManager tips = new TooltipManager();
        net.runelite.client.ui.overlay.tooltip.Tooltip scene = new net.runelite.client.ui.overlay.tooltip.Tooltip("Attack Goblin");
        Overlay source = new FutureDecoration(InterfaceID.Orbs.ORB_PRAYER)
        {
            @Override public Dimension render(Graphics2D graphics)
            {
                tips.add(new net.runelite.client.ui.overlay.tooltip.Tooltip("Unrecognized render tooltip"));
                return super.render(graphics);
            }
            @Override public void onMouseOver()
            {
                tips.addFront(new net.runelite.client.ui.overlay.tooltip.Tooltip("Unrecognized hover tooltip"));
            }
        };
        registered.add(source);
        OrbOverlayCompatibility bridge = new OrbOverlayCompatibility(manager, tips, plugin, new OrbOverlayRenderer(client), registry);
        when(config.suppressOrbTooltips()).thenReturn(true);
        bridge.sync();
        Overlay adapted = adapter();
        tips.add(scene);
        assertEquals(51, render(adapted));
        adapted.onMouseOver();
        assertEquals(List.of(scene), tips.getTooltips());
        when(config.suppressOrbTooltips()).thenReturn(false);
        render(adapted); adapted.onMouseOver();
        assertEquals(3, tips.getTooltips().size());
        when(config.suppressOrbTooltips()).thenReturn(true);
        set(plugin, "hotkeyHeld", true);
        tips.clear(); tips.add(scene);
        assertEquals(255, render(adapted));
        adapted.onMouseOver();
        assertEquals(3, tips.getTooltips().size());
        bridge.stop();
    }

    @Test
    public void scriptBurstsRepairInputWithoutRediscoveringEveryOrbTree()
    {
        Widget decoration = widget((160 << 16) | 553, prayer);
        when(prayer.getStaticChildren()).thenReturn(new Widget[]{decoration});
        bus.post(new ClientTick());
        bus.post(new BeforeRender());
        clearInvocations(prayer, decoration);
        for (int i = 0; i < 500; i++)
        {
            bus.post(new ScriptPreFired(100));
            decoration.setNoClickThrough(true);
            bus.post(new ScriptPostFired(100));
            assertFalse(decoration.getNoClickThrough());
        }
        verify(prayer, never()).getStaticChildren();
        verify(prayer, never()).getNestedChildren();
        verify(decoration, never()).getStaticChildren();
        verify(decoration, never()).getNestedChildren();
    }

    @Test
    public void replacedOrbChildrenAreReleasedInsteadOfAccumulatingAcrossUpdates()
    {
        Widget first = null, previous = null, current = null;
        for (int generation = 0; generation < 100; generation++)
        {
            current = widget((160 << 16) | 556, prayer);
            current.setNoClickThrough(true);
            when(prayer.getChildren()).thenReturn(new Widget[]{current});
            bus.post(new ClientTick());
            assertFalse(current.getNoClickThrough());
            if (previous != null) assertTrue("Release the replaced child's original input state", previous.getNoClickThrough());
            if (first == null) first = current;
            previous = current;
        }
        clearInvocations(first);
        for (int script = 0; script < 100; script++)
        {
            bus.post(new ScriptPreFired(100));
            bus.post(new ScriptPostFired(100));
        }
        verify(first, never()).getChildren();
        verify(first, never()).getNoClickThrough();
        assertFalse(current.getNoClickThrough());
    }

    @Test
    public void scriptCreatedDynamicChildrenAreRepairedWithoutAStaticTreeScan() throws Exception
    {
        bus.post(new ClientTick());
        Widget decoration = widget((160 << 16) | 554, prayer);
        Widget animated = widget((160 << 16) | 555, decoration);
        when(prayer.getChildren()).thenReturn(new Widget[]{decoration});
        when(decoration.getChildren()).thenReturn(new Widget[]{animated, prayer});
        decoration.setNoClickThrough(true);
        animated.setNoClickThrough(true);
        clearInvocations(prayer, decoration, animated);
        bus.post(new ScriptPreFired(100));
        bus.post(new ScriptPostFired(100));
        assertFalse(decoration.getNoClickThrough());
        assertFalse(animated.getNoClickThrough());
        verify(prayer, never()).getStaticChildren();
        verify(decoration, never()).getStaticChildren();
        bus.post(new BeforeRender());
        assertEquals(204, animated.getOpacity());
        set(plugin, "hotkeyHeld", true);
        bus.post(new ClientTick());
        assertTrue(decoration.getNoClickThrough());
        assertTrue(animated.getNoClickThrough());
        assertEquals(0, animated.getOpacity());
    }

    @Test
    public void frameCompletionRestoresAnimationStateAndRepairsLateBlockers() throws Exception
    {
        Widget decoration = widget((160 << 16) | 551, prayer);
        when(prayer.getStaticChildren()).thenReturn(new Widget[]{decoration});
        // Simulate another renderer's draw-complete cleanup reapplying its input mask.
        drawManager.registerEveryFrameListener(() -> prayer.setNoClickThrough(true));
        set(plugin, "clientThread", thread);
        set(plugin, "keyManager", mock(net.runelite.client.input.KeyManager.class));
        plugin.startUp();
        bus.post(new BeforeRender());
        assertEquals(204, decoration.getOpacity());
        drawManager.processDrawComplete(() -> null);
        assertEquals("The next widget update must see the native opacity", 0, decoration.getOpacity());
        assertFalse("Repair flags before the next interface traversal", prayer.getNoClickThrough());
        assertFalse(prayer.isHidden());
        when(config.clickThroughTransparency()).thenReturn(100);
        bus.post(new BeforeRender());
        assertTrue(decoration.isSelfHidden());
        drawManager.processDrawComplete(() -> null);
        assertFalse(decoration.isSelfHidden());
        plugin.shutDown();
    }

    @Test
    public void scriptsDuringDrawingSeeNativeOpacityAndRestoreFadeBeforeDrawingResumes()
    {
        Widget animated = widget((160 << 16) | 552, prayer);
        when(prayer.getStaticChildren()).thenReturn(new Widget[]{animated});
        bus.post(new ClientTick());
        bus.post(new BeforeRender());
        assertEquals(204, animated.getOpacity());
        bus.post(new ScriptPreFired(100));
        assertEquals("Game scripts must not observe our draw-only alpha", 0, animated.getOpacity());
        bus.post(new ScriptPostFired(100));
        assertEquals("Drawing after the script must keep this frame's fade", 204, animated.getOpacity());
    }

    @Test
    public void nestedDrawingScriptsKeepEveryFrameFadedIncludingFullyTransparentOrbs() throws Exception
    {
        Widget animated = widget((160 << 16) | 557, prayer);
        when(prayer.getStaticChildren()).thenReturn(new Widget[]{animated});
        for (int transparency : new int[]{50, 100})
        {
            when(config.clickThroughTransparency()).thenReturn(transparency);
            for (int frame = 0; frame < 20; frame++)
            {
                bus.post(new ClientTick());
                bus.post(new BeforeRender());
                int faded = animated.getOpacity();
                boolean hidden = animated.isSelfHidden();
                assertTrue(faded > 0);
                assertEquals(transparency == 100, hidden);
                bus.post(new ScriptPreFired(100));
                assertEquals(0, animated.getOpacity());
                assertFalse(animated.isSelfHidden());
                bus.post(new ScriptPreFired(200));
                bus.post(new ScriptPostFired(200));
                assertEquals("The outer script must still see the original opacity", 0, animated.getOpacity());
                bus.post(new ScriptPostFired(100));
                assertEquals("No unfaded frame after a script", faded, animated.getOpacity());
                assertEquals(hidden, animated.isSelfHidden());
                plugin.onAfterFrame();
                assertEquals(0, animated.getOpacity());
                assertFalse(animated.isSelfHidden());
                bus.post(new ScriptPreFired(300));
                bus.post(new ScriptPostFired(300));
                assertEquals("Between-frame updates must remain unfaded", 0, animated.getOpacity());
            }
        }
    }

    @Test
    public void drawingScriptUpdatesAreRetainedAndRestoringClicksStopsTheFade() throws Exception
    {
        Widget animated = widget((160 << 16) | 558, prayer);
        when(prayer.getChildren()).thenReturn(new Widget[]{animated});
        bus.post(new ClientTick());
        bus.post(new BeforeRender());
        bus.post(new ScriptPreFired(100));
        animated.setOpacity(40); // A native animation changes its baseline during the script.
        bus.post(new ScriptPostFired(100));
        assertTrue(animated.getOpacity() > 40);
        plugin.onAfterFrame();
        assertEquals("Frame cleanup must retain the script's new baseline", 40, animated.getOpacity());

        bus.post(new BeforeRender());
        bus.post(new ScriptPreFired(200));
        set(plugin, "hotkeyHeld", true);
        bus.post(new ScriptPostFired(200));
        assertEquals("Restoring normal clicks must not reapply the fade", 40, animated.getOpacity());
    }

    @Test
    public void otherPluginScriptAndFrameCallbacksSeeTheOriginalOpacity()
    {
        Widget animated = widget((160 << 16) | 559, prayer);
        when(prayer.getStaticChildren()).thenReturn(new Widget[]{animated});
        bus.post(new ClientTick());
        bus.register(BeforeRender.class, event -> {
            assertEquals("Late frame preparation must not cache our fade", 0, animated.getOpacity());
        }, -1000);
        bus.post(new BeforeRender());
        assertEquals(204, animated.getOpacity());
        bus.register(ScriptPreFired.class, event -> {
            assertEquals("Early script observers must see the original state", 0, animated.getOpacity());
        }, 1000);
        bus.register(ScriptPostFired.class, event -> {
            assertEquals("Late script observers must still see the original state", 0, animated.getOpacity());
            animated.setOpacity(40);
        }, -1000);
        bus.post(new ScriptPreFired(100));
        bus.post(new ScriptPostFired(100));
        assertTrue(animated.getOpacity() > 40);
        plugin.onAfterFrame();
        assertEquals(40, animated.getOpacity());
    }

    @Test
    public void menuHandlingKeepsOrbsVisibleDuringScriptsRunByAnotherSubscriber()
    {
        Menu menu = mock(Menu.class);
        MenuEntry walk = entry(MenuAction.WALK, null, 0);
        when(client.getMenu()).thenReturn(menu);
        when(menu.getMenuEntries()).thenReturn(new MenuEntry[]{walk});
        bus.register(new Object()
        {
            @Subscribe(priority = 0) public void onPostMenuSort(PostMenuSort event)
            {
                assertFalse(prayer.isHidden());
                bus.post(new ScriptPreFired(100));
                assertFalse(prayer.isHidden());
                bus.post(new ScriptPostFired(100));
                assertFalse(prayer.isHidden());
            }
        });
        bus.post(new PostMenuSort());
        assertFalse(prayer.isHidden());
        verify(menu, never()).setMenuEntries(any());
    }

    @Test
    public void inputAndNewMenuActionsAreProtectedWithoutRecognizingTheOtherPlugin() throws Exception
    {
        int childId = (160 << 16) | 501;
        Widget child = widget(childId, prayer);
        when(prayer.getChildren()).thenReturn(new Widget[]{child});
        MenuEntry custom = entry(MenuAction.CC_OP, child, childId);
        when(custom.getOption()).thenReturn("An action added in a future update");
        MenuEntry walk = entry(MenuAction.WALK, null, InterfaceID.Orbs.ORB_PRAYER);
        MenuEntry npc = entry(MenuAction.NPC_SECOND_OPTION, null, InterfaceID.Orbs.ORB_PRAYER);
        MenuEntry cast = entry(MenuAction.WIDGET_TARGET_ON_NPC, null, InterfaceID.Orbs.ORB_PRAYER);
        MenuEntry cancel = entry(MenuAction.CANCEL, null, 0);
        MenuTestSupport.State state = MenuTestSupport.install(client, walk, npc, cast, custom, cancel);
        Menu menu = state.menu;
        AtomicReference<MenuEntry[]> entries = state.entries;
        AtomicBoolean hiddenDuringFilter = new AtomicBoolean();
        bus.register(new Object()
        {
            @Subscribe public void onScriptPostFired(ScriptPostFired event) { prayer.setNoClickThrough(true); }
            @Subscribe(priority = -30) public void onPostMenuSort(PostMenuSort event)
            {
                hiddenDuringFilter.set(prayer.isHidden());
                menu.setMenuEntries(new MenuEntry[]{custom, cancel});
            }
        });
        bus.post(new ClientTick());
        assertFalse(prayer.isHidden());
        bus.post(new ScriptPreFired(100));
        assertFalse(prayer.isHidden());
        bus.post(new ScriptPostFired(100));
        assertFalse(prayer.getNoClickThrough()); // Repair the other plugin's blocker before native traversal.
        assertFalse(prayer.isHidden()); // Keep normal widget update/animation behaviour.
        bus.post(new PostMenuSort());
        assertEquals(List.of(MenuAction.CANCEL, MenuAction.CC_OP, MenuAction.WALK,
            MenuAction.NPC_SECOND_OPTION, MenuAction.WIDGET_TARGET_ON_NPC),
            java.util.Arrays.stream(entries.get()).map(MenuEntry::getType).collect(java.util.stream.Collectors.toList()));
        assertSame(custom, entries.get()[1]);
        assertTrue(custom.isDeprioritized());
        assertFalse(hiddenDuringFilter.get());
        assertFalse(prayer.isHidden());
        bus.post(new PostClientTick());
        assertFalse("Normal widget updates must see native visibility between ticks", prayer.isHidden());
        bus.post(new BeforeRender());
        assertFalse(prayer.isHidden());
        assertEquals(204, child.getOpacity());
        set(plugin, "hotkeyHeld", true);
        bus.post(new ClientTick());
        assertFalse(prayer.isHidden());
        assertEquals(0, child.getOpacity());
    }

    @Test
    public void inputTracksReplacementWidgetsAndPreservesAlreadyHiddenOrbs()
    {
        input.beginMenu();
        assertFalse(prayer.isHidden());
        Widget replacement = widget(InterfaceID.Orbs.ORB_PRAYER, null);
        input.restore();
        assertFalse(replacement.isHidden());
        input.beginMenu();
        assertFalse(replacement.isHidden());
        input.restore();
        replacement.setHidden(true);
        input.beginMenu();
        input.restore();
        assertTrue(replacement.isHidden());
        assertFalse(prayer.isHidden());
    }

    @Test
    public void restoringClicksKeepsTheBlockerLastRequestedByAnotherPlugin()
    {
        widgets.allowClickThrough(prayer);
        prayer.setNoClickThrough(true);
        widgets.allowClickThrough(prayer);
        assertFalse(prayer.getNoClickThrough());
        widgets.restoreOrbWidgetsChangedByUs();
        assertTrue(prayer.getNoClickThrough());
    }

    @Test
    public void automaticOwnershipFollowsRecreatedOrbDescendantsAndRespectsTheFadeOption() throws Exception
    {
        int customId = 123 << 16 | 20;
        Widget child = widget(customId, prayer);
        when(prayer.getStaticChildren()).thenReturn(new Widget[]{child});
        child.setNoClickThrough(true);
        Overlay source = new FutureDecoration(customId);
        registered.add(source);
        bus.post(new ClientTick());
        assertFalse(child.getNoClickThrough());
        adapters.sync();
        assertEquals(51, render(adapter()));
        when(config.fadePluginOverlays()).thenReturn(false);
        assertEquals(255, render(adapter()));

        Widget recreatedPrayer = widget(InterfaceID.Orbs.ORB_PRAYER, null);
        Widget recreatedChild = widget(customId, recreatedPrayer);
        when(recreatedPrayer.getStaticChildren()).thenReturn(new Widget[]{recreatedChild});
        recreatedChild.setNoClickThrough(true);
        bus.post(new ClientTick());
        assertFalse(recreatedChild.getNoClickThrough());
        adapters.sync();
        when(config.fadePluginOverlays()).thenReturn(true);
        assertEquals(51, render(adapter()));
        set(plugin, "hotkeyHeld", true);
        bus.post(new ClientTick());
        assertTrue(recreatedChild.getNoClickThrough());
        assertEquals(255, render(adapter()));
        adapters.stop();
        assertEquals(List.of(source), registered);
        assertEquals(List.of(customId), source.getDrawHooks());
    }

    @Test
    public void queuedStartupCannotReapplyOrbChangesAfterStop() throws Exception
    {
        List<Runnable> queued = new ArrayList<>();
        doAnswer(i -> { queued.add(i.getArgument(0)); return null; }).when(thread).invokeLater(any(Runnable.class));
        set(plugin, "clientThread", thread);
        set(plugin, "keyManager", mock(net.runelite.client.input.KeyManager.class));
        plugin.startUp();
        plugin.shutDown();
        queued.forEach(Runnable::run);
        verify(prayer, never()).setNoClickThrough(false);
        assertFalse(prayer.isHidden());
        assertFalse(plugin.isOrbClickThrough("prayer"));
    }

    @Test
    public void queuedCleanupCannotDisableANewerPluginSession() throws Exception
    {
        List<Runnable> queued = new ArrayList<>();
        doAnswer(i -> { queued.add(i.getArgument(0)); return null; }).when(thread).invokeLater(any(Runnable.class));
        set(plugin, "clientThread", thread);
        set(plugin, "keyManager", mock(net.runelite.client.input.KeyManager.class));
        plugin.startUp();
        plugin.shutDown();
        plugin.startUp();
        queued.forEach(Runnable::run);
        assertTrue(plugin.isOrbClickThrough("prayer"));
    }

    private Overlay adapter()
    {
        return registered.stream().filter(o -> o instanceof OrbOverlayCompatibility.Adapter)
            .findFirst().orElseThrow(AssertionError::new);
    }

    private static void setHooks(Overlay source, int id)
    {
        source.getDrawHooks().clear();
        source.getDrawHooks().add(id);
    }

    private int render(Overlay overlay)
    {
        BufferedImage image = new BufferedImage(100, 100, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try { overlay.render(graphics); }
        finally { graphics.dispose(); }
        return image.getRGB(22, 22) >>> 24;
    }

    private MenuEntry entry(MenuAction type, Widget widget, int id)
    {
        return MenuTestSupport.entry(type, widget, id);
    }

    private AtomicReference<MenuEntry[]> menu(MenuEntry... original)
    {
        return MenuTestSupport.install(client, original).entries;
    }

    private Widget widget(int id, Widget parent)
    {
        Widget widget = mock(Widget.class, RETURNS_SELF);
        when(client.getWidget(id)).thenReturn(widget);
        when(widget.getId()).thenReturn(id);
        when(widget.getParent()).thenReturn(parent);
        when(widget.getType()).thenReturn(parent == null ? WidgetType.LAYER : WidgetType.GRAPHIC);
        AtomicBoolean hidden = new AtomicBoolean(), block = new AtomicBoolean();
        AtomicInteger opacity = new AtomicInteger();
        when(widget.isSelfHidden()).thenAnswer(i -> hidden.get());
        when(widget.isHidden()).thenAnswer(i -> hidden.get() || parent != null && parent.isHidden());
        when(widget.setHidden(anyBoolean())).thenAnswer(i -> { hidden.set(i.getArgument(0)); return widget; });
        when(widget.getNoClickThrough()).thenAnswer(i -> block.get());
        doAnswer(i -> { block.set(i.getArgument(0)); return null; }).when(widget).setNoClickThrough(anyBoolean());
        when(widget.getOpacity()).thenAnswer(i -> opacity.get());
        when(widget.setOpacity(anyInt())).thenAnswer(i -> { opacity.set(i.getArgument(0)); return widget; });
        return widget;
    }

    private static class FutureDecoration extends Overlay
    {
        FutureDecoration(int... hooks)
        {
            setPosition(OverlayPosition.DYNAMIC);
            setLayer(OverlayLayer.MANUAL);
            for (int hook : hooks) drawAfterLayer(hook);
        }

        @Override public Dimension render(Graphics2D graphics)
        {
            graphics.setComposite(java.awt.AlphaComposite.SrcOver);
            graphics.setColor(Color.BLUE);
            graphics.fillRect(20, 20, 10, 10);
            return null;
        }
    }

    private static final class RenamedDecoration extends FutureDecoration
    {
        RenamedDecoration(int... hooks) { super(hooks); }
    }
}
