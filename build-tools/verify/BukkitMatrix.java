import java.io.*;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;

/** Verify one release's Bukkit linkage against local API jars; never loads a server or executes API code. */
public final class BukkitMatrix {
    private static final String BUKKIT = "org/bukkit/";
    private static final String API = "cn/comicalpixel/cpi18n/Cpi18n";
    private static final Set<String> types = new TreeSet<>();
    private static final Map<String, Integer> refs = new TreeMap<>();
    private static final class ApiType extends ClassVisitor {
        final List<String> parents = new ArrayList<>();
        final Map<String,Integer> members = new HashMap<>();
        boolean itf;
        ApiType() { super(Opcodes.ASM9); }
        @Override public void visit(int v,int a,String n,String sig,String parent,String[] faces) {
            itf = (a & Opcodes.ACC_INTERFACE) != 0;
            if (parent != null) parents.add(parent);
            Collections.addAll(parents,faces);
        }
        @Override public FieldVisitor visitField(int a,String n,String d,String sig,Object value) {
            members.put(n+" "+d,a); return null;
        }
        @Override public MethodVisitor visitMethod(int a,String n,String d,String sig,String[] ex) {
            members.put(n+" "+d,a); return null;
        }
    }
    private static void readApi(JarFile jar, String name, Map<String,ApiType> api) throws IOException {
        if (!name.startsWith(BUKKIT) || api.containsKey(name)) return;
        JarEntry e=jar.getJarEntry(name+".class");
        if (e==null) throw new IOException("Missing API class " + name);
        ApiType node=new ApiType();
        try(InputStream in=jar.getInputStream(e)) {
            new ClassReader(in).accept(node,ClassReader.SKIP_CODE|ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
        }
        api.put(name,node);
        for(String parent:node.parents) readApi(jar,parent,api);
    }
    private static Integer resolve(Map<String,ApiType> api,String name,String member) {
        ApiType c=api.get(name); if(c==null)return null;
        Integer flags=c.members.get(member);
        if(flags!=null || member.startsWith("<init> ")) return flags;
        for(String p:c.parents) { flags=resolve(api,p,member); if(flags!=null)return flags; }
        return null;
    }
    private static void reference(int op,String owner,String n,String d) {
        if (owner.startsWith(BUKKIT)) {
            types.add(owner); refs.put(owner+" "+n+" "+d,op);
        }
    }
    private static void scan(JarFile jar) throws IOException {
        for(JarEntry e:Collections.list(jar.entries())) {
            String path=e.getName();
            if(!path.endsWith(".class") || path.contains("/libs/") || !(path.startsWith("cn/comicalpixel/cpi18n/") || path.startsWith("net/bai/cpi18n/")))continue;
            try(InputStream in=jar.getInputStream(e)) {
                ClassReader r=new ClassReader(in);
                if (r.readUnsignedShort(6)!=52) throw new IOException("Not Java 8: "+path);
                for(int i=1;i<r.getItemCount();i++) {
                    int pos=r.getItem(i);
                    if(pos==0 || r.readByte(pos-1)!=1)continue;
                    String s=new String(r.b,pos+2,r.readUnsignedShort(pos),java.nio.charset.StandardCharsets.UTF_8);
                    if(s.startsWith("net/minecraft/")||s.startsWith("org/bukkit/craftbukkit/"))throw new IOException("Direct implementation reference: "+s);
                    if(s.startsWith(BUKKIT) && s.indexOf(';')<0) types.add(s);
                    java.util.regex.Matcher m=DESC.matcher(s); while(m.find())types.add(m.group(1));
                }
                r.accept(new ClassVisitor(Opcodes.ASM9) {
                    @Override public MethodVisitor visitMethod(int a,String n,String d,String sig,String[] ex){
                        return new MethodVisitor(Opcodes.ASM9){
                            @Override public void visitFieldInsn(int op,String o,String n,String d){reference(op,o,n,d);}
                            @Override public void visitMethodInsn(int op,String o,String n,String d,boolean itf){
                                if (o.equals(API) && JAVA_PLUGIN.contains(n)) o="org/bukkit/plugin/java/JavaPlugin";
                                reference(op,o,n,d);
                            }
                        };
                    }
                },ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
            }
        }
    }
    private static final Set<String> JAVA_PLUGIN=new HashSet<>(Arrays.asList("getServer","getLogger","getDataFolder","getConfig","getDescription","getCommand","getResource","saveResource","saveDefaultConfig","reloadConfig","isEnabled","getName"));
    private static final java.util.regex.Pattern DESC=java.util.regex.Pattern.compile("L(org/bukkit/[a-zA-Z0-9_/$]+)[;<]");
    public static void main(String[] args)throws Exception{
        if(args.length<2)throw new IllegalArgumentException("release.jar api1.jar [api2.jar ...]");
        try(JarFile jar=new JarFile(args[0])){scan(jar);}
        System.out.println("Same release: " + args[0] + ", Bukkit types="+types.size()+", member descriptors="+refs.size());
        int failures=0;
        for(int i=1;i<args.length;i++) try(JarFile jar=new JarFile(args[i])) {
            Map<String,ApiType> api=new HashMap<>();
            for(String name:types)readApi(jar,name,api);
            List<String> bad=new ArrayList<>();
            for(Map.Entry<String,Integer> e:refs.entrySet()) {
                String ref=e.getKey(); int op=e.getValue(); int space=ref.indexOf(' ');
                String owner=ref.substring(0,space); Integer flags=resolve(api,owner,ref.substring(space+1));
                if(flags==null || (flags & (Opcodes.ACC_PUBLIC|Opcodes.ACC_PROTECTED))==0 || ((flags&Opcodes.ACC_STATIC)!=0)!=(op==Opcodes.INVOKESTATIC||op==Opcodes.GETSTATIC||op==Opcodes.PUTSTATIC)
                   || op==Opcodes.INVOKEINTERFACE && !api.get(owner).itf || op==Opcodes.INVOKEVIRTUAL && api.get(owner).itf)bad.add(ref);
            }
            if(!bad.isEmpty()) throw new IOException("Broken references: "+bad);
            System.out.println("PASS "+args[i]);
        } catch(Exception ex){failures++;System.err.println("FAIL "+args[i]+": "+ex);}
        if(failures!=0)throw new AssertionError("API jars failed: "+failures);
    }
}
