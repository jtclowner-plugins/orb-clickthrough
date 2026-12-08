package com.orbclickthrough;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.Point;
import net.runelite.api.events.BeforeRender;
import net.runelite.api.events.ClientTick;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.events.ScriptPreFired;
import net.runelite.api.events.ScriptPostFired;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.overlay.tooltip.TooltipManager;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import static com.orbclickthrough.OrbAppearanceTest.set;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class InterfaceLayoutsCompatibilityTest
{
    private final Client client = mock(Client.class);
    private final OrbClickthroughConfig config = mock(OrbClickthroughConfig.class);
    private final OrbClickthroughPlugin plugin = new OrbClickthroughPlugin();
    private final ConfigManager configs = mock(ConfigManager.class);
    private final OverlayManager overlays = mock(OverlayManager.class);
    private final List<Overlay> registered = new ArrayList<>();
    private final OrbOverlayRenderer renderer = new OrbOverlayRenderer(client);
    private final InterfaceLayoutsCompatibility compatibility =
        new InterfaceLayoutsCompatibility(client, configs, overlays, plugin, renderer);
    private final EventBus bus = new EventBus();
    private final OrbCompatibilityRegistry registry = new OrbCompatibilityRegistry(client);
    private final OrbInputController input = new OrbInputController(registry, plugin, client);
    private final TooltipManager tooltips = new TooltipManager();
    private OrbOverlayCompatibility adapters;

    @Before
    public void setup() throws Exception
    {
        when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
        when(client.getCanvasWidth()).thenReturn(300);
        when(client.getCanvasHeight()).thenReturn(200);
        when(client.getMouseCanvasPosition()).thenReturn(new Point(140, 85));
        when(config.activationMode()).thenReturn(OrbClickthroughActivationMode.HOLD_TO_RESTORE_CLICKS);
        when(config.managePrayerOrb()).thenReturn(true);
        when(config.clickThroughTransparency()).thenReturn(80);
        // Base orb artwork must fade even when companion overlays are opted out.
        when(config.fadePluginOverlays()).thenReturn(false);
        when(overlays.anyMatch(any())).thenAnswer(i -> registered.stream().anyMatch(i.getArgument(0)));
        when(overlays.add(any())).thenAnswer(i -> registered.add(i.getArgument(0)));
        when(overlays.remove(any())).thenAnswer(i -> registered.remove((Object) i.getArgument(0)));
        set(plugin, "client", client);
        set(plugin, "config", config);
        set(plugin, "running", true);
        set(plugin, "widgetTransformer", new OrbWidgetTransformer(client));
        set(plugin, "interfaceLayouts", compatibility);
        set(plugin, "orbRegistry", registry);
        set(plugin, "orbInput", input);
        set(plugin, "compassAppearance", mock(CompassAppearance.class));
        adapters = new OrbOverlayCompatibility(overlays, tooltips, plugin, renderer, registry);
        set(adapters, "interfaceLayouts", compatibility);
        set(plugin, "overlayCompatibility", adapters);
        bus.register(plugin);
        bus.register(ClientTick.class, plugin::onClientTickStart, Float.POSITIVE_INFINITY);
        bus.register(BeforeRender.class, plugin::onBeforeRenderStart, Float.POSITIVE_INFINITY);
        bus.register(PostMenuSort.class, plugin::onPostMenuSortStart, Float.POSITIVE_INFINITY);
    }

    @Test
    public void forwardingPrayerCompanionPreservesFixturePixelsAndStableRegistrations() throws Exception
    {
        // This controlled fixture checks our forwarding, not native Prayer timing
        // or layering issues in the running client, which this adapter cannot fix.
        Widget parent = widget(InterfaceID.Orbs.ORB_PRAYER, null, 100, 70, 57, 34);
        Widget backing = widget(InterfaceID.Orbs.PRAYER_BACKING, parent, 0, 0, 57, 34);
        Widget button = widget(InterfaceID.Orbs.PRAYERBUTTON, parent, 0, 0, 57, 34);
        Widget indicator = widget(InterfaceID.Orbs.PRAYER_INDICATOR, parent, 27, 4, 26, 26);
        when(parent.getStaticChildren()).thenReturn(new Widget[]{backing, button, indicator});
        Overlay actual = liveOrbs(sprites());
        Object prayerConfig = mock(Class.forName("net.runelite.client.plugins.prayer.PrayerConfig"), call -> {
            switch (call.getMethod().getName())
            {
                case "prayerFlickAlwaysOn": return true;
                case "prayerFlickColor": return Color.GREEN;
                case "prayerFlickLocation": return net.runelite.client.plugins.prayer.PrayerFlickLocation.PRAYER_ORB;
                default: return CALLS_REAL_METHODS.answer(call);
            }
        });
        Object prayerPlugin = mock(Class.forName("net.runelite.client.plugins.prayer.PrayerPlugin"), call ->
            call.getMethod().getName().equals("getTickProgress") ? Math.PI / 2 : RETURNS_DEFAULTS.answer(call));
        java.lang.reflect.Constructor<?> flickConstructor = Class.forName(
            "net.runelite.client.plugins.prayer.PrayerFlickOverlay").getDeclaredConstructors()[0];
        flickConstructor.setAccessible(true);
        Overlay flick = (Overlay) flickConstructor.newInstance(client, prayerConfig, prayerPlugin);
        java.lang.reflect.Constructor<?> managerConstructor = OverlayManager.class.getDeclaredConstructors()[0];
        managerConstructor.setAccessible(true);
        Object[] dependencies = java.util.Arrays.stream(managerConstructor.getParameterTypes())
            .map(type -> mock(type)).toArray();
        OverlayManager real = spy((OverlayManager) managerConstructor.newInstance(dependencies));
        real.add(flick);
        real.add(actual);
        set(compatibility, "overlays", real);
        OrbOverlayCompatibility bridge = new OrbOverlayCompatibility(real, tooltips, plugin, renderer, registry);
        set(bridge, "interfaceLayouts", compatibility);
        java.lang.reflect.Method forInterface = OverlayManager.class.getDeclaredMethod("getForInterface", int.class);
        forInterface.setAccessible(true);
        when(config.fadePluginOverlays()).thenReturn(true);
        for (boolean restoreClicks : new boolean[]{true, false})
        {
            set(plugin, "hotkeyHeld", restoreClicks);
            actual.getClass().getMethod("onBeforeRender", BeforeRender.class).invoke(actual, new BeforeRender());
            compatibility.sync();
            bridge.sync();
            BufferedImage output = new BufferedImage(300, 200, BufferedImage.TYPE_INT_ARGB);
            for (Object overlay : (java.util.Collection<?>) forInterface.invoke(real, InterfaceID.TOPLEVEL))
            {
                Graphics2D graphics = output.createGraphics();
                ((Overlay) overlay).render(graphics);
                graphics.dispose();
            }
            int pixel = output.getRGB(141, 85);
            assertTrue("Forwarded companion pixels must remain present in this fixture; pixel=" + Integer.toHexString(pixel),
                (pixel >>> 8 & 255) > (pixel & 255));
            assertEquals(restoreClicks ? 255 : 92, pixel >>> 24);
        }
        clearInvocations(real);
        for (int frame = 0; frame < 120; frame++) bridge.sync();
        verify(real, never()).add(any());
        verify(real, never()).remove(any());
        bridge.stop();
        assertEquals(net.runelite.client.ui.overlay.Overlay.PRIORITY_DEFAULT, flick.getPriority(), 0f);
        assertEquals(net.runelite.client.ui.overlay.OverlayLayer.ABOVE_WIDGETS, flick.getLayer());
    }

    @Test
    public void sourceHandoffTracksInstalledCapabilitiesAndEditor() throws Exception
    {
        installed("com.interfacelayout.layout.orbs.NativeOrbTimerCompatibility");
        Overlay actual = liveOrbs(sprites());
        compatibility.sync();
        assertTrue(compatibility.capturesSource("net.runelite.client.plugins.prayer.PrayerDoseOverlay"));
        assertTrue(compatibility.capturesSource("net.runelite.client.plugins.regenmeter.RegenMeterOverlay"));
        assertFalse(compatibility.capturesSource("unrelated.Overlay"));
        when(configs.getConfiguration("interfacelayout", "editInterface")).thenReturn("true");
        assertFalse(compatibility.capturesSource("net.runelite.client.plugins.prayer.PrayerDoseOverlay"));
        when(configs.getConfiguration("interfacelayout", "editInterface")).thenReturn("false");
        assertTrue(compatibility.capturesSource("net.runelite.client.plugins.prayer.PrayerDoseOverlay"));
        registered.remove(actual);
        compatibility.sync();
        assertFalse(compatibility.capturesSource("net.runelite.client.plugins.prayer.PrayerDoseOverlay"));
    }

    @Test @SuppressWarnings("unchecked")
    public void replacementPrayerTooltipIsSuppressedAfterTheInstalledRendererTakesItsSource() throws Exception
    {
        Widget parent = widget(InterfaceID.Orbs.ORB_PRAYER, null, 100, 70, 57, 34);
        Widget backing = widget(InterfaceID.Orbs.PRAYER_BACKING, parent, 0, 0, 57, 34);
        Widget button = widget(InterfaceID.Orbs.PRAYERBUTTON, parent, 0, 0, 57, 34);
        Widget indicator = widget(InterfaceID.Orbs.PRAYER_INDICATOR, parent, 27, 4, 26, 26);
        when(parent.getStaticChildren()).thenReturn(new Widget[]{backing, button, indicator});
        when(config.suppressOrbTooltips()).thenReturn(true);
        Overlay actual = liveOrbs(sprites());
        actual.getClass().getMethod("onBeforeRender", BeforeRender.class).invoke(actual, new BeforeRender());

        Class<?> prayerType = Class.forName("net.runelite.client.plugins.prayer.PrayerPlugin");
        Object prayer = mock(prayerType);
        Object prayerConfig = mock(Class.forName("net.runelite.client.plugins.prayer.PrayerConfig"), call ->
            call.getMethod().getName().equals("showPrayerStatistics") ? true : CALLS_REAL_METHODS.answer(call));
        java.lang.reflect.Constructor<?> doseConstructor = Class.forName(
            "net.runelite.client.plugins.prayer.PrayerDoseOverlay").getDeclaredConstructors()[0];
        doseConstructor.setAccessible(true);
        Overlay dose = (Overlay) doseConstructor.newInstance(client, tooltips, prayer, prayerConfig);
        set(dose, "restoreAmount", 20);
        when(client.getRealSkillLevel(net.runelite.api.Skill.PRAYER)).thenReturn(99);
        when(client.getBoostedSkillLevel(net.runelite.api.Skill.PRAYER)).thenReturn(10);

        Class<?> timerType = installed("com.interfacelayout.layout.orbs.NativeOrbTimerCompatibility");
        java.lang.reflect.Constructor<?> timerConstructor = timerType.getDeclaredConstructor();
        timerConstructor.setAccessible(true);
        Object timer = timerConstructor.newInstance();
        java.lang.reflect.Field configField = actual.getClass().getDeclaredField("config");
        configField.setAccessible(true);
        set(timer, "config", configField.get(actual));
        set(timer, "client", client);
        java.lang.reflect.Field owned = timerType.getDeclaredField("owned");
        owned.setAccessible(true);
        ((Map<Overlay, Object>) owned.get(timer)).put(dose, dose.getLayer());
        set(actual, "nativeTimerCompatibility", timer);
        raw(actual);
        assertFalse("The real renderer must reproduce the escaped Prayer tooltip", tooltips.getTooltips().isEmpty());

        adapters.sync();
        net.runelite.client.ui.overlay.tooltip.Tooltip scene = new net.runelite.client.ui.overlay.tooltip.Tooltip("Attack Goblin");
        for (boolean otherOrbsSelected : new boolean[]{false, true})
        {
            when(config.manageHealthOrb()).thenReturn(otherOrbsSelected);
            when(config.manageRunOrb()).thenReturn(otherOrbsSelected);
            when(config.manageSpecialAttackOrb()).thenReturn(otherOrbsSelected);
            tooltips.clear();
            tooltips.add(scene);
            raw(adapterFor(actual));
            assertEquals(List.of(scene), tooltips.getTooltips());
        }
        when(config.suppressOrbTooltips()).thenReturn(false);
        tooltips.clear(); raw(adapterFor(actual));
        assertFalse(tooltips.getTooltips().isEmpty());
        when(config.suppressOrbTooltips()).thenReturn(true);
        when(config.managePrayerOrb()).thenReturn(false);
        tooltips.clear(); raw(adapterFor(actual));
        assertFalse("Unselected Prayer keeps its tooltip", tooltips.getTooltips().isEmpty());
        when(config.managePrayerOrb()).thenReturn(true);
        set(plugin, "hotkeyHeld", true);
        tooltips.clear(); raw(adapterFor(actual));
        assertFalse("Normal interaction keeps its tooltip", tooltips.getTooltips().isEmpty());
    }

    @Test
    public void mixedSelectionKeepsOverlappingOrbOrderAndRestoresVisibilityOnFailure()
    {
        Widget health = widget(InterfaceID.Orbs.ORB_HEALTH, null, 100, 70, 57, 34);
        Widget prayer = widget(InterfaceID.Orbs.ORB_PRAYER, null, 100, 70, 57, 34);
        Overlay cached = new Overlay()
        {
            @Override public Dimension render(Graphics2D graphics)
            {
                // Like NativeOrbArtwork, these draws replace the incoming composite.
                graphics.setComposite(java.awt.AlphaComposite.SrcOver);
                if (!health.isHidden()) { graphics.setColor(Color.RED); graphics.fillRect(100, 70, 57, 34); }
                if (!prayer.isHidden()) { graphics.setColor(Color.BLUE); graphics.fillRect(100, 70, 57, 34); }
                return null;
            }
        };
        assertEquals(0xffcc0033, render(cached).getRGB(120, 80));
        when(configs.getConfiguration("interfacelayout", "orbStackOrder")).thenReturn("PRAYER,HITPOINTS");
        assertEquals(Color.RED.getRGB(), render(cached).getRGB(120, 80));
        when(config.manageHealthOrb()).thenReturn(true);
        when(config.manageRunOrb()).thenReturn(true);
        when(config.manageSpecialAttackOrb()).thenReturn(true);
        assertEquals("A shared fade composites overlapping artwork once", 0x330000ff,
            render(cached).getRGB(120, 80));
        assertFalse(health.isHidden());
        assertFalse(prayer.isHidden());
        Overlay failing = new Overlay()
        {
            @Override public Dimension render(Graphics2D graphics) { throw new IllegalStateException("test"); }
        };
        try { render(failing); fail("Expected render failure"); }
        catch (IllegalStateException expected) { assertEquals("test", expected.getMessage()); }
        assertFalse(health.isHidden());
        assertFalse(prayer.isHidden());
    }

    @Test
    public void lateLoadedDecorationCannotCaptureThePreviousFramesTransparency() throws Exception
    {
        verifyLateLoadedDecoration(OrbClickthroughActivationMode.HOLD_TO_RESTORE_CLICKS);
    }

    @Test
    public void releasingHoldToClickThroughRestoresLateLoadedDecoration() throws Exception
    {
        verifyLateLoadedDecoration(OrbClickthroughActivationMode.HOLD_TO_CLICK_THROUGH);
    }

    private void verifyLateLoadedDecoration(OrbClickthroughActivationMode mode) throws Exception
    {
        when(config.activationMode()).thenReturn(mode);
        set(plugin, "hotkeyHeld", mode == OrbClickthroughActivationMode.HOLD_TO_CLICK_THROUGH);
        Widget parent = widget(InterfaceID.Orbs.ORB_PRAYER, null, 100, 70, 57, 34);
        Widget backing = widget(InterfaceID.Orbs.PRAYER_BACKING, parent, 0, 0, 57, 34);
        Widget indicator = widget(InterfaceID.Orbs.PRAYER_INDICATOR, parent, 27, 4, 26, 26);
        Widget decoration = widget((160 << 16) | 550, parent, 0, 0, 10, 10);
        for (Widget visual : new Widget[]{backing, indicator, decoration})
            when(visual.getType()).thenReturn(WidgetType.GRAPHIC);
        when(parent.getStaticChildren()).thenReturn(new Widget[]{backing, indicator, decoration});
        AtomicBoolean ready = new AtomicBoolean();
        Object sprites = mock(Class.forName("com.interfacelayout.layout.menu.MenuButtonSprites"), call -> {
            if (call.getMethod().getName().startsWith("get"))
            {
                if (call.getArgument(0) == decoration && !ready.get()) return null;
                BufferedImage picture = new BufferedImage(57, 34, BufferedImage.TYPE_INT_ARGB);
                Graphics2D graphics = picture.createGraphics();
                graphics.setColor(call.getArgument(0) == decoration ? Color.GREEN : Color.BLUE);
                graphics.fillRect(0, 0, 57, 34);
                graphics.dispose();
                return picture;
            }
            return RETURNS_DEFAULTS.answer(call);
        });
        Overlay actual = liveOrbs(sprites);
        bus.post(new ClientTick());
        bus.post(new net.runelite.api.events.PostClientTick());
        bus.post(new BeforeRender());
        raw(adapterFor(actual));
        ready.set(true);
        // Unlocked FPS: the image becomes available on a second frame in the same tick.
        bus.post(new BeforeRender());
        raw(adapterFor(actual));
        set(plugin, "hotkeyHeld", mode == OrbClickthroughActivationMode.HOLD_TO_RESTORE_CLICKS);
        bus.post(new ClientTick());
        bus.post(new net.runelite.api.events.PostClientTick());
        bus.post(new BeforeRender());
        assertEquals("Restored decoration must keep its full original colour", Color.GREEN.getRGB(),
            raw(adapterFor(actual)).getRGB(105, 75));
    }

    @Test
    public void nativeMenuAssemblyBeforeClientTickKeepsTheUnderlyingWalkAction() throws Exception
    {
        Widget parent = widget(InterfaceID.Orbs.ORB_PRAYER, null, 100, 70, 57, 34);
        Widget backing = widget(InterfaceID.Orbs.PRAYER_BACKING, parent, 0, 0, 57, 34);
        Widget button = widget(InterfaceID.Orbs.PRAYERBUTTON, parent, 0, 0, 57, 34);
        Widget indicator = widget(InterfaceID.Orbs.PRAYER_INDICATOR, parent, 27, 4, 26, 26);
        when(backing.getType()).thenReturn(WidgetType.GRAPHIC);
        when(indicator.getType()).thenReturn(WidgetType.GRAPHIC);
        when(parent.getStaticChildren()).thenReturn(new Widget[]{backing, button, indicator});
        Overlay actual = liveOrbs(sprites());
        bus.post(new ClientTick());
        bus.post(new net.runelite.api.events.PostClientTick());
        bus.post(new BeforeRender());
        raw(adapterFor(actual));
        // The next native interface traversal builds its menu before ClientTick.
        boolean blocked = !parent.isHidden() && parent.getNoClickThrough();
        MenuEntry walk = mock(MenuEntry.class);
        when(walk.getType()).thenReturn(MenuAction.WALK);
        MenuTestSupport.State menu = MenuTestSupport.install(client, blocked ? new MenuEntry[0] : new MenuEntry[]{walk});
        bus.post(new ClientTick());
        bus.post(new PostMenuSort());
        assertEquals("Walk must survive both native traversal and plugin menu filters", 1, menu.entries.get().length);
        assertEquals(MenuAction.WALK, menu.entries.get()[0].getType());
    }

    private Overlay liveOrbs(Object sprites) throws Exception
    {
        Class<?> type = installed(InterfaceLayoutsCompatibility.OVERLAY);
        Overlay actual = (Overlay) type.getConstructor().newInstance();
        set(actual, "client", client);
        set(actual, "config", mock(Class.forName("com.interfacelayout.InterfaceLayoutConfig"), CALLS_REAL_METHODS));
        set(actual, "sprites", sprites);
        set(actual, "manager", mock(Class.forName("com.interfacelayout.layout.orbs.OrbController")));
        set(actual, "thread", mock(ClientThread.class));
        type.getMethod("start").invoke(actual);
        registered.add(actual);
        bus.register(actual);
        return actual;
    }

    private Overlay adapterFor(Overlay actual)
    {
        return registered.stream().filter(o -> o instanceof OrbOverlayCompatibility.Adapter
            && o.getName().equals(actual.getName())).findFirst().orElseThrow(AssertionError::new);
    }

    @Test
    public void installedArtworkOptionsPreserveTheirPixelsBeforeOurFinalAlpha() throws Exception
    {
        Class<?> type = installed(InterfaceLayoutsCompatibility.OVERLAY);
        Map<String, Object> values = new HashMap<>();
        Object layoutConfig = mock(Class.forName("com.interfacelayout.InterfaceLayoutConfig"), call ->
            values.containsKey(call.getMethod().getName()) ? values.get(call.getMethod().getName())
                : CALLS_REAL_METHODS.answer(call));
        Overlay actual = (Overlay) type.getConstructor().newInstance();
        set(actual, "client", client);
        set(actual, "config", layoutConfig);
        set(actual, "sprites", sprites());
        set(actual, "manager", mock(Class.forName("com.interfacelayout.layout.orbs.OrbController")));
        set(actual, "thread", mock(ClientThread.class));
        int[][] ids = {
            {InterfaceID.Orbs.ORB_HEALTH, InterfaceID.Orbs.HEALTH_BACKING, InterfaceID.Orbs.HEALTHBUTTON,
                InterfaceID.Orbs.HEALTH_INDICATOR, InterfaceID.Orbs.ORB_HEALTH_HEART_ICON, InterfaceID.Orbs.HEALTH_TEXT},
            {InterfaceID.Orbs.ORB_PRAYER, InterfaceID.Orbs.PRAYER_BACKING, InterfaceID.Orbs.PRAYERBUTTON,
                InterfaceID.Orbs.PRAYER_INDICATOR, InterfaceID.Orbs.PRAYER_ICON, InterfaceID.Orbs.PRAYER_TEXT},
            {InterfaceID.Orbs.ORB_RUNENERGY, InterfaceID.Orbs.RUNENERGY_BACKING, InterfaceID.Orbs.RUNBUTTON,
                InterfaceID.Orbs.RUNENERGY_INDICATOR, InterfaceID.Orbs.RUNENERGY_ICON, InterfaceID.Orbs.RUNENERGY_TEXT},
            {InterfaceID.Orbs.ORB_SPECENERGY, InterfaceID.Orbs.SPECENERGY_BACKING, InterfaceID.Orbs.SPECBUTTON,
                InterfaceID.Orbs.SPECENERGY_INDICATOR, InterfaceID.Orbs.SPECENERGY_ICON, InterfaceID.Orbs.SPECENERGY_TEXT}};
        for (int i = 0; i < ids.length; i++)
        {
            int[] orb = ids[i];
            Widget parent = widget(orb[0], null, 70 + i * 15, 15 + i * 43, 65, 34);
            Widget backing = widget(orb[1], parent, 0, 0, 65, 34);
            Widget button = widget(orb[2], parent, 0, 0, 65, 34);
            Widget indicator = widget(orb[3], parent, 31, 4, 26, 26);
            Widget icon = widget(orb[4], parent, 31, 4, 26, 26);
            Widget number = widget(orb[5], parent, 0, 0, 25, 34);
            when(parent.getStaticChildren()).thenReturn(new Widget[]{backing, button, indicator, icon, number});
            for (Widget visual : new Widget[]{backing, indicator, icon})
                when(visual.getType()).thenReturn(WidgetType.GRAPHIC);
            when(number.getType()).thenReturn(WidgetType.TEXT);
            when(number.getText()).thenReturn("52");
        }
        when(config.manageHealthOrb()).thenReturn(true);
        when(config.manageRunOrb()).thenReturn(true);
        when(config.manageSpecialAttackOrb()).thenReturn(true);
        when(client.getRealSkillLevel(any())).thenReturn(99);
        when(client.getBoostedSkillLevel(any())).thenReturn(52);
        when(client.isPrayerActive(net.runelite.api.Prayer.THICK_SKIN)).thenReturn(true);
        type.getMethod("start").invoke(actual);
        type.getMethod("onGameTick", net.runelite.api.events.GameTick.class)
            .invoke(actual, new net.runelite.api.events.GameTick());
        java.lang.reflect.Field timersField = type.getDeclaredField("timers");
        timersField.setAccessible(true);
        set(timersField.get(actual), "lastTick", 0L);
        List<Map<String, Object>> options = new ArrayList<>();
        options.add(Map.of());
        for (String option : new String[]{"orbContent", "orbRim", "prayerTimerStyle", "prayerOrbDisplay", "nativeOrbTimerStyle", "layout"})
            for (Object value : layoutConfig.getClass().getMethod(option).getReturnType().getEnumConstants())
                options.add(Map.of(option, value));
        for (String option : new String[]{"mirrorHitpoints", "mirrorPrayer", "mirrorRun", "mirrorSpecial",
            "disableOrbTimers", "orbRunTimer", "orbPrayerRegenerationTimer", "hideExtraSpecialAttackBar"})
            options.add(Map.of(option, true));
        options.add(Map.of("prayerTimerColor", new Color(20, 200, 120, 100)));
        for (boolean circular : new boolean[]{false, true})
            for (Map<String, Object> option : options)
            {
                values.clear();
                values.put("hideOrbTabs", circular);
                values.putAll(option);
                type.getMethod("onBeforeRender", BeforeRender.class).invoke(actual, new BeforeRender());
                BufferedImage reference = raw(actual);
                BufferedImage faded = render(actual);
                int painted = 0;
                for (int y = 0; y < 200; y++)
                    for (int x = 0; x < 300; x++)
                    {
                        int expected = reference.getRGB(x, y), observed = faded.getRGB(x, y);
                        int alpha = Math.round((expected >>> 24) * .2f);
                        assertEquals(option + " circle=" + circular + " alpha at " + x + "," + y,
                            alpha, observed >>> 24);
                        if (alpha > 20)
                        {
                            for (int shift : new int[]{0, 8, 16})
                                assertTrue("Preserve source colour", Math.abs((expected >>> shift & 255)
                                    - (observed >>> shift & 255)) <= 6);
                            painted++;
                        }
                    }
                assertTrue("Source artwork must have been exercised", painted > 100);
            }
    }

    @Test
    public void installedCompassRimsFadeAndTheirInputVisibilityIsRestored() throws Exception
    {
        Class<?> type = installed(InterfaceLayoutsCompatibility.OVERLAY);
        Map<String, Object> values = new HashMap<>();
        values.put("hideOrbTabs", true);
        values.put("hideMinimap", true);
        Object layoutConfig = mock(Class.forName("com.interfacelayout.InterfaceLayoutConfig"), call ->
            values.containsKey(call.getMethod().getName()) ? values.get(call.getMethod().getName())
                : CALLS_REAL_METHODS.answer(call));
        Overlay actual = (Overlay) type.getConstructor().newInstance();
        set(actual, "client", client);
        set(actual, "config", layoutConfig);
        set(actual, "sprites", sprites());
        set(actual, "manager", mock(Class.forName("com.interfacelayout.layout.orbs.OrbController")));
        set(actual, "thread", mock(ClientThread.class));
        Widget compass = widget(InterfaceID.ToplevelPreEoc.MAP_MINIMAP_GRAPHIC6, null, 170, 50, 35, 35);
        when(compass.getContentType()).thenReturn(1339);
        when(config.manageCompassOrb()).thenReturn(true);
        type.getMethod("start").invoke(actual);
        registered.add(actual);
        Overlay frames = (Overlay) type.getMethod("frames").invoke(actual);
        for (Object rim : layoutConfig.getClass().getMethod("orbRim").getReturnType().getEnumConstants())
        {
            values.put("orbRim", rim);
            type.getMethod("onBeforeRender", BeforeRender.class).invoke(actual, new BeforeRender());
            BufferedImage reference = raw(frames);
            BufferedImage output = new BufferedImage(300, 200, BufferedImage.TYPE_INT_ARGB);
            Graphics2D graphics = output.createGraphics();
            compatibility.renderFrames(frames, graphics);
            graphics.dispose();
            for (int y = 0; y < 200; y++)
                for (int x = 0; x < 300; x++)
                    assertEquals(rim + " alpha at " + x + "," + y,
                        Math.round((reference.getRGB(x, y) >>> 24) * .2f), output.getRGB(x, y) >>> 24);
        }
        compatibility.sync();
        input.beginMenu();
        assertFalse(compass.isHidden());
        input.restore();
        assertFalse(compass.isHidden());
    }

    @Test
    public void fallbackTimersAlreadyUsingWidgetTransparencyAreNotFadedTwice()
    {
        Widget backing = widget(InterfaceID.Orbs.PRAYER_BACKING, null, 100, 70, 57, 34);
        backing.setOpacity(204);
        Widget parent = widget(InterfaceID.Orbs.ORB_PRAYER, null, 100, 70, 57, 34);
        Overlay fallback = new Overlay()
        {
            @Override public Dimension render(Graphics2D graphics)
            {
                if (!parent.isHidden())
                {
                    graphics.setComposite(java.awt.AlphaComposite.SrcOver.derive((255 - backing.getOpacity()) / 255f));
                    graphics.setColor(Color.BLUE);
                    graphics.fillRect(100, 70, 57, 34);
                }
                return null;
            }
        };
        assertEquals(51, render(fallback).getRGB(110, 80) >>> 24);
    }

    @Test
    public void installedSoulreaperReplacementRetainsItsOwnArtworkAndFadesOnce() throws Exception
    {
        Class<?> type = installed(InterfaceLayoutsCompatibility.SOULREAPER);
        Overlay actual = (Overlay) type.getConstructor().newInstance();
        Map<String, Object> values = new HashMap<>();
        Object layoutConfig = mock(Class.forName("com.interfacelayout.InterfaceLayoutConfig"), call ->
            values.containsKey(call.getMethod().getName()) ? values.get(call.getMethod().getName())
                : CALLS_REAL_METHODS.answer(call));
        set(actual, "client", client);
        set(actual, "config", layoutConfig);
        set(actual, "configs", configs);
        set(actual, "sprites", sprites());
        set(actual, "extra", mock(Overlay.class));
        set(actual, "anchor", new Rectangle(150, 50, 34, 34));
        set(actual, "axeIcon", new BufferedImage(26, 26, BufferedImage.TYPE_INT_ARGB));
        when(client.getVarpValue(net.runelite.api.gameval.VarPlayerID.SOULREAPER_STACKS)).thenReturn(3);
        widget(InterfaceID.Orbs.ORB_SPECENERGY, null, 200, 100, 57, 34);
        widget(InterfaceID.Orbs.SPECENERGY_BACKING, null, 200, 100, 57, 34);
        when(config.manageSpecialAttackOrb()).thenReturn(true);
        registered.add(actual);
        registered.add((Overlay) installed(InterfaceLayoutsCompatibility.OVERLAY).getConstructor().newInstance());
        adapters.sync();
        Overlay adapter = registered.stream().filter(o -> o instanceof OrbOverlayCompatibility.Adapter)
            .filter(o -> o.getName().equals(actual.getName()))
            .findFirst().orElseThrow(AssertionError::new);
        for (boolean circular : new boolean[]{false, true})
            for (boolean mirrored : new boolean[]{false, true})
            {
                values.put("hideOrbTabs", circular);
                values.put("mirrorSpecial", mirrored);
                BufferedImage reference = raw(actual), faded = raw(adapter);
                int painted = 0;
                for (int y = 0; y < 200; y++)
                    for (int x = 0; x < 300; x++)
                    {
                        int expected = Math.round((reference.getRGB(x, y) >>> 24) * .2f);
                        assertEquals(expected, faded.getRGB(x, y) >>> 24);
                        if (expected > 0) painted++;
                    }
                assertTrue(painted > 100);
            }
    }

    @Test
    public void installedShieldArtworkAndClicksFollowSpecialOrbWithoutLosingDragging() throws Exception
    {
        Class<?> type = installed(InterfaceLayoutsCompatibility.SHIELD);
        Overlay shield = (Overlay) type.getConstructor().newInstance();
        Object layoutConfig = mock(Class.forName("com.interfacelayout.InterfaceLayoutConfig"), call ->
            call.getMethod().getName().equals("showShieldSpecialOrb") ? true : CALLS_REAL_METHODS.answer(call));
        set(shield, "client", client);
        set(shield, "clientThread", mock(ClientThread.class));
        set(shield, "config", layoutConfig);
        set(shield, "sprites", sprites());
        set(shield, "tooltips", tooltips);
        net.runelite.api.ItemContainer equipment = mock(net.runelite.api.ItemContainer.class);
        net.runelite.api.ItemComposition definition = mock(net.runelite.api.ItemComposition.class);
        net.runelite.api.EnumComposition costs = mock(net.runelite.api.EnumComposition.class);
        when(client.getItemContainer(net.runelite.api.InventoryID.EQUIPMENT)).thenReturn(equipment);
        when(equipment.getItem(5)).thenReturn(new net.runelite.api.Item(34719, 1));
        when(client.getItemDefinition(34719)).thenReturn(definition);
        when(definition.getIntValue(2731)).thenReturn(1);
        when(client.getEnum(906)).thenReturn(costs);
        when(costs.getIntValue(34719)).thenReturn(10);
        widget(InterfaceID.Orbs.ORB_SPECENERGY, null, 200, 100, 57, 34);
        Widget button = widget(InterfaceID.Orbs.SPECBUTTON, null, 200, 100, 57, 34);
        when(button.getOnOpListener()).thenReturn(new Object[]{2793});
        when(button.getActions()).thenReturn(new String[]{"Use", "Use Offhand"});
        Widget icon = widget(InterfaceID.Orbs.SPECENERGY_ICON, null, 227, 104, 26, 26);
        when(icon.getSpriteId()).thenReturn(1610);
        widget(InterfaceID.Orbs.SPECENERGY_BACKING, null, 200, 100, 57, 34);
        when(client.getVarbitValue(16438)).thenReturn(13);
        when(config.manageSpecialAttackOrb()).thenReturn(true);
        when(client.getMouseCanvasPosition()).thenReturn(new Point(10, 10));
        shield.setPreferredLocation(new java.awt.Point());
        type.getMethod("start").invoke(shield);
        registered.add(shield);
        registered.add((Overlay) installed(InterfaceLayoutsCompatibility.OVERLAY).getConstructor().newInstance());
        compatibility.sync();
        adapters.sync();
        Overlay adapter = registered.stream().filter(o -> o instanceof OrbOverlayCompatibility.Adapter
            && o.getName().equals(shield.getName())).findFirst().orElseThrow(AssertionError::new);
        assertTrue(adapter.isMovable());
        assertTrue(adapter.isSnappable());
        for (int percent : new int[]{0, 50, 80, 100})
        {
            when(config.clickThroughTransparency()).thenReturn(percent);
            BufferedImage output = raw(adapter);
            assertEquals(Math.round(255 * (1 - percent / 100f)), output.getRGB(10, 10) >>> 24);
        }
        adapter.setPreferredLocation(new java.awt.Point(40, 50));
        raw(adapter);
        assertEquals(adapter.getPreferredLocation(), shield.getPreferredLocation());
        shield.setPreferredLocation(new java.awt.Point(80, 90));
        raw(adapter);
        assertEquals(shield.getPreferredLocation(), adapter.getPreferredLocation());
        type.getMethod("anchorMobility", boolean.class, boolean.class).invoke(shield, false, false);
        raw(adapter);
        assertFalse(adapter.isMovable());
        assertFalse(adapter.isSnappable());
        MenuEntry walk = mock(MenuEntry.class);
        when(walk.getType()).thenReturn(MenuAction.WALK);
        MenuTestSupport.State menuState = MenuTestSupport.install(client, walk);
        Menu menu = menuState.menu;
        bus.post(new ClientTick());
        bus.register(shield);
        bus.post(new PostMenuSort());
        assertTrue(java.util.Arrays.stream(menuState.entries.get()).anyMatch(entry -> entry.getType() == MenuAction.WALK));
        assertTrue("The projected shield action must remain available", java.util.Arrays.stream(menuState.entries.get())
            .anyMatch(entry -> entry.getType() == MenuAction.CC_OP && entry.getParam1() == InterfaceID.Orbs.SPECBUTTON));
        input.restore();
        adapters.stop();
        assertEquals(net.runelite.client.ui.overlay.OverlayLayer.ABOVE_WIDGETS, shield.getLayer());
    }

    private Class<?> installed(String name) throws Exception
    {
        try { return Class.forName(name); }
        catch (ClassNotFoundException unavailable)
        {
            Assume.assumeNoException("Supply -PinterfaceLayoutsJar for installed-release checks", unavailable);
            throw unavailable;
        }
    }

    private Object sprites() throws Exception
    {
        return mock(Class.forName("com.interfacelayout.layout.menu.MenuButtonSprites"), call -> {
            if (call.getMethod().getName().startsWith("get"))
            {
                BufferedImage image = new BufferedImage(65, 34, BufferedImage.TYPE_INT_ARGB);
                Graphics2D graphics = image.createGraphics();
                graphics.setColor(Color.BLUE);
                graphics.fillRect(0, 0, 65, 34);
                graphics.setColor(Color.RED);
                graphics.fillRect(0, 0, 5, 34);
                graphics.dispose();
                return image;
            }
            return RETURNS_DEFAULTS.answer(call);
        });
    }

    private BufferedImage raw(Overlay overlay)
    {
        BufferedImage image = new BufferedImage(300, 200, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try { overlay.render(graphics); }
        finally { graphics.dispose(); }
        return image;
    }

    @Test
    public void installedReleaseFadesSnapshotsAndPreservesSceneMenusAcrossScripts() throws Exception
    {
        Class<?> type;
        try { type = Class.forName(InterfaceLayoutsCompatibility.OVERLAY); }
        catch (ClassNotFoundException unavailable)
        {
            Assume.assumeNoException("Supply -PinterfaceLayoutsJar to run the installed-release integration check", unavailable);
            return;
        }
        Overlay actual = (Overlay) type.getConstructor().newInstance();
        AtomicBoolean circular = new AtomicBoolean();
        Object layoutConfig = mock(Class.forName("com.interfacelayout.InterfaceLayoutConfig"), call ->
            call.getMethod().getName().equals("hideOrbTabs") ? circular.get() : CALLS_REAL_METHODS.answer(call));
        Object sprites = mock(Class.forName("com.interfacelayout.layout.menu.MenuButtonSprites"), call -> {
            if (call.getMethod().getName().startsWith("get") && call.getArguments().length == 1
                && call.getArgument(0) instanceof Widget)
            {
                BufferedImage image = new BufferedImage(57, 34, BufferedImage.TYPE_INT_ARGB);
                Graphics2D graphics = image.createGraphics();
                graphics.setColor(Color.BLUE);
                graphics.fillRect(0, 0, 57, 34);
                graphics.dispose();
                return image;
            }
            return RETURNS_DEFAULTS.answer(call);
        });
        set(actual, "client", client);
        set(actual, "config", layoutConfig);
        set(actual, "sprites", sprites);
        set(actual, "manager", mock(Class.forName("com.interfacelayout.layout.orbs.OrbController")));
        set(actual, "thread", mock(ClientThread.class));
        Widget prayer = widget(InterfaceID.Orbs.ORB_PRAYER, null, 100, 70, 57, 34);
        Widget backing = widget(InterfaceID.Orbs.PRAYER_BACKING, prayer, 0, 0, 57, 34);
        Widget button = widget(InterfaceID.Orbs.PRAYERBUTTON, prayer, 0, 0, 57, 34);
        Widget indicator = widget(InterfaceID.Orbs.PRAYER_INDICATOR, prayer, 27, 4, 26, 26);
        Widget icon = widget(InterfaceID.Orbs.PRAYER_ICON, prayer, 27, 4, 26, 26);
        Widget number = widget(InterfaceID.Orbs.PRAYER_TEXT, prayer, 0, 0, 25, 34);
        when(backing.getType()).thenReturn(WidgetType.GRAPHIC);
        when(icon.getType()).thenReturn(WidgetType.GRAPHIC);
        when(indicator.getType()).thenReturn(WidgetType.GRAPHIC);
        when(number.getType()).thenReturn(WidgetType.TEXT);
        when(number.getText()).thenReturn("52");
        when(prayer.getStaticChildren()).thenReturn(new Widget[]{backing, button, indicator, icon, number});
        registered.add(actual);
        type.getMethod("start").invoke(actual);
        bus.register(actual);

        MenuEntry walk = mock(MenuEntry.class);
        when(walk.getType()).thenReturn(MenuAction.WALK);
        when(walk.getOption()).thenReturn("Walk here");
        when(walk.getTarget()).thenReturn("");
        MenuTestSupport.State menuState = MenuTestSupport.install(client, walk);
        Menu menu = menuState.menu;
        // Establish that this fixture reproduces the upstream scene-menu conflict.
        type.getMethod("onBeforeRender", BeforeRender.class).invoke(actual, new BeforeRender());
        type.getMethod("onPostMenuSort", PostMenuSort.class).invoke(actual, new PostMenuSort());
        verify(menu).setMenuEntries(new MenuEntry[0]);
        menuState.entries.set(new MenuEntry[]{walk});
        clearInvocations(menu);
        for (int frame = 0; frame < 6; frame++)
        {
            circular.set(frame >= 3);
            bus.post(new ClientTick());
            assertFalse("Widget updates must retain normal visibility", prayer.isHidden());
            assertFalse("Native click blocker must be cleared before traversal", prayer.getNoClickThrough());
            bus.post(new ScriptPreFired(1000));
            assertFalse("Game scripts must see native visibility", prayer.isHidden());
            bus.post(new ScriptPreFired(2000));
            bus.post(new ScriptPostFired(2000));
            assertFalse("Keep native visibility through nested scripts", prayer.isHidden());
            bus.post(new ScriptPostFired(1000));
            assertFalse(prayer.isHidden());
            bus.post(new PostMenuSort());
            assertEquals(1, menuState.entries.get().length);
            assertEquals(MenuAction.WALK, menuState.entries.get()[0].getType());
            bus.post(new BeforeRender());
            assertFalse(prayer.isHidden());
            Overlay adapter = registered.stream().filter(o -> o instanceof OrbOverlayCompatibility.Adapter)
                .findFirst().orElseThrow(AssertionError::new);
            BufferedImage output = new BufferedImage(300, 200, BufferedImage.TYPE_INT_ARGB);
            Graphics2D graphics = output.createGraphics();
            adapter.render(graphics);
            graphics.dispose();
            assertEquals("Copied artwork must fade exactly once", 51, output.getRGB(140, 85) >>> 24);
        }
        when(config.clickThroughTransparency()).thenReturn(100);
        bus.post(new ClientTick());
        bus.post(new BeforeRender());
        assertEquals(0, render(actual).getRGB(140, 85) >>> 24);
        set(plugin, "hotkeyHeld", true);
        bus.post(new ClientTick());
        assertFalse("Hotkey must restore input visibility", prayer.isHidden());
        bus.post(new BeforeRender());
        assertEquals(255, render(actual).getRGB(140, 85) >>> 24);
        set(plugin, "hotkeyHeld", false);
        bus.post(new ClientTick());
        registered.remove(actual);
        compatibility.sync();
        assertFalse("Native click-through must continue after Interface Layouts stops", prayer.getNoClickThrough());
        input.restore();
        assertFalse(prayer.isHidden());
    }

    private BufferedImage render(Overlay overlay)
    {
        BufferedImage image = new BufferedImage(300, 200, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try { compatibility.render(overlay, graphics); }
        finally { graphics.dispose(); }
        return image;
    }

    private Widget widget(int id, Widget parent, int x, int y, int width, int height)
    {
        Widget widget = mock(Widget.class, RETURNS_SELF);
        when(client.getWidget(id)).thenReturn(widget);
        when(widget.getId()).thenReturn(id);
        when(widget.getIndex()).thenReturn(-1);
        when(widget.getType()).thenReturn(WidgetType.LAYER);
        when(widget.getParent()).thenReturn(parent);
        AtomicBoolean hidden = new AtomicBoolean();
        when(widget.isSelfHidden()).thenAnswer(i -> hidden.get());
        when(widget.isHidden()).thenAnswer(i -> hidden.get() || parent != null && parent.isHidden());
        when(widget.setHidden(anyBoolean())).thenAnswer(i -> { hidden.set(i.getArgument(0)); return widget; });
        AtomicBoolean block = new AtomicBoolean();
        when(widget.getNoClickThrough()).thenAnswer(i -> block.get());
        doAnswer(i -> { block.set(i.getArgument(0)); return null; }).when(widget).setNoClickThrough(anyBoolean());
        AtomicInteger opacity = new AtomicInteger();
        when(widget.getOpacity()).thenAnswer(i -> opacity.get());
        when(widget.setOpacity(anyInt())).thenAnswer(i -> { opacity.set(i.getArgument(0)); return widget; });
        Rectangle bounds = new Rectangle(x, y, width, height);
        when(widget.getOriginalX()).thenAnswer(i -> bounds.x);
        when(widget.getRelativeX()).thenAnswer(i -> bounds.x);
        when(widget.setOriginalX(anyInt())).thenAnswer(i -> { bounds.x = i.getArgument(0); return widget; });
        when(widget.getOriginalY()).thenAnswer(i -> bounds.y);
        when(widget.getRelativeY()).thenAnswer(i -> bounds.y);
        when(widget.setOriginalY(anyInt())).thenAnswer(i -> { bounds.y = i.getArgument(0); return widget; });
        when(widget.getOriginalWidth()).thenAnswer(i -> bounds.width);
        when(widget.getWidth()).thenAnswer(i -> bounds.width);
        when(widget.setOriginalWidth(anyInt())).thenAnswer(i -> { bounds.width = i.getArgument(0); return widget; });
        when(widget.getOriginalHeight()).thenAnswer(i -> bounds.height);
        when(widget.getHeight()).thenAnswer(i -> bounds.height);
        when(widget.setOriginalHeight(anyInt())).thenAnswer(i -> { bounds.height = i.getArgument(0); return widget; });
        when(widget.getBounds()).thenAnswer(i -> {
            Rectangle result = new Rectangle(bounds);
            if (parent != null) result.translate(parent.getBounds().x, parent.getBounds().y);
            return result;
        });
        return widget;
    }
}
