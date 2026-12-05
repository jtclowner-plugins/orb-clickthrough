package com.orbclickthrough;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.tooltip.Tooltip;
import net.runelite.client.ui.overlay.tooltip.TooltipManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.OverlayMenuClicked;

/** Adapters for inspected, unmodified orb overlays. Uses public overlay registration APIs only. */
@Singleton
class OrbOverlayCompatibility
{
    private static final OrbTarget[] ORBS = OrbTarget.values();
    private final OverlayManager overlays;
    private final TooltipManager tooltips;
    private final OrbClickthroughPlugin plugin;
    private final OrbOverlayRenderer renderer;
    private final OrbCompatibilityRegistry registry;
    private final Map<Overlay, Adapter> adapters = new IdentityHashMap<>();
    private final float[] artworkPriorities = new float[ORBS.length];

    @Inject
    private InterfaceLayoutsCompatibility interfaceLayouts;

    @Inject
    OrbOverlayCompatibility(OverlayManager overlays, TooltipManager tooltips, OrbClickthroughPlugin plugin,
        OrbOverlayRenderer renderer, OrbCompatibilityRegistry registry)
    {
        this.overlays = overlays;
        this.tooltips = tooltips;
        this.plugin = plugin;
        this.renderer = renderer;
        this.registry = registry;
    }

    void sync()
    {
        List<Overlay> registered = new ArrayList<>();
        // The public predicate API also lets us inspect registrations without reflection.
        overlays.anyMatch(overlay -> { registered.add(overlay); return false; });
        Iterator<Map.Entry<Overlay, Adapter>> iterator = adapters.entrySet().iterator();
        while (iterator.hasNext())
        {
            Map.Entry<Overlay, Adapter> entry = iterator.next();
            Adapter adapter = entry.getValue();
            boolean sourcePresent = adapter.detachedSource ? interfaceLayoutsOwnerPresent() : registered.contains(entry.getKey());
            if (adapter.detachedSource && sourcePresent)
            {
                // Its owner can legitimately register it again after changing a layer.
                if (registered.contains(entry.getKey())) overlays.remove(entry.getKey());
                adapter.syncSourcePresentation();
            }
            Binding binding = binding(entry.getKey(), adapter.originalHooks);
            if (!sourcePresent || !registered.contains(entry.getValue())
                || capturedByInterfaceLayouts(entry.getKey())
                || adapter.detachedSource != detachSource(entry.getKey())
                || !adapter.detachedSource && (entry.getKey().getLayer() != OverlayLayer.MANUAL
                    || !entry.getKey().getDrawHooks().isEmpty())
                || entry.getKey().getPosition() != entry.getValue().getPosition()
                || entry.getKey().getPriority() != adapter.originalPriority
                || binding == null || !binding.equals(adapter.binding))
            {
                restore(entry.getValue());
                iterator.remove();
            }
        }
        for (Overlay overlay : registered)
        {
            if (overlay instanceof Adapter || adapters.containsKey(overlay) || capturedByInterfaceLayouts(overlay)) continue;
            Binding binding = binding(overlay, overlay.getDrawHooks());
            if (binding == null
                || !overlay.getDrawHooks().isEmpty() && !binding.hooks
                || (!binding.hooks && overlay.getPosition() != OverlayPosition.DYNAMIC && overlay.getPosition() != OverlayPosition.TOOLTIP && overlay.getPosition() != OverlayPosition.DETACHED)
                || overlay.getLayer() == OverlayLayer.MANUAL && overlay.getDrawHooks().isEmpty())
            {
                continue;
            }
            Adapter adapter = new Adapter(overlay, binding,
                overlay.getClass().getName().equals("io.hydrox.quickprayerpreview.QuickPrayerPreviewOverlay"));
            if (adapter.detachedSource)
            {
                // This renderer repairs its own layer on every refresh. Keep that
                // layer intact and forward its drawing through one registration.
                overlays.remove(overlay);
            }
            else
            {
                // Keep ordinary originals registered for their owner's remove().
                overlay.setLayer(OverlayLayer.MANUAL);
                overlay.getDrawHooks().clear();
            }
            adapters.put(overlay, adapter);
            overlays.add(adapter);
        }
        syncDrawOrder();
    }

