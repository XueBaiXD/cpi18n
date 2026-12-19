package net.minecraft.server.v1_9_R1;

import java.util.Collections;
import java.util.List;

/** Negative fixture: even on a versioned NMS Container, a List<ItemStack> c is not evidence. */
public final class Container {
    public int windowId;
    public List<ItemStack> c;

    public Container(int id) {
        windowId = id;
        c = Collections.nCopies(12, (ItemStack) null);
    }
}

final class ItemStack { }
