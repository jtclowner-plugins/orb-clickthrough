package com.orbclickthrough;

import com.google.inject.Provides;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.events.ClientTick;
import net.runelite.api.events.BeforeRender;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.events.MenuShouldLeftClick;
import net.runelite.api.events.MenuEntryAdded;
import net.runelite.api.events.PostClientTick;
import net.runelite.api.events.ScriptPreFired;
import net.runelite.api.events.ScriptPostFired;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.OverlayMenuClicked;
import net.runelite.client.ui.DrawManager;
import net.runelite.client.input.KeyManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.util.HotkeyListener;

@Slf4j
@PluginDescriptor(
		name = "Orb Clickthrough",
		configName = "orbclickthroughplugin",
		description = "Makes selected minimap orb buttons click-through with a configurable hotkey.",
		tags = {"orbs", "orb", "minimap", "clickthrough", "hotkey"}
)
public class OrbClickthroughPlugin extends Plugin
{
	private static final String CONFIG_GROUP = "orbclickthrough";
	private static final int NO_ACTIVE_MAP_NOCLICK_0 = -1;

	private static final int WORLDMAP_TOOLTIP = InterfaceID.Orbs.TOOLTIP;

	// Radar noclick regions that cover the world map/wiki/logout/radar orb areas.
	// Resizable Modern
	private static final int MODERN_MAP_NOCLICK_0 = InterfaceID.ToplevelPreEoc.MAP_NOCLICK_0; // Radar/logout
	private static final int MODERN_MAP_NOCLICK_1 = InterfaceID.ToplevelPreEoc.MAP_NOCLICK_1;
	private static final int MODERN_MAP_NOCLICK_2 = InterfaceID.ToplevelPreEoc.MAP_NOCLICK_2;
	private static final int MODERN_MAP_NOCLICK_3 = InterfaceID.ToplevelPreEoc.MAP_NOCLICK_3;
	private static final int MODERN_MAP_NOCLICK_4 = InterfaceID.ToplevelPreEoc.MAP_NOCLICK_4;
	private static final int MODERN_MAP_NOCLICK_5 = InterfaceID.ToplevelPreEoc.MAP_NOCLICK_5;

	// Resizable Classic
	private static final int CLASSIC_MAP_NOCLICK_0 = InterfaceID.ToplevelOsrsStretch.MAP_NOCLICK_0; // Radar/logout
	private static final int CLASSIC_MAP_NOCLICK_1 = InterfaceID.ToplevelOsrsStretch.MAP_NOCLICK_1;
	private static final int CLASSIC_MAP_NOCLICK_2 = InterfaceID.ToplevelOsrsStretch.MAP_NOCLICK_2;
	private static final int CLASSIC_MAP_NOCLICK_3 = InterfaceID.ToplevelOsrsStretch.MAP_NOCLICK_3;
	private static final int CLASSIC_MAP_NOCLICK_4 = InterfaceID.ToplevelOsrsStretch.MAP_NOCLICK_4;
	private static final int CLASSIC_MAP_NOCLICK_5 = InterfaceID.ToplevelOsrsStretch.MAP_NOCLICK_5;

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private KeyManager keyManager;

	@Inject
	private OrbClickthroughConfig config;

	@Inject
	private OrbWidgetTransformer widgetTransformer;

	@Inject
	private OrbOverlayCompatibility overlayCompatibility;

	@Inject
	private InterfaceLayoutsCompatibility interfaceLayouts;

	@Inject
	private OrbCompatibilityRegistry orbRegistry;

	@Inject
	private OrbInputController orbInput;

	@Inject
	private EventBus eventBus;
	private EventBus.Subscriber beforeTick;
	private EventBus.Subscriber beforeRender;
	private EventBus.Subscriber beforeMenuSort;
	private EventBus.Subscriber beforeMenuEntry, afterMenuEntry;
	@Inject
	private DrawManager drawManager;
	private Runnable afterFrame;

	private HotkeyListener hotkeyListener;
	private volatile boolean running;
	private volatile long lifecycleGeneration;

	@Inject
	private CompassAppearance compassAppearance;

	private boolean hotkeyHeld;
	private boolean toggleActive;

	private boolean noClickRegionsSynced;
	private int noClickRegionsSyncedForMapNoClick0 = NO_ACTIVE_MAP_NOCLICK_0;
	private boolean orbWidgetsApplied;
	private int scriptDepth;
	private boolean drawingFrame;

