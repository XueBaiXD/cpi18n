package net.minecraft.server.v1_8_R3;

import java.util.Collections;
import java.util.List;

/** Only the reflective shape matters: the item snapshot b is NOT the protocol slot list c. */
public class Container {
    public int windowId;
    public List<ItemStack> b;
    public List<Slot> c;

    public Container(int id, int count) {
        windowId = id;
        b = Collections.nCopies(1, (ItemStack) null);
        c = Collections.nCopies(count, (Slot) null);
    }
}

final class ItemStack { }
