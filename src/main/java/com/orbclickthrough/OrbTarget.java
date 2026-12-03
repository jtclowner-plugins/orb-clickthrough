package com.orbclickthrough;

import net.runelite.api.gameval.InterfaceID;

/** Stable game widget ownership, independent of the plugin drawing an orb. */
enum OrbTarget
{
    HEALTH("health", InterfaceID.Orbs.ORB_HEALTH, InterfaceID.Orbs.HEALTH_BACKING, InterfaceID.Orbs.HEALTHBUTTON),
    PRAYER("prayer", InterfaceID.Orbs.ORB_PRAYER, InterfaceID.Orbs.PRAYER_BACKING, InterfaceID.Orbs.PRAYERBUTTON),
    RUN("run", InterfaceID.Orbs.ORB_RUNENERGY, InterfaceID.Orbs.RUNENERGY_BACKING, InterfaceID.Orbs.RUNBUTTON),
    SPECIAL("special", InterfaceID.Orbs.ORB_SPECENERGY, InterfaceID.Orbs.SPECENERGY_BACKING, InterfaceID.Orbs.SPECBUTTON),
    WORLD_MAP("worldMap", InterfaceID.Orbs.ORB_WORLDMAP, InterfaceID.Orbs.WORLDMAP_BACKING, InterfaceID.Orbs.WORLDMAP,
        InterfaceID.OrbsNomap.ORB_WORLDMAP, InterfaceID.OrbsNomap.WORLDMAP_BACKING, InterfaceID.OrbsNomap.WORLDMAP,
        InterfaceID.OrbsOsm.ORB_WORLDMAP, InterfaceID.OrbsOsm.WORLDMAP_BACKING, InterfaceID.OrbsOsm.WORLDMAP,
        InterfaceID.OrbsOsmNomap.ORB_WORLDMAP, InterfaceID.OrbsOsmNomap.WORLDMAP_BACKING, InterfaceID.OrbsOsmNomap.WORLDMAP),
    XP("xp", InterfaceID.Orbs.XP_DROPS),
    ACTIVITY("activity", InterfaceID.Orbs.ORB_CONTENTRECOM, InterfaceID.Orbs.CR_BACKING, InterfaceID.Orbs.CR_BUTTON,
        InterfaceID.Orbs.CR_INDICATOR, InterfaceID.Orbs.CR_ICON),
    WIKI("wiki", InterfaceID.Orbs.WIKI, InterfaceID.Orbs.WIKI_ICON),
    STORE("store", InterfaceID.Orbs.ORB_STORE, InterfaceID.Orbs.STORE_BACKING, InterfaceID.Orbs.STORE_BUTTON),
    COMPASS("compass", InterfaceID.ToplevelPreEoc.COMPASSCLICK, InterfaceID.ToplevelOsrsStretch.COMPASSCLICK,
        InterfaceID.Toplevel.COMPASSCLICK, InterfaceID.ToplevelPreEoc.MAP_MINIMAP_GRAPHIC6,
        InterfaceID.ToplevelOsrsStretch.MAP_MINIMAP_GRAPHIC6, InterfaceID.Toplevel.MAPCONTAINER_GRAPHIC5,
        InterfaceID.Toplevel.MAPCONTAINER_GRAPHIC3),
    LOGOUT("logout", InterfaceID.ToplevelPreEoc.STONE10, InterfaceID.ToplevelPreEoc.ICON10);

    private static final OrbTarget[] ALL = values();

    final String key;
    final int[] widgets;

    OrbTarget(String key, int... widgets)
    {
        this.key = key;
        this.widgets = widgets;
    }

    static OrbTarget named(String name)
    {
        for (OrbTarget orb : ALL) if (orb.key.equals(name)) return orb;
        return null;
    }

    static OrbTarget owning(int widgetId)
    {
        for (OrbTarget orb : ALL)
            for (int id : orb.widgets) if (id == widgetId) return orb;
        return null;
    }

    boolean managed(OrbClickthroughConfig config)
    {
        switch (this)
        {
            case HEALTH: return config.manageHealthOrb();
            case PRAYER: return config.managePrayerOrb();
            case RUN: return config.manageRunOrb();
            case SPECIAL: return config.manageSpecialAttackOrb();
            case WORLD_MAP: return config.manageWorldMapOrb();
            case XP: return config.manageXpOrb();
            case ACTIVITY: return config.manageActivityOrb();
            case WIKI: return config.manageWikiOrb();
            case STORE: return config.manageStoreOrb();
            case COMPASS: return config.manageCompassOrb();
            case LOGOUT: return config.manageLogoutOrb();
            default: return false;
        }
    }
}
