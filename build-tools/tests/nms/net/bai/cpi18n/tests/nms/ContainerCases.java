package net.bai.cpi18n.tests.nms;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.bai.cpi18n.nms.NmsAccess;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.entity.player.EntityHuman;
import net.minecraft.world.inventory.Container;
import net.minecraft.world.inventory.ContainerPlayer;
import static net.bai.cpi18n.tests.nms.NmsRegressionTest.eq;

final class ContainerCases {
    static void run() {
        namedAndMutable();
        unknownLayouts();
        changesDuringRead();
        failingSize();
        legacy();
        classicSpigot();
    }

    private static void namedAndMutable() {
        Player p = new Player(null);
        unknown("player absent", null, 0);
        unknown("missing getHandle", new Object(), 0);
        unknown("getHandle initially null", p, 0);
        Handle h = new Handle(null);
        p.handle = h;
        unknown("containerMenu initially null", p, 0);
        Menu m = new Menu(0, 3);
        h.containerMenu = m;
        count("window zero is valid", 3, p, 0);
        rejects("slot zero", false, p, 0, 0);
        rejects("last slot", false, p, 0, 2);
        rejects("one past end", true, p, 0, 3);
        rejects("far past end", true, p, 0, Short.MAX_VALUE);
        for (int slot : new int[] { -1, -999, Short.MIN_VALUE, 32768 }) {
            rejects("sentinel or unrepresentable slot " + slot, false, p, 0, slot);
        }
        unknown("negative window id", p, -1);
        unknown("wrong window", p, 1);
        m.containerId = 7;
        unknown("window id changed", p, 0);
        count("new id observed", 3, p, 7);
        m.slots = null;
        unknown("null slots", p, 7);
        m.slots = new ArrayList<Slot>();
        unknown("empty slots are not evidence", p, 7);
        m.slots.add(null);
        count("empty -> nonempty on same list", 1, p, 7);
        m.slots.add(null);
        count("size change without replacing list", 2, p, 7);
        m.slots = slots(32768);
        count("all signed-short nonnegative slots fit", 32768, p, 7);
        rejects("32767 in largest menu", false, p, 7, 32767);
        m.slots = slots(32769);
        unknown("unrepresentable menu size", p, 7);
        h.containerMenu = new Menu(7, 6);
        count("replaced menu of same class and id", 6, p, 7);
        p.handle = new OldHandle(new Menu(8, 9));
        unknown("previous handle no longer active", p, 7);
        count("activeContainer alias on replacement handle", 9, p, 8);
        count("second player has independent current menu", 6, new Player(h), 7);
    }

    private static void unknownLayouts() {
        for (Object menu : new Object[] { new Object(), new OnlyOrder(), new ItemSlots(), new NonNmsC(),
                new UnknownShortNames(), new HiddenSlots(), new HiddenId(), new BothIdAliases(),
                new ForeignNamedSlots(), new net.minecraft.server.v1_10_R1.Container(),
                new net.minecraft.server.v1_11_R1.Container() }) {
            unknown(menu.getClass().getSimpleName(), player(menu), 5);
        }
        unknown("both active aliases present", new Player(new BothActiveAliases()), 5);
        unknown("unknown active field", new Player(new Object()), 5);
    }

    // Each size() callback changes exactly one observation, on the same thread. No sleeps or real races.
    private static void changesDuringRead() {
        Menu m = new Menu(5, 4);
        Handle h = new Handle(m);
        Player p = new Player(h);
        m.slots = duringSize(() -> m.containerId = 6);
        count("id changed during size", -1, p, 5);
        m.containerId = 5;
        m.slots = duringSize(() -> m.slots = slots(4));
        count("slots reference changed during size", -1, p, 5);
        m.slots = duringSize(() -> h.containerMenu = new Menu(5, 2));
        count("active menu changed during size (same id)", -1, p, 5);
        count("next click uses replacement menu", 2, p, 5);
        h.containerMenu = m;
        m.slots = duringSize(() -> p.handle = new Handle(new Menu(5, 3)));
        count("handle changed during size (same id)", -1, p, 5);
        count("next click uses replacement handle", 3, p, 5);
    }

    private static List<Slot> duringSize(final Runnable callback) {
        return new AbstractList<Slot>() {
            @Override public int size() { callback.run(); return 4; }
            @Override public Slot get(int index) { throw new AssertionError("must not inspect slot contents"); }
        };
    }

    private static void failingSize() {
        BrokenMenu m = new BrokenMenu();
        int[] calls = { 0 };
        m.slots = duringSize(() -> { calls[0]++; throw new IllegalStateException("size unsupported"); });
        Player p = player(m);
        count("throwing size fails open", -1, p, 5);
        eq("only one size read per lookup", 1, calls[0]);
        count("same menu class on another player is unaffected", 2, player(new BrokenMenu()), 5);
        m.slots = slots(7);
        count("same menu recovers after size failure", 7, p, 5);
    }

