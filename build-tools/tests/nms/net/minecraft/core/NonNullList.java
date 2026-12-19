package net.minecraft.core;

import java.util.AbstractList;

/** Erased List-compatible class with retained generic signatures, not a server implementation. */
public final class NonNullList<E> extends AbstractList<E> {
    private final int count;
    public NonNullList(int count) { this.count = count; }
    @Override public int size() { return count; }
    @Override public E get(int index) { throw new AssertionError("no item lookup needed"); }
}
