package com.orbclickthrough;

import com.sun.management.ThreadMXBean;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.Point;
import net.runelite.api.events.BeforeRender;
import net.runelite.api.events.ClientTick;
import net.runelite.api.events.MenuEntryAdded;
import net.runelite.api.events.ScriptPostFired;
import net.runelite.api.events.ScriptPreFired;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.tooltip.TooltipManager;
import static org.mockito.Mockito.mock;

/** Repeatable elapsed-time/allocation measurements; no Mockito in measured widget/config paths. */
public final class OrbPerformanceBenchmark
{
    private static final Widget[] EMPTY = new Widget[0];
    private static final ThreadMXBean ALLOCATIONS = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    private final Map<Integer, Node> widgets = new HashMap<>();
    private final List<Node> group = new ArrayList<>();
    private int width = 1920, height = 1080;
    private Menu benchmarkMenu;
    private MenuEntry[] benchmarkEntries;
    private final Client client = proxy(Client.class, (method, args) -> {
        switch (method)
        {
            case "getGameState": return GameState.LOGGED_IN;
            case "getMenu": return benchmarkMenu;
            case "getWidget": Node node = widgets.get((Integer) args[0]); return node == null ? null : node.widget;
            case "getCanvasWidth": return width;
            case "getCanvasHeight": return height;
            case "getMouseCanvasPosition": return new Point(10, 10);
            default: return null;
        }
    });
    private final OrbClickthroughConfig config = proxy(OrbClickthroughConfig.class, (method, args) -> {
        if (method.startsWith("manage")) return !method.equals("manageCompassOrb") && !method.equals("manageLogoutOrb");
        switch (method)
        {
            case "activationMode": return OrbClickthroughActivationMode.HOLD_TO_RESTORE_CLICKS;
            case "clickThroughTransparency": return 80;
            case "fadePluginOverlays": case "suppressOrbTooltips": return true;
            default: return null;
        }
    });

    public static void main(String[] args) throws Exception
    {
        ALLOCATIONS.setThreadAllocatedMemoryEnabled(true);
        new OrbPerformanceBenchmark().run();
    }

    private void run() throws Exception
    {
        for (OrbTarget orb : new OrbTarget[]{OrbTarget.HEALTH, OrbTarget.PRAYER, OrbTarget.RUN, OrbTarget.SPECIAL})
        {
            Node root = node(orb.widgets[0], null);
            for (int i = 1; i < orb.widgets.length; i++) node(orb.widgets[i], root);
            for (int i = 0; i < 8; i++) node((160 << 16) | (1000 + group.size()), root);
        }
        while (group.size() < 500) node((160 << 16) | (1000 + group.size()), null);
        OrbClickthroughPlugin plugin = new OrbClickthroughPlugin();
        OrbWidgetTransformer transformer = new OrbWidgetTransformer(client);
        OrbCompatibilityRegistry registry = new OrbCompatibilityRegistry(client);
        field(plugin, "client", client);
        field(plugin, "config", config);
        field(plugin, "running", true);
        field(plugin, "widgetTransformer", transformer);
        field(plugin, "orbRegistry", registry);
        field(plugin, "orbInput", inputController(registry, plugin));
        measure("ClientTick discovery, 44 orb widgets / 500 group widgets", () -> plugin.onClientTick(new ClientTick()));
        measure("Script pre/post pair after warmup", () -> {
            plugin.onScriptPreFired(new ScriptPreFired(100));
            plugin.onScriptPostFired(new ScriptPostFired(100));
        });
        measureWidgetRecreation();
        measureMenuPriority(registry, plugin);
        var constructor = OverlayManager.class.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        Object[] dependencies = java.util.Arrays.stream(constructor.getParameterTypes()).map(type ->
            type == Client.class ? client : mock(type)).toArray();
        OverlayManager manager = (OverlayManager) constructor.newInstance(dependencies);
        OrbOverlayRenderer renderer = new OrbOverlayRenderer(client);
        OrbOverlayCompatibility compatibility = new OrbOverlayCompatibility(manager, new TooltipManager(), plugin, renderer, registry);
        for (int i = 0; i < 200; i++)
        {
            int id = (160 << 16) | (2000 + i);
            node(id, null);
            Overlay unrelated = new Overlay()
            {
                { setPosition(OverlayPosition.DYNAMIC); setLayer(OverlayLayer.MANUAL); drawAfterLayer(id); }
                @Override public Dimension render(Graphics2D graphics) { return null; }
            };
            manager.add(unrelated);
        }
        measure("Overlay discovery, 200 unrelated hooked overlays", compatibility::sync);
        measureSelfManagedLayer();
        field(plugin, "overlayCompatibility", compatibility);
        field(plugin, "compassAppearance", new CompassAppearance(client, plugin, manager));
        field(plugin, "interfaceLayouts", new InterfaceLayoutsCompatibility(client,
            mock(net.runelite.client.config.ConfigManager.class), manager, plugin, renderer));
        measure("BeforeRender widget and overlay maintenance", () -> {
            plugin.onBeforeRenderStart(new BeforeRender());
            plugin.onBeforeRender(new BeforeRender());
            plugin.onAfterFrame();
        });
        plugin.onBeforeRenderStart(new BeforeRender());
        plugin.onBeforeRender(new BeforeRender());
        measure("Script pre/post during drawing, 44 orb widgets", () -> {
            plugin.onScriptPreFired(new ScriptPreFired(100));
            plugin.onScriptPostFired(new ScriptPostFired(100));
        });
        plugin.onAfterFrame();
        BufferedImage sprite = new BufferedImage(34, 34, BufferedImage.TYPE_INT_ARGB);
        Graphics2D art = sprite.createGraphics();
        art.setColor(Color.BLUE);
        art.fillOval(0, 0, 34, 34);
        art.dispose();
        Overlay drawing = new Overlay()
        {
            @Override public Dimension render(Graphics2D graphics)
            {
                for (int orb = 0; orb < 4; orb++)
                {
                    for (int part = 0; part < 5; part++) graphics.drawImage(sprite, 1600 + orb * 45, 50 + part * 2, null);
                    graphics.setColor(Color.WHITE);
                    graphics.drawString("99", 1600 + orb * 45, 100);
                }
                return null;
            }
        };
        for (int canvasWidth : new int[]{1920, 3840})
        {
            width = canvasWidth; height = canvasWidth * 9 / 16;
            BufferedImage output = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            Graphics2D graphics = output.createGraphics();
            measure("Cached artwork fade, " + width + "x" + height,
                () -> renderer.render(drawing, graphics, "interfaceLayouts", .2f, 1f, 1f));
            measure("Fully transparent artwork, " + width + "x" + height,
                () -> renderer.render(drawing, graphics, "interfaceLayouts", 0f, 1f, 1f));
            graphics.dispose();
        }
    }

