package com.orbclickthrough;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.geom.Ellipse2D;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayManager;

/** Coordinates input and copied artwork using public widget and overlay APIs. */
@Singleton
class InterfaceLayoutsCompatibility
{
    static final String OVERLAY = "com.interfacelayout.layout.orbs.CircularOrbs";
    static final String FRAMES = OVERLAY + "$1";
    static final String SHIELD = "com.interfacelayout.layout.orbs.ShieldSpecialOrb";
    static final String SOULREAPER = "com.interfacelayout.layout.orbs.SoulreaperOrbCompatibility";
    private static final int[] COMPASSES = {InterfaceID.ToplevelPreEoc.MAP_MINIMAP_GRAPHIC6,
        InterfaceID.ToplevelOsrsStretch.MAP_MINIMAP_GRAPHIC6, InterfaceID.Toplevel.MAPCONTAINER_GRAPHIC5,
        InterfaceID.Toplevel.MAPCONTAINER_GRAPHIC3};
    private static final String[] ORDER_NAMES = {"HITPOINTS", "PRAYER", "RUN", "SPECIAL"};
    private static final String[] ORBS = {"health", "prayer", "run", "special"};
    private static final int[] ROOTS = {InterfaceID.Orbs.ORB_HEALTH, InterfaceID.Orbs.ORB_PRAYER,
        InterfaceID.Orbs.ORB_RUNENERGY, InterfaceID.Orbs.ORB_SPECENERGY};
    private static final int[] BACKINGS = {InterfaceID.Orbs.HEALTH_BACKING, InterfaceID.Orbs.PRAYER_BACKING,
        InterfaceID.Orbs.RUNENERGY_BACKING, InterfaceID.Orbs.SPECENERGY_BACKING};

    private final Client client;
    private final ConfigManager configs;
    private final OverlayManager overlays;
    private final OrbClickthroughPlugin plugin;
    private final OrbOverlayRenderer renderer;
    private boolean present;
    private Overlay detectedOverlay;
    private boolean nativeTimers;
    private boolean soulreaper;

    @Inject
    InterfaceLayoutsCompatibility(Client client, ConfigManager configs, OverlayManager overlays,
        OrbClickthroughPlugin plugin, OrbOverlayRenderer renderer)
    {
        this.client = client;
        this.configs = configs;
        this.overlays = overlays;
        this.plugin = plugin;
        this.renderer = renderer;
    }

    void sync()
    {
        present = overlays.anyMatch(overlay -> {
            if (!OVERLAY.equals(overlay.getClass().getName())) return false;
            if (detectedOverlay != overlay)
            {
                detectedOverlay = overlay;
                ClassLoader loader = overlay.getClass().getClassLoader();
                nativeTimers = loader.getResource("com/interfacelayout/layout/orbs/NativeOrbTimerCompatibility.class") != null;
                soulreaper = loader.getResource("com/interfacelayout/layout/orbs/SoulreaperOrbCompatibility.class") != null;
            }
            return true;
        });
        if (!present) detectedOverlay = null;
    }

    boolean isPresent()
    {
        return present;
    }

    boolean capturesSource(String className)
    {
        if (!present) return false;
        boolean supported;
        switch (className)
        {
            case "net.runelite.client.plugins.prayer.PrayerDoseOverlay":
            case "net.runelite.client.plugins.regenmeter.RegenMeterOverlay": supported = nativeTimers; break;
            case "com.soulreaperaxeqol.SoulreaperAxeQoLNativeOrbOverlay":
            case "com.soulreaperaxeqol.SoulreaperAxeQoLExtraOrbOverlay": supported = soulreaper; break;
            default: return false;
        }
        return supported && !Boolean.parseBoolean(configs.getConfiguration("interfacelayout", "editInterface"));
    }

    static boolean isReplacementArtwork(String className)
    {
        return OVERLAY.equals(className) || FRAMES.equals(className)
            || SHIELD.equals(className) || SOULREAPER.equals(className);
    }

    Dimension render(Overlay original, Graphics2D graphics)
    {
        float opacity = renderOpacity(0);
        boolean uniform = true;
        for (int i = 1; i < ORBS.length; i++) uniform &= renderOpacity(i) == opacity;
        if (uniform) return renderer.render(original, graphics, "interfaceLayouts", opacity, 1f, 1f);

        // The overlay caches native sprites before our widget opacity is applied. Render
        // each cached orb in isolation, then composite it once. This also preserves the
        // user's stacking order when selected and unselected orbs overlap.
        Map<Widget, Boolean> visibility = new IdentityHashMap<>();
        Widget[] roots = new Widget[ROOTS.length];
        for (int i = 0; i < roots.length; i++)
        {
            roots[i] = client.getWidget(ROOTS[i]);
            if (roots[i] != null) visibility.put(roots[i], roots[i].isSelfHidden());
        }
        Dimension size = null;
        try
        {
            for (int index : order())
            {
                if (roots[index] == null || visibility.get(roots[index])) continue;
                for (Widget root : roots) if (root != null) root.setHidden(true);
                roots[index].setHidden(false);
                Dimension rendered = renderer.render(original, graphics, ORBS[index],
                    renderOpacity(index), 1f, 1f);
                if (rendered != null) size = rendered;
            }
        }
        finally
        {
            visibility.forEach(Widget::setHidden);
        }
        return size;
    }

    private float renderOpacity(int index)
    {
        Widget backing = client.getWidget(BACKINGS[index]);
        // While sprites load, Interface Layouts leaves the native artwork in place
        // and its fallback timers already read our live widget alpha. Cached artwork
        // instead has a backing at opacity 255 and needs the final composite fade.
        return backing != null && backing.getOpacity() < 255 ? 1f : plugin.nativeOrbOpacity(ORBS[index]);
    }

    Dimension renderFrames(Overlay original, Graphics2D graphics)
    {
        float opacity = plugin.nativeOrbOpacity("compass");
        Shape circle = compassArea();
        return opacity == 1f || circle == null ? original.render(graphics)
            : renderer.renderRegion(original, graphics, circle, opacity);
    }

    private Shape compassArea()
    {
        for (int id : COMPASSES)
        {
            Widget widget = client.getWidget(id);
            if (widget == null || widget.isHidden() || widget.getBounds() == null) continue;
            Rectangle bounds = new Rectangle(widget.getBounds());
            if (bounds.isEmpty()) continue;
            // Include antialiased rim pixels just outside the geometric circle.
            bounds.grow(5, 5);
            return new Ellipse2D.Double(bounds.x, bounds.y, bounds.width, bounds.height);
        }
        return null;
    }

    private List<Integer> order()
    {
        List<Integer> order = new ArrayList<>();
        String stored = configs.getConfiguration("interfacelayout", "orbStackOrder");
        if (stored != null)
            for (String name : stored.split(","))
                for (int i = 0; i < ORDER_NAMES.length; i++)
                    if (ORDER_NAMES[i].equals(name.trim()) && !order.contains(i)) order.add(i);
        for (int i = 0; i < ROOTS.length; i++) if (!order.contains(i)) order.add(i);
        return order;
    }
}