    private void syncDrawOrder()
    {
        java.util.Arrays.fill(artworkPriorities, Float.NEGATIVE_INFINITY);
        for (Adapter adapter : adapters.values())
            if (adapter.binding.artwork && adapter.usesWidgetLayer())
                for (OrbTarget orb : ORBS)
                    if (adapter.binding.covers(orb))
                        artworkPriorities[orb.ordinal()] = Math.max(artworkPriorities[orb.ordinal()], adapter.getPriority());
        for (Adapter adapter : adapters.values())
        {
            if (adapter.binding.artwork) continue;
            float priority = adapter.originalPriority;
            if (adapter.usesWidgetLayer())
                for (OrbTarget orb : ORBS)
                    if (adapter.binding.covers(orb))
                        priority = Math.max(priority, Math.nextUp(artworkPriorities[orb.ordinal()]));
            if (priority == adapter.getPriority()) continue;
            // Dynamic overlays with higher priority draw later. Change only the
            // adapter, and rebuild routing only when its effective order changes.
            adapter.setPriority(priority);
            overlays.remove(adapter);
            overlays.add(adapter);
        }
    }

    private Binding binding(Overlay overlay, List<Integer> hooks)
    {
        OrbTarget target = registry.forHooks(hooks);
        if (target != null) return new Binding(target.key, false, true);
        String orb = orbFor(overlay.getClass().getName());
        return orb == null ? null : new Binding(orb,
            InterfaceLayoutsCompatibility.isReplacementArtwork(overlay.getClass().getName()), false);
    }

    static final class Binding
    {
        final String orb;
        final boolean artwork;
        final boolean hooks;

        Binding(String orb, boolean artwork, boolean hooks)
        {
            this.orb = orb;
            this.artwork = artwork;
            this.hooks = hooks;
        }

        boolean covers(OrbTarget target)
        {
            switch (orb)
            {
                case "interfaceLayouts": return target == OrbTarget.HEALTH || target == OrbTarget.PRAYER
                    || target == OrbTarget.RUN || target == OrbTarget.SPECIAL;
                case "interfaceLayoutsFrames": return target == OrbTarget.COMPASS;
                case "regeneration": return target == OrbTarget.HEALTH || target == OrbTarget.SPECIAL;
                default: return orb.equals(target.key);
            }
        }

        @Override public boolean equals(Object other)
        {
            if (!(other instanceof Binding)) return false;
            Binding binding = (Binding) other;
            return orb.equals(binding.orb) && artwork == binding.artwork && hooks == binding.hooks;
        }

        @Override public int hashCode() { return java.util.Objects.hash(orb, artwork, hooks); }
    }

    static String orbFor(String className)
    {
        switch (className)
        {
            case InterfaceLayoutsCompatibility.OVERLAY: return "interfaceLayouts";
            case InterfaceLayoutsCompatibility.FRAMES: return "interfaceLayoutsFrames";
            case InterfaceLayoutsCompatibility.SHIELD: return "special";
            case InterfaceLayoutsCompatibility.SOULREAPER: return "special";
            case "net.runelite.client.plugins.prayer.PrayerDoseOverlay":
            case "net.runelite.client.plugins.prayer.PrayerFlickOverlay":
            case "io.hydrox.quickprayerpreview.QuickPrayerPreviewOverlay": return "prayer";
            case "net.runelite.client.plugins.runenergy.RunEnergyOverlay": return "run";
            case "net.runelite.client.plugins.poison.PoisonOverlay":
            case "com.github.corhen.poisonring.PoisonRingOverlay": return "health";
            case "com.soulreaperaxeqol.SoulreaperAxeQoLNativeOrbOverlay":
            case "com.bram91.specregen.SpecRegenTimerOverlay":
            case "com.soulreaperaxeqol.SoulreaperAxeQoLExtraOrbOverlay": return "special";
            case "net.runelite.client.plugins.regenmeter.RegenMeterOverlay": return "regeneration";
            default: return null;
        }
    }

    void stop()
    {
        for (Adapter adapter : adapters.values())
        {
            restore(adapter);
        }
        adapters.clear();
        renderer.clear();
    }