    private static void measure(String label, Runnable operation)
    {
        measure(label, operation, 1000);
    }

    private void measureWidgetRecreation() throws Exception
    {
        try { OrbWidgetTransformer.class.getDeclaredMethod("beginDiscovery"); }
        catch (NoSuchMethodException olderBuild) { return; }
        OrbWidgetTransformer tracked = new OrbWidgetTransformer(client);
        Widget[][] children = {EMPTY};
        Widget root = proxy(Widget.class, (method, args) -> {
            switch (method)
            {
                case "getId": return OrbTarget.PRAYER.widgets[0];
                case "getType": return WidgetType.LAYER;
                case "getChildren": case "getDynamicChildren": return children[0];
                case "getStaticChildren": case "getNestedChildren": return EMPTY;
                default: return null;
            }
        });
        measure("Recreated orb child + discovery + script repair", () -> {
            children[0] = new Widget[]{new Node((160 << 16) | 556, null).widget};
            tracked.beginDiscovery();
            tracked.allowClickThroughTree(root);
            tracked.endDiscovery();
            tracked.repairClickThrough();
        });
        measure("Script repair after 6,000 child replacements", tracked::repairClickThrough);
        tracked.restoreOrbWidgetsChangedByUs();
    }

    private OrbInputController inputController(OrbCompatibilityRegistry registry, OrbClickthroughPlugin plugin) throws Exception
    {
        try
        {
            return OrbInputController.class.getDeclaredConstructor(OrbCompatibilityRegistry.class, OrbClickthroughPlugin.class,
                Client.class).newInstance(registry, plugin, client);
        }
        catch (NoSuchMethodException olderBuild)
        {
            return OrbInputController.class.getDeclaredConstructor(OrbCompatibilityRegistry.class, OrbClickthroughPlugin.class)
                .newInstance(registry, plugin);
        }
    }

