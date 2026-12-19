"""Offline GUI ABI regression. Requires Python 3 + JDK 11+ (JAVA_HOME) and the build's
Spigot 1.8.8 API jar in ~/.m2, or pass its path as the sole argument. No Maven/server.
With --jar PATH, inspect and run only the GUI classfiles in that release artifact instead
(no API jar needed). Both modes run the same bytecode against deliberately incompatible
API surfaces, without a server implementation or PE/PAPI.
"""
import argparse
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
SRC = HERE.parents[1] / 'src/main/java'
SOURCES = [SRC / s for s in ('cn/comicalpixel/cpi18n/gui/LanguageGui.java',
    'net/bai/cpi18n/gui/LanguagePaginationGui.java', 'net/bai/cpi18n/compat/GuiCompat.java')]
JDK = Path(os.environ['JAVA_HOME']) / 'bin' if 'JAVA_HOME' in os.environ else None
DEFAULT_API = Path.home() / '.m2/repository/org/spigotmc/spigot-api/1.8.8-R0.1-SNAPSHOT/spigot-api-1.8.8-R0.1-SNAPSHOT.jar'


def tool(name, *args, capture=False):
    exe = str(JDK / name) if JDK else name
    return subprocess.run([exe, *map(str, args)], check=True, stdout=subprocess.PIPE if capture else None).stdout


def compile_to(out, files, cp=()):
    out.mkdir(exist_ok=True)
    tool('javac', '--release', '8', '-Xlint:-options', '-encoding', 'UTF-8', '-proc:none', '-d', out,
         *(['-cp', os.pathsep.join(map(str, cp))] if cp else []), *files)


def write_sources(root, sources):
    files = []
    for name, body in sources.items():
        package, _, simple = name.rpartition('.')
        file = root.joinpath(*package.split('.'), simple + '.java')
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text('package ' + package + ';\n' + body, encoding='utf-8')
        files.append(file)
    return files


