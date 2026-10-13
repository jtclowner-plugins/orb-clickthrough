package com.orbclickthrough;

import java.util.function.Consumer;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;

/** A snapshot of an orb action, independent of the client's reused menu entries. */
final class OrbMenuEntry
{
    private final String option;
    private final String target;
    private final MenuAction type;
    private final int identifier;
    private final int param0;
    private final int param1;
    private final int itemId;
    private final int worldViewId;
    private final Consumer<MenuEntry> callback;

    OrbMenuEntry(MenuEntry entry)
    {
        option = entry.getOption();
        target = entry.getTarget();
        type = entry.getType();
        identifier = entry.getIdentifier();
        param0 = entry.getParam0();
        param1 = entry.getParam1();
        itemId = entry.getItemId();
        worldViewId = entry.getWorldViewId();
        callback = entry.onClick();
    }

    void restore(MenuEntry entry)
    {
        entry.setOption(option)
            .setTarget(target)
            .setType(type)
            .setIdentifier(identifier)
            .setParam0(param0)
            .setParam1(param1)
            .setItemId(itemId)
            .setWorldViewId(worldViewId)
            .setForceLeftClick(false)
            .onClick(callback);
        entry.setDeprioritized(true);
    }
}