	@Override
	protected void startUp()
	{
		final long startedGeneration = ++lifecycleGeneration;
		running = true;
		hotkeyHeld = false;
		toggleActive = false;
		scriptDepth = 0;
		drawingFrame = false;
		beforeTick = eventBus.register(ClientTick.class, this::onClientTickStart, Float.POSITIVE_INFINITY);
		beforeRender = eventBus.register(BeforeRender.class, this::onBeforeRenderStart, Float.POSITIVE_INFINITY);
		beforeMenuSort = eventBus.register(PostMenuSort.class, this::onPostMenuSortStart, Float.POSITIVE_INFINITY);
		beforeMenuEntry = eventBus.register(MenuEntryAdded.class, this::onMenuEntryAddedStart, Float.POSITIVE_INFINITY);
		afterMenuEntry = eventBus.register(MenuEntryAdded.class, this::onMenuEntryAddedEnd, Float.NEGATIVE_INFINITY);
		afterFrame = () -> clientThread.invoke(() -> {
			if (running && lifecycleGeneration == startedGeneration) onAfterFrame();
		});
		drawManager.registerEveryFrameListener(afterFrame);
		log.debug("Orb Clickthrough started");

		hotkeyListener = new HotkeyListener(() -> config.hotkey())
		{
			@Override
			public void hotkeyPressed()
			{
				if (!running || lifecycleGeneration != startedGeneration) return;
				if (config.activationMode() == OrbClickthroughActivationMode.TOGGLE_CLICK_THROUGH)
				{
					toggleActive = !toggleActive;
				}
				else
				{
					hotkeyHeld = true;
				}

				clientThread.invokeLater(OrbClickthroughPlugin.this::syncState);
			}

			@Override
			public void hotkeyReleased()
			{
				if (!running || lifecycleGeneration != startedGeneration) return;
				if (config.activationMode() != OrbClickthroughActivationMode.TOGGLE_CLICK_THROUGH)
				{
					hotkeyHeld = false;
					clientThread.invokeLater(OrbClickthroughPlugin.this::syncState);
				}
			}
		};

		keyManager.registerKeyListener(hotkeyListener);
		markNoClickRegionsDirty();
		clientThread.invokeLater(() -> {
			if (!running || lifecycleGeneration != startedGeneration) return;
			orbInput.clear();
			syncState();
		});
	}

	@Override
	protected void shutDown()
	{
		final long stoppedGeneration = ++lifecycleGeneration;
		running = false;
		drawingFrame = false;
		eventBus.unregister(beforeTick);
		eventBus.unregister(beforeRender);
		eventBus.unregister(beforeMenuSort);
		eventBus.unregister(beforeMenuEntry);
		eventBus.unregister(afterMenuEntry);
		if (afterFrame != null) drawManager.unregisterEveryFrameListener(afterFrame);
		beforeTick = null;
		beforeRender = null;
		beforeMenuSort = null;
		beforeMenuEntry = afterMenuEntry = null;
		afterFrame = null;
		if (hotkeyListener != null)
		{
			keyManager.unregisterKeyListener(hotkeyListener);
			hotkeyListener = null;
		}

		clientThread.invokeLater(() ->
		{
			if (running || lifecycleGeneration != stoppedGeneration) return;
			orbInput.clear();
			scriptDepth = 0;
			compassAppearance.stop();
			overlayCompatibility.stop();
			widgetTransformer.restoreEverythingChangedByUs();
			hotkeyHeld = false;
			toggleActive = false;
			orbWidgetsApplied = false;
			markNoClickRegionsDirty();
		});

		log.debug("Orb Clickthrough stopped");
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() != GameState.LOGGED_IN)
		{
			drawingFrame = false;
			orbInput.clear();
			scriptDepth = 0;
			widgetTransformer.restoreEverythingChangedByUs();
			hotkeyHeld = false;
			toggleActive = false;
			orbWidgetsApplied = false;
			markNoClickRegionsDirty();
			return;
		}