# Only the contracts exercised by the GUI. Deliberately no implementation jar on the classpath.
def api_surface(flat, modern):
    material = 'GRAY_STAINED_GLASS_PANE' if flat else 'STAINED_GLASS_PANE'
    return {
        'org.bukkit.Bukkit': '''import org.bukkit.inventory.*; public class Bukkit {
            public static String getBukkitVersion(){return System.getProperty("gui.version");}
            public static Inventory createInventory(InventoryHolder h, int n, String t){return new test.Chest(h,n,t);}
        }''',
        'org.bukkit.Material': 'public enum Material { AIR,BOOK,ENCHANTED_BOOK,PAPER,MAP,ARROW,'+material+''';
            public static Material getMaterial(String n){try{return valueOf(n);}catch(IllegalArgumentException e){return null;}} }''',
        'org.bukkit.Sound': 'public interface Sound {}' if modern else 'public enum Sound { CLICK, NOTE_PLING }',
        'org.bukkit.ChatColor': "public class ChatColor {public static String translateAlternateColorCodes(char c,String s){return s.replace(c,'§');}}",
        'org.bukkit.Location': 'public class Location {}',
        'org.bukkit.Server': '''public interface Server {org.bukkit.plugin.PluginManager getPluginManager(); org.bukkit.scheduler.BukkitScheduler getScheduler();}''',
        'org.bukkit.plugin.Plugin': '''public interface Plugin {org.bukkit.Server getServer(); org.bukkit.configuration.file.FileConfiguration getConfig();}''',
        'org.bukkit.plugin.PluginManager': '''public interface PluginManager {void registerEvents(org.bukkit.event.Listener listener,Plugin plugin);}''',
        'org.bukkit.scheduler.BukkitScheduler': '''public interface BukkitScheduler {BukkitTask runTask(org.bukkit.plugin.Plugin p,Runnable task);}''',
        'org.bukkit.scheduler.BukkitTask': 'public interface BukkitTask {}',
        'org.bukkit.configuration.file.FileConfiguration': '''public class FileConfiguration {public Integer rows; public boolean filler;
            public int getInt(String k,int d){return rows==null?d:rows;} public boolean getBoolean(String k,boolean d){return filler;}}''',
        'org.bukkit.entity.HumanEntity': 'public interface HumanEntity {}',
        'org.bukkit.entity.Player': '''import org.bukkit.inventory.*; public interface Player extends HumanEntity {boolean isOnline(); java.util.UUID getUniqueId();
            org.bukkit.Location getLocation(); InventoryView openInventory(Inventory i); void playSound(org.bukkit.Location l,String key,float volume,float pitch);}''',
        'org.bukkit.event.EventHandler': 'public @interface EventHandler {}',
        'org.bukkit.event.Listener': 'public interface Listener {}',
        'org.bukkit.event.inventory.InventoryEvent': '''import org.bukkit.inventory.*; public class InventoryEvent {
            Inventory top; public InventoryEvent(Inventory top){this.top=top;} public Inventory getInventory(){return top;}
            public InventoryView getView(){throw new AssertionError("plugin used InventoryView");} }''',
        'org.bukkit.event.inventory.InventoryInteractEvent': '''public class InventoryInteractEvent extends InventoryEvent {public boolean cancelled;
            InventoryInteractEvent(org.bukkit.inventory.Inventory top){super(top);} public void setCancelled(boolean b){cancelled=b;}}''',
        'org.bukkit.event.inventory.InventoryClickEvent': '''import org.bukkit.entity.*; public class InventoryClickEvent extends InventoryInteractEvent {
            HumanEntity who; int raw; public InventoryClickEvent(org.bukkit.inventory.Inventory top,HumanEntity h,int slot){super(top);who=h;raw=slot;}
            public HumanEntity getWhoClicked(){return who;} public int getRawSlot(){return raw;}}''',
        'org.bukkit.event.inventory.InventoryDragEvent': '''public class InventoryDragEvent extends InventoryInteractEvent {
            public InventoryDragEvent(org.bukkit.inventory.Inventory top){super(top);}}''',
        'org.bukkit.inventory.InventoryView': ('public interface InventoryView {Inventory getTopInventory();}' if modern else
            'public abstract class InventoryView {public abstract Inventory getTopInventory();}'),
        'org.bukkit.inventory.Inventory': '''public interface Inventory {int getSize(); InventoryHolder getHolder(); void setItem(int slot,ItemStack i);
            void clear(); java.util.List<org.bukkit.entity.HumanEntity> getViewers();}''',
        'org.bukkit.inventory.InventoryHolder': 'public interface InventoryHolder {Inventory getInventory();}',
        'org.bukkit.inventory.meta.ItemMeta': '''public interface ItemMeta {void setDisplayName(String s); void setLore(java.util.List<String> lore);}''',
        'org.bukkit.inventory.ItemStack': '''import org.bukkit.Material; import org.bukkit.inventory.meta.ItemMeta; public class ItemStack {
            public Material material; public short data; public String name; public java.util.List<String> lore;
            private final ItemMeta meta=new ItemMeta(){public void setDisplayName(String s){name=s;} public void setLore(java.util.List<String> l){lore=l;}};
            public ItemStack(Material m){material=m;} public ItemMeta getItemMeta(){return meta;} public boolean setItemMeta(ItemMeta m){return true;}'''
            + ('' if flat else 'public ItemStack(Material m,int amount,short data){this(m);this.data=data;}') + '}',
        'test.Chest': '''import java.util.*; import org.bukkit.entity.HumanEntity; import org.bukkit.inventory.*;
            public class Chest implements Inventory {public final InventoryHolder holder; public final String title; public final ItemStack[] items;
            public List<HumanEntity> viewers=new ArrayList<>(); public Chest(InventoryHolder h,int n,String t){holder=h;title=t;items=new ItemStack[n];}
            public InventoryHolder getHolder(){return holder;} public int getSize(){return items.length;} public void clear(){Arrays.fill(items,null);}
            public void setItem(int s,ItemStack i){items[s]=i;} public List<HumanEntity> getViewers(){return viewers;}}'''
    }


CORE = {
    'cn.comicalpixel.cpi18n.Cpi18n': '''import org.bukkit.*; import cn.comicalpixel.cpi18n.lang.*; import net.bai.cpi18n.FeatureManager;
        public class Cpi18n implements org.bukkit.plugin.Plugin {public Server server; private final LanguageManager lm=new LanguageManager();
        private final FeatureManager fm=new FeatureManager(); private final org.bukkit.configuration.file.FileConfiguration config=new org.bukkit.configuration.file.FileConfiguration();
        public Server getServer(){return server;} public org.bukkit.configuration.file.FileConfiguration getConfig(){return config;}
        public FeatureManager getFeatureManager(){return fm;} public LanguageManager getLanguageManager(){return lm;}
        public cn.comicalpixel.cpi18n.translate.TranslationService getTranslationService(){return null;}}''',
    'net.bai.cpi18n.FeatureManager': '''public class FeatureManager {public boolean locked; public boolean isLanguageLocked(java.util.UUID u){return locked;}}''',
    'cn.comicalpixel.cpi18n.translate.TranslationService': '''public class TranslationService {public void exemptLegacy(java.util.UUID id,String s){}}''',
    'cn.comicalpixel.cpi18n.lang.LanguageManager': '''import java.util.*; import org.bukkit.entity.Player; public class LanguageManager {
        public List<LocaleDefinition> data=new ArrayList<>(); public String selected="L0",title="Language Selection"; public int sets,sends;
        public Collection<LocaleDefinition> getLocales(){return data;} public String getPlayerLocale(UUID id){return selected;}
        public String message(String locale,String key){return "gui.title".equals(key)?title:key;}
        public String message(String locale,String key,String...args){if(key.equals("gui.code"))return "§3Code §b"+args[1];return args[1];}
        public void setPlayerLocale(UUID id,String code){selected=code;sets++;} public void send(Player p,String k,String... sub){sends++;}
        public LocaleDefinition getLocale(String code){for(LocaleDefinition d:data)if(d.getCode().equals(code))return d;return null;}}'''
}


