package net.minecraft.world.entity.player;

import net.minecraft.world.inventory.Container;
import net.minecraft.world.inventory.ContainerPlayer;

/** Deliberately unrecognisable field names; the signature must distinguish these two menus. */
public class EntityHuman {
    public final ContainerPlayer zzPersonal = new ContainerPlayer();
    public Container zzCurrent;
}
