package net.bai.cpi18n.tests.packet;

import cn.comicalpixel.cpi18n.translate.TextComponents;
import net.bai.cpi18n.packet.DisplayState;
import net.bai.cpi18n.packet.DisplayState.Kind;
import net.bai.cpi18n.packet.DisplayState.View;
import net.bai.cpi18n.packet.DisplayState.Work;
import net.bai.cpi18n.packet.WindowState;
import net.bai.cpi18n.packet.WindowState.Ticket;

import java.lang.reflect.Field;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Standalone sources only. No plugin instance, Bukkit, PacketEvents, scheduler or server. */
public final class PacketViewCases {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        components();
        replacements();
        entityLifetimes();
        batchAndReload();
        bounds();
        menus();
        System.out.println("PASS display originals, late completion, metadata lifetimes, batching, reload, window tokens");
    }

    private static void components() {
        String header = "{\"text\":\"Welcome\\nLobby\",\"color\":\"aqua\",\"clickEvent\":{\"action\":\"run_command\","
                + "\"value\":\"/go Lobby\"},\"hoverEvent\":{\"action\":\"show_item\",\"value\":\"Lobby\"}}";
        String footer = "{\"text\":\"\",\"extra\":[{\"text\":\"Lobby\",\"bold\":true},{\"translate\":\"key.jump\"}]}";
        View tab = View.tab(header, footer);
        String top = TextComponents.translateJson(tab.source, text -> "Lobby".equals(text) ? "大厅" : text);
        String bottom = TextComponents.translateJson(tab.footer, text -> "Lobby".equals(text) ? "大厅" : text);
        check(top.equals(header.replace("Welcome\\nLobby", "Welcome\\n大厅")), "changed command/hover or lost newline");
        check(bottom.equals(footer.replace("Lobby", "大厅")), "lost footer style or vanilla key");
        tab.sent(top, bottom);
        check(!tab.changed(top, bottom) && tab.changed(top, footer) && tab.changed(header, bottom), "pair comparison");
        check(tab.source.equals(header) && tab.footer.equals(footer), "translation replaced source");
        check("tab".equals(tab.kind.context) && "bossbar".equals(Kind.BAR.context), "wrong scope");
    }

    private static void replacements() {
        DisplayState state = new DisplayState();
        UUID id = new UUID(0, 7);
        View tab = View.tab("title", "footer"), bar = View.bar(id, "first");
        state.remember(tab);
        state.remember(bar);
        CompletableFuture<Void> shared = new CompletableFuture<>();
        check(state.watch(tab, shared) && !state.watch(bar, shared), "duplicate subscription");
        state.remember(View.tab("other", ""));
        check(state.complete(shared, true), "missing live bar");
        List<Work> batch = state.batch();
        check(batch.size() == 1 && batch.get(0).view == bar && !batch.get(0).prefetch, "stale tab or prefetch loop");
        state.removeBar(id);
        state.remember(View.bar(id, "first"));
        check(!state.current(batch.get(0)) && !state.finish(true), "reused UUID or stale callback");
        state.clearTab();
        state.removeBar(id);
        check(!state.refresh(), "resurrected cleared tab/bar");
        state.remember(tab);
        check(state.watch(tab, shared), "watch after completion");
        state.clearTab();
        check(!state.complete(shared, true), "cleared tab still watched");
    }

    private static void entityLifetimes() {
        DisplayState state = new DisplayState();
        View display = View.entity(Kind.DISPLAY_COMPONENT, 41, 23, "Hologram");
        state.remember(display);
        check(!state.refresh(), "unconfirmed TextDisplay");
        state.spawn(41, true);
        state.remember(display);
        state.remember(View.entity(Kind.OPTIONAL_JSON, 41, 2, "custom"));
        check(state.refresh(), "missing metadata");
        List<Work> batch = state.batch();
        check(batch.size() == 2, "name and display collided");
        state.clearField(41, 2);
        check(!state.current(batch.get(0)) && state.current(batch.get(1)), "optional clear removed wrong field");
        state.spawn(41, false);
        check(!state.isDisplay(41) && !state.current(batch.get(1)), "spawn reused display ID");
        state.finish(true);
        View legacy = View.entity(Kind.LEGACY, 41, 2, "§bWelcome");
        state.remember(legacy);
        CompletableFuture<Void> job = new CompletableFuture<>();
        state.watch(legacy, job);
        state.clearEntities();
        check(!state.complete(job, true) && !state.refresh(), "respawn replay");
    }

    private static void batchAndReload() {
        DisplayState state = new DisplayState();
        View tab = View.tab("original", "footer");
        tab.sent("sent", "footer");
        state.remember(tab);
        for (int i = 0; i < 21; i++) state.remember(View.entity(Kind.LEGACY, i, 2, "name"));
        CompletableFuture<Void> job = new CompletableFuture<>();
        state.watch(tab, job);
        DisplayState copy = state.snapshot(true, false, false);
        check(!copy.complete(job, true) && copy.batch().isEmpty(), "reload copied pending work");
        check(state.refresh(), "missing initial batch");
        List<Work> batch = state.batch();
        check(batch.size() == 20 && batch.get(0).prefetch, "unbounded batch");
        check(!state.refresh() && !state.current(batch.get(0)), "fast language switch");
        check(!state.complete(job, true), "previous language requested another refresh");
        check(state.finish(true) && state.batch().size() == 20, "coalesced refresh lost");
        check(state.finish(true) && state.batch().size() == 2 && !state.finish(true), "batch tail");
        tab.sent("later", "later");
        check(copy.refresh(), "reload lost tab");
        batch = copy.batch();
        check(batch.size() == 1 && !batch.get(0).view.changed("sent", "footer")
                && batch.get(0).view.changed("original", "footer"), "reload alias or lost untranslated fallback");
    }

    private static void bounds() {
        DisplayState state = new DisplayState();
        for (int i = 0; i < 1300; i++) {
            state.remember(View.bar(new UUID(0, i), "bar"));
            state.spawn(i, true);
            state.remember(View.entity(Kind.DISPLAY_JSON, i, 22, "text"));
            state.remember(View.entity(Kind.LEGACY, i, 2, "name"));
        }
        check(!state.isDisplay(0) && state.isDisplay(1299), "spawn limit");
        int count = 0;
        check(state.refresh(), "empty bounded state");
        do { count += state.batch().size(); } while (state.finish(true));
        check(count == 32 + 512 + 1024, "unbounded state " + count);
        View tab = View.tab("A", "B");
        state.remember(tab);
        for (int i = 0; i < 129; i++) check(state.watch(tab, new CompletableFuture<>()) == (i < 128), "job cap");
        state.remember(View.tab(new String(new char[32769]), "B"));
        check(!state.snapshot(true, false, false).refresh(), "oversize retained stale tab");
    }

    private static boolean closed(Ticket ticket) throws Exception {
        Field closed = ticket.token.getClass().getDeclaredField("closed");
        closed.setAccessible(true);
        return closed.getBoolean(ticket.token);
    }

    private static void menus() throws Exception {
        WindowState window = new WindowState();
        check(window.items(4, "en") == null && window.items(0, "en") == null, "item packet established a window");
        Ticket first = window.reset(4, "en");
        check(first == window.items(4, "en") && !closed(first), "title and items must share a token");
        CompletableFuture<Void> a = new CompletableFuture<>(), b = new CompletableFuture<>();
        check(window.watch(first, a) && window.watch(first, b), "failed subscription");
        Ticket next = window.reset(4, "en");
        check(closed(first) && !closed(next) && !window.watch(next, b), "reopened same ID or duplicated job");
        check(window.complete(a, true) == null && window.complete(b, true) == next, "stale completion");
        Ticket switched = window.refresh("zh");
        check(closed(next) && !window.begin(next, true), "delayed update after locale switch");
        check(window.begin(switched, true) && window.refreshing(switched), "refresh recursion guard");
        window.end(switched);
        window.reset(0);
        check(closed(switched) && !window.current(switched) && window.items(4, "zh") == null, "stale after close");
        Ticket last = window.reset(4, "en");
        window.close();
        check(closed(last) && !window.current(last) && !window.begin(last, true), "disconnect or shutdown");
    }
}
