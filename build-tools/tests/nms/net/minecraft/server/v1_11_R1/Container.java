package net.minecraft.server.v1_11_R1;

import java.util.Collections;
import java.util.List;

/** Negative fixture: an unrelated element with the same simple name as the server class. */
public class Container {
    public int windowId = 5;
    public List<Slot> slots = Collections.singletonList(new Slot());
    private static final class Slot {}
}