    void releaseInterfaceLayoutsSources()
    {
        Iterator<Map.Entry<Overlay, Adapter>> iterator = adapters.entrySet().iterator();
        while (iterator.hasNext())
        {
            Map.Entry<Overlay, Adapter> entry = iterator.next();
            if (capturedByInterfaceLayouts(entry.getKey()))
            {
                restore(entry.getValue());
                iterator.remove();
            }
        }
    }

    private boolean capturedByInterfaceLayouts(Overlay overlay)
    {
        return interfaceLayouts != null && interfaceLayouts.capturesSource(overlay.getClass().getName());
    }

    private boolean interfaceLayoutsOwnerPresent()
    {
        return overlays.anyMatch(overlay -> InterfaceLayoutsCompatibility.OVERLAY.equals(overlay.getClass().getName()));
    }

    private boolean detachSource(Overlay overlay)
    {
        return InterfaceLayoutsCompatibility.SOULREAPER.equals(overlay.getClass().getName())
            && interfaceLayoutsOwnerPresent();
    }

    private void restore(Adapter adapter)
    {
        adapter.syncGeometry();
        if (adapter.detachedSource)
        {
            overlays.remove(adapter);
            if (interfaceLayoutsOwnerPresent() && !overlays.anyMatch(overlay -> overlay == adapter.original))
                overlays.add(adapter.original);
            return;
        }
        if (adapter.original.getLayer() == OverlayLayer.MANUAL)
        {
            adapter.original.setLayer(adapter.originalLayer);
        }
        if (adapter.original.getDrawHooks().isEmpty()) adapter.original.getDrawHooks().addAll(adapter.originalHooks);
        // Never re-add an original removed by its owner. Removal rebuilds layer registrations.
        overlays.remove(adapter);
    }

    void forwardMenu(OverlayMenuClicked event, EventBus events)
    {
        if (event.getOverlay() instanceof Adapter && adapters.containsValue(event.getOverlay()))
            events.post(new OverlayMenuClicked(event.getEntry(), ((Adapter) event.getOverlay()).original));
    }

    final class Adapter extends Overlay
    {
        private final Overlay original;
        private final OverlayLayer originalLayer;
        private float originalPriority;
        private final List<Integer> originalHooks;
        private final Binding binding;
        private final String orb;
        private final boolean directTooltip;
        private final boolean detachedSource;
        private java.awt.Point lastLocation;
        private java.awt.Dimension lastSize;
        private OverlayPosition lastPosition;

        Adapter(Overlay original, Binding binding, boolean directTooltip)
        {
            super(original.getPlugin());
            this.original = original;
            this.originalLayer = original.getLayer();
            this.originalPriority = original.getPriority();
            this.binding = binding;
            this.orb = binding.orb;
            this.originalHooks = List.copyOf(original.getDrawHooks());
            this.directTooltip = directTooltip;
            this.detachedSource = detachSource(original);
            setPosition(original.getPosition());
            setLayer(originalLayer);
            getDrawHooks().addAll(originalHooks);
            setPriority(original.getPriority());
            setMovable(original.isMovable());
            setSnappable(original.isSnappable());
            setPreferredLocation(original.getPreferredLocation());
            setPreferredPosition(original.getPreferredPosition());
            setPreferredSize(original.getPreferredSize());
            getBounds().setBounds(original.getBounds());
            rememberGeometry();
        }

        private void syncSourcePresentation()
        {
            if (getLayer() == original.getLayer() && getPosition() == original.getPosition()
                && originalPriority == original.getPriority() && getDrawHooks().equals(original.getDrawHooks())) return;
            setLayer(original.getLayer());
            setPosition(original.getPosition());
            originalPriority = original.getPriority();
            setPriority(originalPriority);
            getDrawHooks().clear();
            getDrawHooks().addAll(original.getDrawHooks());
            overlays.remove(this);
            overlays.add(this);
        }

        private boolean usesWidgetLayer()
        {
            return getLayer() == OverlayLayer.ABOVE_WIDGETS && getPosition() == OverlayPosition.DYNAMIC
                && (getPreferredPosition() == null || getPreferredPosition() == OverlayPosition.DYNAMIC)
                && getDrawHooks().isEmpty();
        }

        @Override
        public String getName()
        {
            return original.getName();
        }