    private void measureMenuPriority(OrbCompatibilityRegistry registry, OrbClickthroughPlugin plugin) throws Exception
    {
        try { OrbInputController.class.getDeclaredMethod("beginMenu"); }
        catch (NoSuchMethodException olderBuild) { return; }
        OrbInputController input = inputController(registry, plugin);
        List<MenuEntry> entries = new ArrayList<>();
        entries.add(menuEntry(MenuAction.CANCEL, 0, null));
        for (int i = 0; i < 30; i++) entries.add(menuEntry(MenuAction.NPC_THIRD_OPTION, i, null));
        entries.add(menuEntry(MenuAction.CC_OP, OrbTarget.PRAYER.widgets[0], widgets.get(OrbTarget.PRAYER.widgets[0]).widget));
        for (int i = 0; i < 20; i++) entries.add(menuEntry(MenuAction.RUNELITE_OVERLAY, i, null));
        benchmarkEntries = entries.toArray(new MenuEntry[0]);
        benchmarkMenu = proxy(Menu.class, (method, args) -> {
            if (method.equals("getMenuEntries")) return benchmarkEntries;
            if (method.equals("setMenuEntries")) benchmarkEntries = (MenuEntry[]) args[0];
            return null;
        });
        measure("Menu priority, 30 scene + 21 orb/edit actions", () -> { input.beginMenu(); input.finishMenu(); });
        input.restore();
        try { OrbInputController.class.getDeclaredMethod("entryAddedStart", MenuEntryAdded.class); }
        catch (NoSuchMethodException olderBuild) { benchmarkMenu = null; return; }
        MenuEntry[] nativeEntries = entries.toArray(new MenuEntry[0]);
        MenuEntry orbSource = nativeEntries[31];
        MenuEntry widgetless = menuEntry(MenuAction.RUNELITE_HIGH_PRIORITY, 0, null);
        measure("Orb event + widgetless plugin option + menu priority", () -> {
            input.restore();
            benchmarkEntries = nativeEntries;
            MenuEntryAdded event = new MenuEntryAdded(orbSource);
            input.entryAddedStart(event);
            benchmarkEntries = java.util.Arrays.copyOf(nativeEntries, nativeEntries.length + 1);
            benchmarkEntries[nativeEntries.length] = widgetless;
            input.entryAddedEnd(event);
            input.beginMenu(); input.finishMenu();
        });
        input.clear();
        benchmarkMenu = null;
    }

    private MenuEntry menuEntry(MenuAction action, int id, Widget widget)
    {
        Map<String, Object> values = new HashMap<>();
        values.put("Type", action); values.put("Identifier", id); values.put("Param1", id);
        values.put("Widget", widget); values.put("Option", "Benchmark option " + id);
        MenuEntry[] self = new MenuEntry[1];
        self[0] = proxy(MenuEntry.class, (method, args) -> {
            if (method.startsWith("set")) { values.put(method.substring(3), args[0]); return self[0]; }
            if (method.startsWith("get")) return values.get(method.substring(3));
            if (method.startsWith("is")) return values.get(method.substring(2));
            return null;
        });
        return self[0];
    }

    private static void measure(String label, Runnable operation, int iterations)
    {
        for (int i = 0; i < iterations; i++) operation.run();
        long[] times = new long[5];
        long allocated = ALLOCATIONS.getThreadAllocatedBytes(Thread.currentThread().getId());
        for (int batch = 0; batch < times.length; batch++)
        {
            long start = System.nanoTime();
            for (int i = 0; i < iterations; i++) operation.run();
            times[batch] = System.nanoTime() - start;
        }
        allocated = ALLOCATIONS.getThreadAllocatedBytes(Thread.currentThread().getId()) - allocated;
        java.util.Arrays.sort(times);
        System.out.printf("%-58s %9.2f us/op %9.0f bytes/op%n", label,
            times[2] / (iterations * 1000d), allocated / (5d * iterations));
    }

