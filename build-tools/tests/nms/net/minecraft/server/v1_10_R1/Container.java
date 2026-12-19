package net.minecraft.server.v1_10_R1;

import java.util.Collections;
import java.util.List;

/** Negative fixture: a stripped field signature can't establish the slot type. */
public class Container {
    public int windowId = 5;
    @SuppressWarnings("rawtypes")
    public List slots = Collections.singletonList("not a slot");
}