        @Override public java.util.List<net.runelite.client.ui.overlay.OverlayMenuEntry> getMenuEntries()
        {
            return original.getMenuEntries();
        }

        @Override public java.awt.Rectangle getParentBounds() { return original.getParentBounds(); }

        @Override public boolean onDrag(Overlay other)
        {
            return original.onDrag(other instanceof Adapter ? ((Adapter) other).original : other);
        }

        @Override public void onMouseOver()
        {
            boolean suppress = suppressTooltips();
            Set<Tooltip> existing = suppress ? tooltipSnapshot() : null;
            try { original.onMouseOver(); }
            finally { if (suppress) tooltips.getTooltips().removeIf(tooltip -> !existing.contains(tooltip)); }
        }

        private boolean suppressTooltips()
        {
            // Combined renderers can call another plugin's tooltip producer. Use
            // the hovered orb's policy rather than treating the renderer name as an orb.
            for (OrbTarget target : ORBS)
                if (binding.covers(target) && plugin.suppressPluginTooltip(target.key)
                    && (target.key.equals(orb) || registry.isMouseOver(target))) return true;
            return false;
        }

        private Set<Tooltip> tooltipSnapshot()
        {
            Set<Tooltip> existing = Collections.newSetFromMap(new IdentityHashMap<>());
            existing.addAll(tooltips.getTooltips());
            return existing;
        }

        @Override
        public Dimension render(Graphics2D graphics)
        {
            // Owner may have stopped after sync(), before this rendering pass.
            if (detachedSource ? !interfaceLayoutsOwnerPresent()
                : original.getLayer() != OverlayLayer.MANUAL || !overlays.anyMatch(o -> o == original))
            {
                return null;
            }
            boolean suppress = suppressTooltips();
            if (suppress && directTooltip)
            {
                original.getBounds().setSize(0, 0);
                return null;
            }
            syncGeometry();
            original.getBounds().setLocation(getBounds().getLocation());
            Set<Tooltip> existing = suppress ? tooltipSnapshot() : null;
            try
            {
                Dimension size = "interfaceLayouts".equals(orb)
                    ? interfaceLayouts.render(original, graphics)
                    : "interfaceLayoutsFrames".equals(orb)
                    ? interfaceLayouts.renderFrames(original, graphics)
                    : renderer.render(original, graphics, orb,
                        directTooltip ? 1f : binding.artwork
                            ? plugin.nativeOrbOpacity(orb) : plugin.pluginOverlayOpacity(orb),
                        plugin.pluginOverlayOpacity("health"), plugin.pluginOverlayOpacity("special"));
                getBounds().setLocation(original.getBounds().getLocation());
                original.getBounds().setSize(size == null ? new Dimension() : size);
                return size;
            }
            finally
            {
                if (suppress)
                {
                    // Rendering is synchronous on the client thread. Remove only objects this
                    // known producer just added, preserving every pre-existing tooltip by identity.
                    tooltips.getTooltips().removeIf(tooltip -> !existing.contains(tooltip));
                }
            }
        }

        private void syncGeometry()
        {
            // Anchors can move the owner; dragging can move the adapter. Propagate
            // whichever changed since the last draw without disabling either path.
            if (!java.util.Objects.equals(original.getPreferredLocation(), lastLocation))
                setPreferredLocation(original.getPreferredLocation());
            else original.setPreferredLocation(getPreferredLocation());
            if (!java.util.Objects.equals(original.getPreferredSize(), lastSize))
                setPreferredSize(original.getPreferredSize());
            else original.setPreferredSize(getPreferredSize());
            if (original.getPreferredPosition() != lastPosition)
                setPreferredPosition(original.getPreferredPosition());
            else original.setPreferredPosition(getPreferredPosition());
            setMovable(original.isMovable());
            setSnappable(original.isSnappable());
            rememberGeometry();
        }

        private void rememberGeometry()
        {
            lastLocation = original.getPreferredLocation() == null ? null
                : new java.awt.Point(original.getPreferredLocation());
            lastSize = original.getPreferredSize() == null ? null
                : new java.awt.Dimension(original.getPreferredSize());
            lastPosition = original.getPreferredPosition();
        }
    }
}
