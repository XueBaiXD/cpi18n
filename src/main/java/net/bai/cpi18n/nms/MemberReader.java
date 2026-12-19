package net.bai.cpi18n.nms;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** A named, read-only capability. A missing/inaccessible member is a cached result, too. */
final class MemberReader {
    static final MemberReader MISSING = new MemberReader(null, null);
    // Distinguish an absent alias from a present but ambiguous/unreadable alias. Never guess past the latter.
    static final MemberReader INVALID = new MemberReader(null, null);
    private static final int MAX_SUPERCLASSES = 32;
    private final Method method;
    private final Field field;

    private MemberReader(Method method, Field field) {
        this.method = method;
        this.field = field;
    }

    // getMethod also handles interfaces and selects the more specific covariant getHandle().
    static MemberReader method(Class<?> owner, String name, Class<?> resultType) {
        try {
            Method method = owner.getMethod(name);
            if (Modifier.isStatic(method.getModifiers()) || !matches(method.getReturnType(), resultType)) return MISSING;
            makeReadable(method, method.getDeclaringClass(), method.getModifiers());
            return new MemberReader(method, null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            return MISSING;
        }
    }

    /** Reject shadowed fields and multiple aliases instead of depending on declaration order. */
    static MemberReader field(Class<?> owner, Class<?> resultType, String... names) {
        try {
            Field found = null;
            int depth = 0;
            for (Class<?> type = owner; type != null && type != Object.class; type = type.getSuperclass()) {
                if (++depth > MAX_SUPERCLASSES) return INVALID;
                for (String name : names) {
                    Field candidate;
                    try {
                        candidate = type.getDeclaredField(name);
                    } catch (NoSuchFieldException absent) {
                        continue;
                    }
                    // A remapper can resolve two spellings to the same physical field.
                    if (candidate.equals(found)) continue;
                    if (found != null || Modifier.isStatic(candidate.getModifiers())
                            || !matches(candidate.getType(), resultType)) return INVALID;
                    found = candidate;
                }
            }
            if (found == null) return MISSING;
            makeReadable(found, found.getDeclaringClass(), found.getModifiers());
            return new MemberReader(null, found);
        } catch (RuntimeException | LinkageError absent) {
            return INVALID;
        }
    }

    private static boolean matches(Class<?> actual, Class<?> expected) {
        // Object means a handle/settings object, not void or a boxed primitive fabricated by reflection.
        return expected == Object.class ? !actual.isPrimitive() && !actual.isArray() : expected.isAssignableFrom(actual);
    }

    private static void makeReadable(AccessibleObject member, Class<?> owner, int modifiers) {
        // Old CraftPlayer#spigot() returns a non-public anonymous implementation.
        if (!Modifier.isPublic(owner.getModifiers()) || !Modifier.isPublic(modifiers)) member.setAccessible(true);
    }

    Field field() { return field; }

    Object read(Object owner) {
        if (owner == null || (field == null && method == null)) return null;
        try {
            return method == null ? field.get(owner) : method.invoke(owner);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof VirtualMachineError) throw (VirtualMachineError) cause;
            if (cause instanceof ThreadDeath) throw (ThreadDeath) cause;
            // The target threw, not the member lookup. The next instance/call may succeed.
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            // Fail only this read. Structural misses are already cached during discovery.
        }
        return null;
    }
}