		markNoClickRegionsDirty();
		clientThread.invokeLater(this::syncState);
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded event)
	{
		if (client.getGameState() != GameState.LOGGED_IN)
		{
			return;
		}

		/*
		 * Widgets can be recreated after login, layout changes, or other plugin changes.
		 * Resync on widget loads instead of doing the same work every client tick.
		 */
		markNoClickRegionsDirty();

		if (orbWidgetsApplied)
		{
			widgetTransformer.restoreOrbWidgetsChangedByUs();
			orbWidgetsApplied = false;
		}

		clientThread.invokeLater(this::syncState);
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (!CONFIG_GROUP.equals(event.getGroup()))
		{
			return;
		}

		clientThread.invokeLater(() ->
		{
			orbInput.restore();
			widgetTransformer.restoreEverythingChangedByUs();
			if ("hotkey".equals(event.getKey()) || "activationMode".equals(event.getKey()))
			{
				hotkeyHeld = false;
				toggleActive = false;
			}
			orbWidgetsApplied = false;
			markNoClickRegionsDirty();
			syncState();
		});
	}

	// Register the early phases separately: @Subscribe requires one method named on<Event>.
	void onClientTickStart(ClientTick event)
	{
		if (running)
		{
			drawingFrame = false;
			orbInput.abort();
			interfaceLayouts.sync();
		}
		// Remove the previous frame's tint before game scripts update orb visuals.
		widgetTransformer.restoreTransparency();
		widgetTransformer.restoreHoverEffects();
	}

	@Subscribe(priority = -100)
	public void onClientTick(ClientTick event)
	{
		// This is deliberately cheap and idempotent. It also repairs widget state
		// if another plugin or a client update recreates or resets an orb child.
		syncState();
		syncExtraNoClickRegionState();
	}

	@Subscribe(priority = -1000)
	public void onPostClientTick(PostClientTick event)
	{
		if (!running) return;
		drawingFrame = false;
		orbInput.abort();
        repairState();
	}

	@Subscribe(priority = 100)
	public void onOverlayMenuClicked(OverlayMenuClicked event)
	{
		if (running) overlayCompatibility.forwardMenu(event, eventBus);
	}

	@Subscribe(priority = Float.POSITIVE_INFINITY)
	public void onScriptPreFired(ScriptPreFired event)
	{
		if (!running) return;
		scriptDepth++;
		widgetTransformer.restoreTransparency();
		widgetTransformer.restoreHoverEffects();
	}

	@Subscribe(priority = Float.NEGATIVE_INFINITY)
	public void onScriptPostFired(ScriptPostFired event)
	{
		if (!running) return;
		scriptDepth = Math.max(0, scriptDepth - 1);
		if (scriptDepth == 0)
		{
            repairState();
			// Scripts see the untinted widgets, but native drawing can resume in
			// this same frame. Restore its appearance after the outer script ends.
			applyFrameAppearance();
		}
	}

	void onBeforeRenderStart(BeforeRender event)
	{
		if (!running) return;
		drawingFrame = false;
		scriptDepth = 0;
		orbInput.abort();
		// Render frames can outnumber client ticks. Never let another renderer
		// cache the opacity or hidden state applied for the preceding frame.
		widgetTransformer.restoreTransparency();
		widgetTransformer.restoreHoverEffects();
		interfaceLayouts.sync();
		// Let Interface Layouts acquire the original companion overlays before it
		// captures their art. Our final adapters then fade its composed result once.
		if (interfaceLayouts.isPresent()) overlayCompatibility.releaseInterfaceLayoutsSources();
	}

	@Subscribe(priority = Float.NEGATIVE_INFINITY)
	public void onBeforeRender(BeforeRender event)
	{
		if (!running) return;
		syncState();
		overlayCompatibility.sync();
		compassAppearance.beginFrame();
		drawingFrame = true;
		applyFrameAppearance();
	}

	private void applyFrameAppearance()
	{
		if (drawingFrame && running && scriptDepth == 0
			&& client.getGameState() == GameState.LOGGED_IN && shouldApplyNow())
		{
			if (config.suppressOrbTooltips())
			{
				widgetTransformer.suppressHoverEffects();
			}
			widgetTransformer.applyTransparency(config.clickThroughTransparency());
		}
	}

	void onAfterFrame()
	{
		if (!running) return;
		drawingFrame = false;
		widgetTransformer.restoreTransparency();
		widgetTransformer.restoreHoverEffects();
		// Native menu assembly is before ClientTick. These properties must already
		// be click-through when the next interface traversal begins.
        repairState();
	}

	void onPostMenuSortStart(PostMenuSort event)
	{
		if (running && client.getGameState() == GameState.LOGGED_IN && shouldApplyNow()) orbInput.beginMenu();
		else orbInput.restore();
	}

	void onMenuEntryAddedStart(MenuEntryAdded event)
	{
		if (running && client.getGameState() == GameState.LOGGED_IN) orbInput.entryAddedStart(event);
	}

	void onMenuEntryAddedEnd(MenuEntryAdded event)
	{
		if (running) orbInput.entryAddedEnd(event);
	}

	boolean suppressPluginTooltip(String orb)
	{
		return isOrbClickThrough(orb) && config.suppressOrbTooltips();
	}

	boolean isOrbClickThrough(String orb)
	{
		return running && client.getGameState() == GameState.LOGGED_IN && shouldApplyNow() && managesOrb(orb);
	}

	float pluginOverlayOpacity(String orb)
	{
		return running && client.getGameState() == GameState.LOGGED_IN && shouldApplyNow()
				&& managesOrb(orb) && config.fadePluginOverlays()
				? 1f - Math.max(0, Math.min(100, config.clickThroughTransparency())) / 100f : 1f;
	}

	float nativeOrbOpacity(String orb)
	{
		return running && client.getGameState() == GameState.LOGGED_IN && shouldApplyNow() && managesOrb(orb)
				? 1f - Math.max(0, Math.min(100, config.clickThroughTransparency())) / 100f : 1f;
	}

	private boolean managesOrb(String orb)
	{
		OrbTarget target = OrbTarget.named(orb);
		return target != null && target.managed(config);
	}

	@Subscribe(priority = Float.NEGATIVE_INFINITY)
	public void onPostMenuSort(PostMenuSort event)
	{
		if (running && client.getGameState() == GameState.LOGGED_IN && shouldApplyNow()) orbInput.finishMenu();
		else orbInput.restore();
	}

	@Subscribe(priority = Float.NEGATIVE_INFINITY)
	public void onMenuShouldLeftClick(MenuShouldLeftClick event)
	{
		if (running && client.getGameState() == GameState.LOGGED_IN && shouldApplyNow())
		{
			orbInput.prioritizeForClick();
			if (orbInput.shouldForceMenu()) event.setForceRightClick(true);
		}
	}

	private void syncState()
    {
        applyState(true);
    }

    private void repairState()
    {
        // A tick can run hundreds of scripts. Repair tracked widgets and live
        // dynamic children here; discover static/nested trees at tick/frame boundaries.
        applyState(false);
    }

    private void applyState(boolean discoverWidgets)
	{
		if (!running || client.getGameState() != GameState.LOGGED_IN)
		{
			return;
		}

		// MAP_NOCLICK bounds are plugin-lifetime changes.
		// They are not tied to hotkey state or individual orb config options.
		syncNoClickRegions();

		boolean shouldApply = shouldApplyNow();

		if (shouldApply)
		{
            if (discoverWidgets || !orbWidgetsApplied) applyConfiguredOrbChanges();
            else widgetTransformer.repairClickThrough();
			orbWidgetsApplied = true;
		}
		else
		{
			orbInput.restore();
			if (orbWidgetsApplied)
			{
				widgetTransformer.restoreOrbWidgetsChangedByUs();
				orbWidgetsApplied = false;
			}
		}
	}

	private void syncExtraNoClickRegionState()
	{
		if (client.getGameState() != GameState.LOGGED_IN)
		{
			return;
		}

		int activeMapNoClick0 = getActiveMapNoClick0WidgetId();

		if (activeMapNoClick0 == MODERN_MAP_NOCLICK_0)
		{
			widgetTransformer.patchExtraNoClickRegion(MODERN_MAP_NOCLICK_0);
			widgetTransformer.restoreExtraNoClickRegion(CLASSIC_MAP_NOCLICK_0);
		}
		else if (activeMapNoClick0 == CLASSIC_MAP_NOCLICK_0)
		{
			widgetTransformer.patchExtraNoClickRegion(CLASSIC_MAP_NOCLICK_0);
			widgetTransformer.restoreExtraNoClickRegion(MODERN_MAP_NOCLICK_0);
		}
		else
		{
			widgetTransformer.restoreExtraNoClickRegion(MODERN_MAP_NOCLICK_0);
			widgetTransformer.restoreExtraNoClickRegion(CLASSIC_MAP_NOCLICK_0);
		}
	}

	private boolean shouldApplyNow()
	{
		switch (config.activationMode())
		{
			case HOLD_TO_CLICK_THROUGH:
				return hotkeyHeld;
			case HOLD_TO_RESTORE_CLICKS:
				return !hotkeyHeld;
			case TOGGLE_CLICK_THROUGH:
				return toggleActive;
			default:
				return false;
		}
	}

	private void applyConfiguredOrbChanges()
	{
		if (config.manageWorldMapOrb() && config.suppressOrbTooltips())
			widgetTransformer.hideWidget(WORLDMAP_TOOLTIP);
		widgetTransformer.beginDiscovery();
		try
		{
			for (OrbTarget orb : OrbTarget.values())
				if (orb.managed(config))
					for (Widget root : orbRegistry.roots(orb))
					{
						widgetTransformer.allowClickThroughTree(root);
						if (orb == OrbTarget.COMPASS) widgetTransformer.excludeTransparencyTree(root);
					}
		}
		finally { widgetTransformer.endDiscovery(); }
	}

	private void syncNoClickRegions()
	{
		int activeMapNoClick0 = getActiveMapNoClick0WidgetId();

		if (noClickRegionsSynced && noClickRegionsSyncedForMapNoClick0 == activeMapNoClick0)
		{
			return;
		}

		restoreAllNoClickRegions();
		noClickRegionsSyncedForMapNoClick0 = activeMapNoClick0;

		if (activeMapNoClick0 == NO_ACTIVE_MAP_NOCLICK_0)
		{
			noClickRegionsSynced = true;
			return;
		}

		if (activeMapNoClick0 == MODERN_MAP_NOCLICK_0)
		{
			widgetTransformer.updateNoClickRegions(
					MODERN_MAP_NOCLICK_1,
					MODERN_MAP_NOCLICK_2,
					MODERN_MAP_NOCLICK_3,
					MODERN_MAP_NOCLICK_4,
					MODERN_MAP_NOCLICK_5
			);
		}
		else
		{
			widgetTransformer.updateNoClickRegions(
					CLASSIC_MAP_NOCLICK_1,
					CLASSIC_MAP_NOCLICK_2,
					CLASSIC_MAP_NOCLICK_3,
					CLASSIC_MAP_NOCLICK_4,
					CLASSIC_MAP_NOCLICK_5
			);
		}

		widgetTransformer.patchExtraNoClickRegion(activeMapNoClick0);

		noClickRegionsSynced = true;
	}

	private void restoreAllNoClickRegions()
	{
		widgetTransformer.restoreNoClickRegions(
				MODERN_MAP_NOCLICK_0,
				MODERN_MAP_NOCLICK_1,
				MODERN_MAP_NOCLICK_2,
				MODERN_MAP_NOCLICK_3,
				MODERN_MAP_NOCLICK_4,
				MODERN_MAP_NOCLICK_5,
				CLASSIC_MAP_NOCLICK_0,
				CLASSIC_MAP_NOCLICK_1,
				CLASSIC_MAP_NOCLICK_2,
				CLASSIC_MAP_NOCLICK_3,
				CLASSIC_MAP_NOCLICK_4,
				CLASSIC_MAP_NOCLICK_5
		);
	}

	private int getActiveMapNoClick0WidgetId()
	{
		return selectActiveMapNoClick0(
				client.isResized(),
				isWidgetVisible(MODERN_MAP_NOCLICK_1),
				isWidgetVisible(CLASSIC_MAP_NOCLICK_1),
				client.getWidget(MODERN_MAP_NOCLICK_1) != null,
				client.getWidget(CLASSIC_MAP_NOCLICK_1) != null
		);
	}

	static int selectActiveMapNoClick0(
			boolean resized,
			boolean modernVisible,
			boolean classicVisible,
			boolean modernExists,
			boolean classicExists)
	{
		if (!resized)
		{
			return NO_ACTIVE_MAP_NOCLICK_0;
		}

		if (modernVisible)
		{
			return MODERN_MAP_NOCLICK_0;
		}

		if (classicVisible)
		{
			return CLASSIC_MAP_NOCLICK_0;
		}

		if (modernExists)
		{
			return MODERN_MAP_NOCLICK_0;
		}

		return classicExists ? CLASSIC_MAP_NOCLICK_0 : NO_ACTIVE_MAP_NOCLICK_0;
	}

	private boolean isWidgetVisible(int widgetId)
	{
		Widget widget = client.getWidget(widgetId);
		return widget != null && !isHiddenOrAncestorHidden(widget);
	}

	private boolean isHiddenOrAncestorHidden(Widget widget)
	{
		Widget current = widget;

		while (current != null)
		{
			if (current.isHidden())
			{
				return true;
			}

			current = current.getParent();
		}

		return false;
	}

	private void markNoClickRegionsDirty()
	{
		noClickRegionsSynced = false;
		noClickRegionsSyncedForMapNoClick0 = NO_ACTIVE_MAP_NOCLICK_0;
	}

	@Provides
	OrbClickthroughConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(OrbClickthroughConfig.class);
	}
}
