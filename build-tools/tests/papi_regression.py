"""Offline integration check: python build-tools/tests/papi_regression.py <final-plugin.jar>

Use a JDK 21 JAVA_HOME (or --jdk). --runtime may point to a separate Java 8/17/21
home. Dependencies are read only from the existing local Maven repository. No
Maven, downloads, server implementation, plugin onEnable(), or network calls.
The real PAPI 2.11.6 registry, events and expansion callbacks run against a
minimal Bukkit event dispatcher and the final jar's real LanguageManager.
"""
import argparse
import os
from pathlib import Path
import subprocess
import tempfile


SOURCE = r'''
import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.lang.*;
import net.bai.cpi18n.papi.PlaceholderHook;
import me.clip.placeholderapi.PlaceholderAPIPlugin;
import me.clip.placeholderapi.configuration.PlaceholderAPIConfig;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import me.clip.placeholderapi.expansion.manager.LocalExpansionManager;
import me.clip.placeholderapi.events.*;
import java.io.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.*;
import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.server.*;
import org.bukkit.plugin.*;
import org.bukkit.plugin.java.JavaPlugin;

// A separate JVM with the PAPI jar physically absent, not a mock of Class.forName.
class AbsentPapi {
    public static void main(String[] args) throws Exception {
        try { Class.forName("me.clip.placeholderapi.expansion.PlaceholderExpansion"); throw new AssertionError("PAPI on absent classpath"); }
        catch (ClassNotFoundException expected) { }
        for (Class<?> type : new Class<?>[]{Cpi18n.class, PlaceholderHook.class}) {
            type.getDeclaredConstructors(); type.getDeclaredFields(); type.getDeclaredMethods();
        }
        System.out.println("PASS: reflected core/optional facade without PAPI");
    }
}

public class PapiChecks {
    static final Logger log = Logger.getAnonymousLogger();
    static final List<LogRecord> hostLogs = new ArrayList<>();
    static final List<Listener> listeners = new ArrayList<>();
    static final UUID id = UUID.randomUUID();
    static final BlockingQueue<Runnable> ticks = new LinkedBlockingQueue<>();
    static boolean onFixtureMainThread = true;
    static Plugin provider;
    static boolean veto, online = true;
    static RuntimeException registrationError;
    static int attempts;

    static void check(boolean ok, String label) { if (!ok) throw new AssertionError(label); }
    static void equal(Object a, Object b) { check(Objects.equals(a,b), "expected " + a + "; got " + b); }
    interface Answer { Object call(String name, Object[] args) throws Exception; }
    static <T> T proxy(Class<T> type, Answer answer) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p,m,a) -> {
            switch(m.getName()) {
                case "toString": return type.getSimpleName() + " fixture";
                case "hashCode": return System.identityHashCode(p);
                case "equals": return p == a[0];
                default: return answer.call(m.getName(), a);
            }
        }));
    }
    static void fire(Event e) throws Exception {
        if (e instanceof ExpansionRegisterEvent) {
            attempts++;
            if (registrationError != null) throw registrationError;
            ((ExpansionRegisterEvent)e).setCancelled(veto);
        }
        // Invoke real @EventHandler callbacks; retain closed fixture listeners deliberately
        // so stale/late callbacks are tested even after HandlerList.unregisterAll().
        for (Listener l : new ArrayList<>(listeners)) for (Method m : l.getClass().getDeclaredMethods()) {
            if (m.isAnnotationPresent(EventHandler.class) && m.getParameterTypes()[0].isInstance(e)) m.invoke(l, e);
        }
    }
    // Set up only JavaPlugin's descriptor/logger/context; never call a plugin lifecycle
    // method (PAPI's own onEnable starts metrics/update checks). No test API is shipped.
    static void set(Class<?> owner, Object o, String field, Object value) throws Exception {
        Field f = owner.getDeclaredField(field); f.setAccessible(true); f.set(o,value);
    }
    static <T extends JavaPlugin> T plugin(Class<T> cls, String name, File dir, Server server) throws Exception {
        Class<?> unsafe = Class.forName("sun.misc.Unsafe");
        Field f = unsafe.getDeclaredField("theUnsafe"); f.setAccessible(true);
        T p = cls.cast(unsafe.getMethod("allocateInstance",Class.class).invoke(f.get(null),cls));
        set(JavaPlugin.class,p,"server",server);
        set(JavaPlugin.class,p,"description",new PluginDescriptionFile(name,"1",cls.getName()));
        set(JavaPlugin.class,p,"dataFolder",dir);
        set(JavaPlugin.class,p,"logger",new PluginLogger(p));
        set(JavaPlugin.class,p,"isEnabled",true);
        YamlConfiguration cfg = new YamlConfiguration(); cfg.set("cloud_enabled",false);
        set(JavaPlugin.class,p,"newConfig",cfg);
        return p;
    }
    static boolean logged(String fragment) {
        for (LogRecord r : hostLogs) if (r.getMessage().contains(fragment)) return true;
        return false;
    }
    static void loaded() throws Exception { fire(new ExpansionsLoadedEvent(Collections.emptyList())); }
    static void deferredScan(LocalExpansionManager manager) throws Exception {
        org.bukkit.command.CommandSender console = proxy(org.bukkit.command.CommandSender.class, (m,a) -> {
            if (m.equals("sendMessage")) return null; throw new AssertionError("Unexpected sender call: " + m);
        });
        // Scan the empty fixture expansions directory. PAPI's real completion must enqueue
        // onto Bukkit's main thread rather than relying on an arbitrary sleep/tick delay.
        onFixtureMainThread = false;
        try { manager.load(console); } finally { onFixtureMainThread = true; }
        Runnable completion = ticks.poll(5,TimeUnit.SECONDS);
        check(completion != null,"PAPI disk scan did not schedule completion");
        completion.run();
    }
    public static void main(String[] args) throws Exception {
        PluginManager pm = proxy(PluginManager.class,(m,a) -> {
            switch (m) {
                case "registerEvents": listeners.add((Listener)a[0]); return null;
                case "getPlugin": return "PlaceholderAPI".equals(a[0]) ? provider : null;
                case "callEvent": fire((Event)a[0]); return null;
                default: throw new AssertionError("Unexpected plugin manager call: " + m);
            }
        });
        Server server = proxy(Server.class,(m,a) -> {
            switch (m) {
                case "getPluginManager": return pm;
                case "getLogger": return log;
                case "getName": case "getVersion": case "getBukkitVersion": return "1.8.8-R0.1-SNAPSHOT";
                default: throw new AssertionError("Unexpected Bukkit call: " + m);
            }
        });
        log.setUseParentHandlers(false);
        Bukkit.setServer(server);
        File dir = new File(args[0]);
        Cpi18n host = plugin(Cpi18n.class,"cpi18n",dir,server);
        host.getLogger().addHandler(new Handler() {
            public void publish(LogRecord r){ hostLogs.add(r); }
            public void flush(){} public void close(){}
        });
        LanguageManager lang = new LanguageManager(host);
        host.getConfig().set("languages",Arrays.asList("en_us","zh_cn"));
        java.nio.file.Path packs = java.nio.file.Files.createDirectory(dir.toPath().resolve("lang"));
        java.nio.file.Files.write(packs.resolve("en_us.yml"),"display-name: English\n".getBytes("UTF-8"));
        java.nio.file.Files.write(packs.resolve("zh_cn.yml"),"display-name: 中文\n".getBytes("UTF-8"));
        lang.load();
        // Inject the manager by its public type to avoid depending on private field names.
        for (Field f : Cpi18n.class.getDeclaredFields()) if (f.getType() == LanguageManager.class) {
            f.setAccessible(true); f.set(host,lang);
        }
        check(host.getLanguageManager() == lang,"fixture manager injection");
        PlaceholderAPIPlugin papi = plugin(PlaceholderAPIPlugin.class,"PlaceholderAPI",dir,server);
        LocalExpansionManager manager = new LocalExpansionManager(papi);
        set(PlaceholderAPIPlugin.class,papi,"localExpansionManager",manager);
        set(PlaceholderAPIPlugin.class,papi,"config",new PlaceholderAPIConfig(papi));
        set(PlaceholderAPIPlugin.class,null,"instance",papi); // equivalent to PAPI.onLoad's assignment
        PlaceholderHook hook = new PlaceholderHook(host);
        hook.start(); check(!hook.isRegistered() && attempts == 0,"PAPI absent");
        provider = papi; set(JavaPlugin.class,papi,"isEnabled",false);
        hook.start(); check(!hook.isRegistered() && attempts == 0,"installed but disabled");
        set(JavaPlugin.class,papi,"isEnabled",true);
        veto = true; fire(new PluginEnableEvent(papi));
        check(attempts == 1 && !hook.isRegistered() && manager.getExpansion("cpi18n") == null,"register false");
        check(logged("false") && !logged("变量已注册"),"false cannot log success");
        veto = false; registrationError = new IllegalStateException("event-cause"); loaded();
        boolean causeKept = false; for (LogRecord r : hostLogs) causeKept |= r.getThrown() == registrationError;
        check(causeKept && !hook.isRegistered(),"registration exception lost"); registrationError = null;
        // A late exception in PAPI's success logger comes AFTER Map.put. Roll back only our slot.
        Handler lateFailure = new Handler() {
            public void publish(LogRecord r){ throw new IllegalStateException("after-manager-put"); }
            public void flush(){} public void close(){}
        };
        papi.getLogger().addHandler(lateFailure); loaded(); papi.getLogger().removeHandler(lateFailure);
        check(!hook.isRegistered() && manager.getExpansion("cpi18n") == null,"failed register left a partial owner");
        loaded(); PlaceholderExpansion ours = manager.getExpansion("cpi18n");
        check(hook.isRegistered() && ours != null && ours.persist(),"deferred reconcile / persist");
        int before = attempts; hook.start(); fire(new PluginEnableEvent(papi)); manager.kill(); loaded();
        check(attempts == before && manager.getExpansion("cpi18n") == ours,"repeat enable / PAPI reload churned");
        Player player = proxy(Player.class,(m,a) -> {
            if (m.equals("getUniqueId")) return id;
            if (m.equals("isOnline")) return online;
            throw new AssertionError("Query touched player via " + m);
        });
        String pattern = "%cpi18n_language_code% / %cpi18n_locale% / %cpi18n_language_name%";
        equal("zh_cn / zh_cn / 中文", me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(player, pattern));
        equal("zh_cn",ours.onRequest(player,"locale")); lang.applyLoadedLocale(id,"en-US");
        equal("en_us / en_us / English", me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(player, pattern));
        equal("en_us",ours.onRequest(player,"language_code")); equal("en_us",ours.onPlaceholderRequest(player,"LOCALE"));
        equal("English",ours.onRequest(player,"LANGUAGE_NAME")); lang.applyLoadedLocale(id,"zh_cn");
        equal("中文",ours.onRequest(player,"language_name")); equal(null,ours.onRequest(player,"unknown"));
        online = false; lang.forget(id);
        equal("",ours.onPlaceholderRequest(player,"locale")); equal("",ours.onRequest(null,"language_name"));
        OfflinePlayer offline = proxy(OfflinePlayer.class,(m,a) -> {
            if (m.equals("isOnline")) return false; throw new AssertionError("Offline lookup called " + m);
        });
        equal("",ours.onRequest(offline,"language_code")); equal(null,ours.onRequest(offline,"unknown"));
        // Real PAPI equals() calls equal metadata a match; unregister(instance) removes by KEY.
        PlaceholderExpansion foreign = new PlaceholderExpansion() {
            public String getIdentifier(){return ours.getIdentifier();} public String getVersion(){return ours.getVersion();}
            public String getAuthor(){return ours.getAuthor();}
        };
        check(foreign != ours && foreign.equals(ours) && manager.register(foreign),"install foreign control");
        before = attempts; check(!hook.isRegistered(),"foreign same metadata reported owned");
        loaded(); hook.close(); hook.close(); loaded();
        check(manager.getExpansion("cpi18n") == foreign && before == attempts,"displaced foreign owner");
        hook = new PlaceholderHook(host); hook.start();
        check(!hook.isRegistered() && manager.getExpansion("cpi18n") == foreign && before == attempts,"stole pre-existing ID");
        manager.unregister(foreign); loaded(); check(hook.isRegistered(),"reattach after slot freed");
        fire(new PluginDisableEvent(papi)); loaded(); check(manager.getExpansion("cpi18n") == null,"late event after disable");
        fire(new PluginEnableEvent(papi)); check(hook.isRegistered(),"PAPI reenabled");
        hook.close(); loaded(); check(manager.getExpansion("cpi18n") == null,"host shutdown / stale callback");
        hook = new PlaceholderHook(host); hook.start(); check(hook.isRegistered(),"host reenabled with PAPI already enabled");
        hook.close(); check(manager.getExpansion("cpi18n") == null,"host teardown");
        System.out.println("PASS: PAPI 2.11.6 lifecycle, deferred completion, registration outcomes, identity, and placeholders");
    }
}
'''


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('artifact', type=Path)
    parser.add_argument('--jdk', type=Path, default=os.environ.get('JAVA_HOME'))
    parser.add_argument('--runtime', type=Path)
    parser.add_argument('--papi', type=Path, help='Optional local PAPI jar to check instead of the 2.11.6 baseline')
    parser.add_argument('--repository', type=Path, default=Path.home() / '.m2' / 'repository')
    args = parser.parse_args()
    if not args.jdk:
        parser.error('set JAVA_HOME to JDK 21, or pass --jdk')
    jar = args.artifact.resolve(strict=True)
    if not jar.is_file() or jar.suffix != '.jar':
        parser.error('pass an existing plugin JAR, not a classes directory')

    def dep(group, name, version):
        return (args.repository / group.replace('.', '/') / name / version / (name + '-' + version + '.jar')).resolve(strict=True)

    base = [jar, dep('org.spigotmc', 'spigot-api', '1.8.8-R0.1-SNAPSHOT'),
            dep('org.yaml', 'snakeyaml', '1.15'), dep('com.google.guava', 'guava', '17.0'),
            dep('commons-lang', 'commons-lang', '2.6'), dep('org.avaje', 'ebean', '2.8.1')]
    papi = args.papi.resolve(strict=True) if args.papi else dep('me.clip', 'placeholderapi', '2.11.6')
    print('PAPI jar:', papi, flush=True)
    javac = args.jdk / 'bin' / 'javac'
    java = (args.runtime or args.jdk) / 'bin' / 'java'
    cp = lambda paths: os.pathsep.join(map(str, paths))
    env = {k: v for k, v in os.environ.items() if k not in
           ('CLASSPATH', 'JDK_JAVA_OPTIONS', 'JDK_JAVAC_OPTIONS', '_JAVA_OPTIONS', 'JAVA_TOOL_OPTIONS')}
    with tempfile.TemporaryDirectory(prefix='cpi18n-papi-') as folder:
        scratch = Path(folder).resolve()
        source = scratch / 'PapiChecks.java'
        source.write_text(SOURCE, encoding='utf-8')
        def run(*cmd):
            subprocess.run([str(x) for x in cmd], cwd=scratch, env=env, timeout=45, check=True)
        run(javac, '--release', '8', '-proc:none', '-encoding', 'UTF-8', '-classpath', cp(base + [papi]), '-d', scratch, source)
        run(java, '-Xverify:all', '-cp', cp([scratch] + base), 'AbsentPapi')
        run(java, '-Xverify:all', '-cp', cp([scratch] + base + [papi]), 'PapiChecks', scratch)
    print('PASS:', jar)


if __name__ == '__main__':
    main()
