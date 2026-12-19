package net.minecraft.world.inventory;

import net.minecraft.core.NonNullList;

/** Classic Spigot i/j mapping. q is an item snapshot, never a slot count. */
public class Container {
    public final NonNullList<Slot> i;
    public final int j;
    public final NonNullList<ItemStack> q = new NonNullList<ItemStack>(1);
    public Container(int id, int count) {
        j = id;
        i = new NonNullList<Slot>(count);
    }
}

final class ItemStack { }