    private static void legacy() {
        net.minecraft.server.v1_8_R3.Container m = new LegacyMenu(5, 45);
        Player p = new Player(new OldHandle(m));
        count("legacy inherited NMS Container.c:List<Slot> (not b:List<ItemStack>)", 45, p, 5);
        rejects("last legacy slot", false, p, 5, 44);
        rejects("past last legacy slot", true, p, 5, 45);
        unknown("hidden slots must not fall through to valid c", player(new LegacyShadowChild()), 5);
        unknown("legacy c has item signature on correct owner", player(new net.minecraft.server.v1_9_R1.Container(5)), 5);
    }

    private static void classicSpigot() {
        EntityHuman h = new ClassicServerPlayer();
        Player p = new Player(h);
        unknown("classic null active menu, personal menu present", p, 0);
        h.zzCurrent = new Container(19, 54);
        count("classic signed i:NonNullList<Slot> / j:int", 54, p, 19);
        rejects("classic in bounds", false, p, 19, 53);
        rejects("classic past end", true, p, 19, 54);
        unknown("classic personal window must not match", p, 0);
        h.zzCurrent = new Container(20, 7);
        unknown("classic old window id", p, 19);
        count("classic changed window", 7, p, 20);
        h.zzCurrent = h.zzPersonal;
        count("classic personal menu only when actually active", 46, p, 0);
        unknown("shape outside EntityHuman is insufficient", new Player(new SimilarHandle()), 19);
        HiddenCurrent conflict = new HiddenCurrent();
        ((EntityHuman) conflict).zzCurrent = new Container(19, 54);
        unknown("classic mutable field hidden by subclass", new Player(conflict), 19);
    }

    private static void unknown(String label, Object p, int id) {
        count(label + ": count", -1, p, id);
        rejects(label + ": pass click", false, p, id, Short.MAX_VALUE);
    }
    private static void count(String label, int want, Object p, int id) {
        eq(label, want, NmsAccess.containerSlotCount(p, id));
    }
    private static void rejects(String label, boolean want, Object p, int id, int slot) {
        eq(label, want, NmsAccess.rejectsClick(p, id, slot));
    }
    private static List<Slot> slots(int size) { return Collections.nCopies(size, (Slot) null); }
    private static Player player(Object menu) { return new Player(new Handle(menu)); }

    private static final class Player {
        Object handle;
        Player(Object handle) { this.handle = handle; }
        public Object getHandle() { return handle; }
    }
    private static final class Handle {
        Object containerMenu;
        Handle(Object menu) { containerMenu = menu; }
    }
    private static final class OldHandle {
        Object activeContainer;
        OldHandle(Object menu) { activeContainer = menu; }
    }
    private static class Menu extends net.minecraft.world.inventory.AbstractContainerMenu {
        Menu(int id, int count) { containerId = id; slots = slots(count); }
    }
    private static final class BrokenMenu extends Menu { BrokenMenu() { super(5, 2); } }
    private static final class OnlyOrder { int windowId = 5; List<Slot> order = slots(1); }
    private static final class ItemStack { }
    private static final class ItemSlots { int windowId = 5; List<ItemStack> slots = Collections.singletonList(null); }
    private static final class NonNmsC { int windowId = 5; List<Slot> c = slots(1); }
    private static final class ForeignNamedSlots { int windowId = 5; List<Slot> slots = slots(1); }
    private static final class UnknownShortNames {
        public final List<net.minecraft.world.inventory.Slot> i = Collections.singletonList(null);
        public final int j = 5;
    }
    private static final class HiddenSlots extends Menu { List<Slot> slots = slots(4); HiddenSlots() { super(5, 2); } }
    private static final class HiddenId extends Menu { int containerId = 5; HiddenId() { super(5, 2); } }
    private static final class BothIdAliases extends Menu { int windowId = 5; BothIdAliases() { super(5, 2); } }
    private static final class BothActiveAliases { Object activeContainer = new Menu(5, 4), containerMenu = new Menu(5, 2); }

    private static class LegacyMenu extends net.minecraft.server.v1_8_R3.Container {
        LegacyMenu(int id, int count) { super(id, count); }
    }
    private static class LegacyShadow extends LegacyMenu {
        List<Slot> slots = slots(2);
        LegacyShadow() { super(5, 45); }
    }
    private static final class LegacyShadowChild extends LegacyShadow { List<Slot> slots = slots(3); }
    private static final class ClassicServerPlayer extends EntityHuman { }
    private static final class HiddenCurrent extends EntityHuman { public Container zzCurrent = new Container(19, 3); }
    private static final class SimilarHandle {
        public final ContainerPlayer personal = new ContainerPlayer();
        public Container current = new Container(19, 3);
    }
}