def gui_from_jar(artifact, dest):
    # Include private holders and anonymous Runnable classes from both GUI
    # packages, not just files prefixed with the public class name. Do not load the real core:
    # this is intentionally a GUI-only test with a null translation service and no PE/PAPI.
    entries = re.compile(r'(?:(?:cn/comicalpixel|net/bai)/cpi18n/gui/[\w$]+|net/bai/cpi18n/compat/GuiCompat(?:\$[\w$]+)?)\.class')
    with ZipFile(artifact) as jar:
        for info in jar.infolist():
            if entries.fullmatch(info.filename):
                target = dest / info.filename
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(jar.read(info))
    for source in SOURCES:
        expected = dest / source.relative_to(SRC).with_suffix('.class')
        if not expected.is_file():
            raise AssertionError('Release jar lacks ' + expected.relative_to(dest).as_posix())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('api', nargs='?', type=Path, default=DEFAULT_API, help='Spigot 1.8.8 API (source mode only)')
    parser.add_argument('--jar', type=Path, help='Run the exact release GUI classfiles, without recompiling them')
    args = parser.parse_args()
    if not (args.jar or args.api).is_file():
        parser.error('File not found: ' + str(args.jar or args.api))
    with tempfile.TemporaryDirectory(prefix='cpi18n-gui-') as temp:
        t = Path(temp)
        surfaces = []
        for name, flat, modern in [('legacy', False, False), ('flat', True, False), ('registry', True, True)]:
            out = t / name
            compile_to(out, write_sources(t / ('src-' + name), api_surface(flat, modern)))
            surfaces.append(out)
        core = t / 'core'
        compile_to(core, write_sources(t / 'src-core', CORE) + [SRC / 'cn/comicalpixel/cpi18n/lang/LocaleDefinition.java'], [surfaces[0]])
        gui = t / 'gui'
        if args.jar:
            gui_from_jar(args.jar, gui)
        else:
            compile_to(gui, SOURCES, [args.api, core])  # Only the real Bukkit API is on this compile classpath.
        classes = ['.'.join(f.relative_to(gui).with_suffix('').parts) for f in sorted(gui.rglob('*.class'))]
        bc = tool('javap', '-c', '-p', '-classpath', gui, *classes, capture=True).decode('utf-8', errors='replace')
        forbidden = (r'org/bukkit/inventory/InventoryView\.|org/bukkit/Sound[.;:]|'
                     r'org/bukkit/Material\.(?:STAINED_GLASS_PANE|GRAY_STAINED_GLASS_PANE):|packetevents|placeholderapi')
        if re.search(forbidden, bc, re.I) or any(check not in bc for check in ['InventoryClickEvent.getInventory:',
                'InventoryDragEvent.getInventory:', 'Player.playSound:(Lorg/bukkit/Location;Ljava/lang/String;FF)V']):
            raise AssertionError('Unsafe or missing GUI ABI invocations:\n' + bc)
        if any(int.from_bytes(f.read_bytes()[6:8], 'big') != 52 for f in gui.rglob('*.class')):
            raise AssertionError('Expected Java 8 classfiles')
        origin = args.jar.name if args.jar else 'compiled against Spigot 1.8.8 API'
        print('PASS: javap (%s; Java 8; upper inventory, String sound, no unstable links)' % origin, flush=True)
        tests = t / 'tests'
        case_file = t / 'GuiCompatCases.java'
        shutil.copyfile(HERE / 'GuiCompatCases.java.in', case_file)
        compile_to(tests, [case_file], [core, gui, surfaces[0]])
        for version, surface in [('1.8.8', 0), ('1.12.2', 0), ('1.13.2', 1), ('1.21.11', 2), ('26.1.2', 2)]:
            cp = os.pathsep.join(map(str, [gui, core, tests, surfaces[surface]]))
            tool('java', '-Xverify:all', '-Dgui.version=' + version + '-R0.1-SNAPSHOT', '-cp', cp, 'test.GuiCompatCases')


if __name__ == '__main__':
    main()