    private void measureSelfManagedLayer() throws Exception
    {
        Class<?> sourceType;
        try { sourceType = Class.forName(InterfaceLayoutsCompatibility.SOULREAPER); }
        catch (ClassNotFoundException unavailable)
        {
            System.out.println("Self-managed-layer workload skipped: supply -PinterfaceLayoutsJar.");
            return;
        }
        var constructor = OverlayManager.class.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        OverlayManager manager = (OverlayManager) constructor.newInstance(java.util.Arrays.stream(constructor.getParameterTypes())
            .map(type -> type == Client.class ? client : mock(type)).toArray());
        // Shared ABOVE_WIDGETS routing is essential here: hundreds of unique
        // manual hooks do not reproduce the global list-sorting cost.
        for (int i = 0; i < 200; i++)
        {
            Overlay unrelated = new Overlay()
            {
                { setLayer(OverlayLayer.ABOVE_WIDGETS); setPosition(OverlayPosition.DYNAMIC); }
                @Override public Dimension render(Graphics2D graphics) { return null; }
            };
            unrelated.setPriority(i % 7);
            manager.add(unrelated);
        }
        Overlay owner = (Overlay) Class.forName(InterfaceLayoutsCompatibility.OVERLAY).getConstructor().newInstance();
        Overlay source = (Overlay) sourceType.getConstructor().newInstance();
        Class<?> extraType = Class.forName("com.soulreaperaxeqol.SoulreaperAxeQoLExtraOrbOverlay");
        var extraConstructor = extraType.getDeclaredConstructors()[0];
        extraConstructor.setAccessible(true);
        Overlay extra = (Overlay) extraConstructor.newInstance(java.util.Arrays.stream(extraConstructor.getParameterTypes())
            .map(type -> type == Client.class ? client : mock(type, org.mockito.Mockito.CALLS_REAL_METHODS)).toArray());
        extra.setLayer(OverlayLayer.ABOVE_WIDGETS);
        field(source, "client", client);
        field(source, "overlays", manager);
        field(source, "config", mock(Class.forName("com.interfacelayout.InterfaceLayoutConfig"), org.mockito.Mockito.CALLS_REAL_METHODS));
        field(source, "imageOwner", extra);
        field(source, "specialIcon", new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB));
        field(source, "axeIcon", new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB));
        manager.add(owner);
        manager.add(extra);
        manager.add(source);
        OrbClickthroughPlugin plugin = new OrbClickthroughPlugin();
        OrbOverlayRenderer renderer = new OrbOverlayRenderer(client);
        InterfaceLayoutsCompatibility layouts = new InterfaceLayoutsCompatibility(client,
            mock(net.runelite.client.config.ConfigManager.class), manager, plugin, renderer);
        OrbOverlayCompatibility bridge = new OrbOverlayCompatibility(manager, new TooltipManager(), plugin, renderer,
            new OrbCompatibilityRegistry(client));
        field(bridge, "interfaceLayouts", layouts);
        layouts.sync();
        var refresh = sourceType.getDeclaredMethod("refresh", boolean.class);
        refresh.setAccessible(true);
        refresh.invoke(source, true);
        bridge.sync();
        measure("Real self-managed renderer + 200 shared-layer overlays", () -> {
            try { refresh.invoke(source, true); }
            catch (ReflectiveOperationException error) { throw new RuntimeException(error); }
            bridge.sync();
        }, 100);
    }

    private Node node(int id, Node parent)
    {
        Node node = new Node(id, parent);
        widgets.put(id, node);
        group.add(node);
        return node;
    }

    private final class Node
    {
        final int id;
        final Node parent;
        Widget widget;
        boolean blocked = true, hidden;
        int opacity;
        Node(int id, Node parent)
        {
            this.id = id; this.parent = parent;
            widget = proxy(Widget.class, (method, args) -> {
                switch (method)
                {
                    case "getId": return id;
                    case "getParent": return parent == null ? null : parent.widget;
                    case "getType": return parent == null ? WidgetType.LAYER : WidgetType.GRAPHIC;
                    case "getStaticChildren":
                        List<Widget> children = new ArrayList<>();
                        for (Node node : group) if (node.parent == this) children.add(node.widget);
                        return children.toArray(EMPTY);
                    case "getDynamicChildren": case "getNestedChildren": return EMPTY;
                    case "getNoClickThrough": return blocked;
                    case "setNoClickThrough": blocked = (Boolean) args[0]; return null;
                    case "getOpacity": return opacity;
                    case "setOpacity": opacity = (Integer) args[0]; return widget;
                    case "isHidden": case "isSelfHidden": return hidden;
                    case "setHidden": hidden = (Boolean) args[0]; return widget;
                    case "getBounds": return new Rectangle(1600, 50, 34, 34);
                    default: return null;
                }
            });
        }
    }

    private interface Call { Object invoke(String method, Object[] arguments); }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Call call)
    {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (object, method, args) -> {
            switch (method.getName())
            {
                case "hashCode": return System.identityHashCode(object);
                case "equals": return object == args[0];
                case "toString": return type.getSimpleName();
            }
            Object value = call.invoke(method.getName(), args);
            if (value != null || !method.getReturnType().isPrimitive() || method.getReturnType() == void.class) return value;
            if (method.getReturnType() == boolean.class) return false;
            if (method.getReturnType() == long.class) return 0L;
            if (method.getReturnType() == float.class) return 0f;
            if (method.getReturnType() == double.class) return 0d;
            return 0;
        });
    }

    private static void field(Object target, String name, Object value) throws Exception
    {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
