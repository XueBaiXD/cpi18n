package net.bai.cpi18n.nms;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Read-only runtime capabilities; no CraftBukkit package version, NMS class loading or network I/O.
 * ClassValue caches both positive and negative plans, not a Player, menu, locale or slot count.
 */
public final class NmsAccess {
    private static final Pattern LANGUAGE_CODE = Pattern.compile("[a-zA-Z]{2,8}([_-][a-zA-Z0-9]{1,8}){0,3}");
    private static final Pattern LEGACY_CONTAINER = Pattern.compile("net\\.minecraft\\.server\\.v[0-9]+_[0-9]+_R[0-9]+\\.Container");
    private static final ClassValue<MemberReader> HANDLE = cache(t -> MemberReader.method(t, "getHandle", Object.class));
    private static final ClassValue<PlayerLanguage> PLAYER_LANGUAGE = cache(PlayerLanguage::new);
    private static final ClassValue<MemberReader> SPIGOT_LANGUAGE = cache(t -> MemberReader.method(t, "getLocale", Object.class));
    private static final ClassValue<HandleLanguage> HANDLE_LANGUAGE = cache(HandleLanguage::new);
    private static final ClassValue<SettingsLanguage> SETTINGS_LANGUAGE = cache(SettingsLanguage::new);
    private static final ClassValue<MemberReader> CURRENT_MENU = cache(NmsAccess::currentMenu);
    private static final ClassValue<Menu> MENU = cache(Menu::probe);

    private NmsAccess() { }

    private static <T> ClassValue<T> cache(final Function<Class<?>, T> probe) {
        return new ClassValue<T>() {
            @Override protected T computeValue(Class<?> type) { return probe.apply(type); }
        };
    }

    /** CraftPlayer#getHandle(), or null if absent/unusable. No dependency on a server implementation. */
    public static Object getHandle(Object player) {
        return player == null ? null : HANDLE.get(player.getClass()).read(player);
    }

    /** Minecraft client language (e.g. zh_cn), or null; do not invent the server's default locale. */
    public static String clientLanguage(Object player) {
        if (player == null) return null;
        PlayerLanguage api = PLAYER_LANGUAGE.get(player.getClass());
        String code = languageCode(api.bukkit.read(player));
        if (code == null) code = languageCode(api.paper.read(player));
        if (code != null) return code;
        Object spigot = api.spigot.read(player);
        if (spigot != null) code = languageCode(SPIGOT_LANGUAGE.get(spigot.getClass()).read(spigot));
        if (code != null) return code;

        Object handle = getHandle(player);
        if (handle == null) return null;
        HandleLanguage nms = HANDLE_LANGUAGE.get(handle.getClass());
        Object info = nms.information.read(handle);
        code = settingsLanguage(info);
        Object getterInfo = null;
        if (code == null) {
            getterInfo = nms.informationGetter.read(handle);
            if (getterInfo != info) code = settingsLanguage(getterInfo);
        }
        if (code == null) {
            Object stored = nms.informationField.read(handle);
            if (stored != info && stored != getterInfo) code = settingsLanguage(stored);
        }
        if (code == null) code = languageCode(nms.languageAccessor.read(handle));
        if (code == null) code = languageCode(nms.languageGetter.read(handle));
        if (code == null) code = languageCode(nms.language.read(handle));
        if (code == null) code = languageCode(nms.locale.read(handle));
        return code;
    }

    private static String settingsLanguage(Object info) {
        if (info == null) return null;
        SettingsLanguage settings = SETTINGS_LANGUAGE.get(info.getClass());
        String code = languageCode(settings.accessor.read(info));
        if (code == null) code = languageCode(settings.getter.read(info));
        return code != null ? code : languageCode(settings.field.read(info));
    }

    private static String languageCode(Object value) {
        String text;
        if (value instanceof Locale) {
            Locale locale = (Locale) value;
            if (locale.getLanguage().isEmpty()) return null;
            text = locale.toLanguageTag(); // unlike Locale.toString(), keeps the script in BCP 47 order
        } else if (value instanceof String) {
            text = (String) value;
        } else {
            return null;
        }
        if (text.length() > 32) return null;
        text = text.trim();
        if (!LANGUAGE_CODE.matcher(text).matches() || text.equalsIgnoreCase("und")) return null;
        return text.toLowerCase(Locale.ROOT).replace('-', '_');
    }

    private static final class PlayerLanguage {
        final MemberReader bukkit, paper, spigot;
        PlayerLanguage(Class<?> t) {
            bukkit = MemberReader.method(t, "getLocale", Object.class);
            paper = MemberReader.method(t, "locale", Object.class);
            spigot = MemberReader.method(t, "spigot", Object.class);
        }
    }
    private static final class HandleLanguage {
        final MemberReader information, informationGetter, informationField, languageAccessor, languageGetter, language, locale;
        HandleLanguage(Class<?> t) {
            information = MemberReader.method(t, "clientInformation", Object.class);
            informationGetter = MemberReader.method(t, "getClientInformation", Object.class);
            informationField = MemberReader.field(t, Object.class, "clientInformation");
            languageAccessor = MemberReader.method(t, "language", String.class);
            languageGetter = MemberReader.method(t, "getLanguage", String.class);
            language = MemberReader.field(t, String.class, "language");
            locale = MemberReader.field(t, Object.class, "locale");
        }
    }
    private static final class SettingsLanguage {
        final MemberReader accessor, getter, field;
        SettingsLanguage(Class<?> t) {
            accessor = MemberReader.method(t, "language", String.class);
            getter = MemberReader.method(t, "getLanguage", String.class);
            field = MemberReader.field(t, String.class, "language");
        }
    }

    /**
     * Protocol-order slots of the active menu (including the player's inventory), not top inventory size.
     * -1 means unknown: the caller MUST pass the click through. In particular zero is not trusted.
     */
    public static int containerSlotCount(Object player, int expectedWindowId) {
        if (expectedWindowId < 0) return -1;
        Object handle = getHandle(player);
        if (handle == null) return -1;
        MemberReader active = CURRENT_MENU.get(handle.getClass());
        Object menu = active.read(handle);
        if (menu == null) return -1;
        Menu access = MENU.get(menu.getClass());
        if (!access.matches(menu, expectedWindowId)) return -1;
        Object slots = access.slots.read(menu);
        if (!(slots instanceof List)) return -1;
        int count;
        try {
            count = ((List<?>) slots).size(); // never iterate or inspect items; order is the menu's raw slot order
        } catch (RuntimeException | LinkageError incompatible) {
            return -1;
        }
        // A click can race a window switch on the tick thread. Never cache the active menu or its size.
        if (count <= 0 || count > 32768 || slots != access.slots.read(menu) || !access.matches(menu, expectedWindowId)
                || active.read(handle) != menu || getHandle(player) != handle) return -1;
        return count;
    }

    /** Negative/special slots, foreign windows and unknown layouts are never rejected. */
    public static boolean rejectsClick(Object player, int windowId, int slot) {
        if (slot < 0 || slot > Short.MAX_VALUE) return false;
        int count = containerSlotCount(player, windowId);
        return count > 0 && slot >= count;
    }

    /** Classic reobfuscated Spigot retains class names but not all member names after 1.16. */
    private static MemberReader currentMenu(Class<?> t) {
        MemberReader named = MemberReader.field(t, Object.class, "activeContainer", "containerMenu");
        if (named != MemberReader.MISSING) return named;
        try {
            int depth = 0;
            for (Class<?> owner = t; owner != null && ++depth <= 32; owner = owner.getSuperclass()) {
                if (!owner.getName().equals("net.minecraft.world.entity.player.EntityHuman")) continue;
                // EntityHuman has a final personal ContainerPlayer AND a mutable active Container.
                // Check exact declared types, not assignability, or the inventory menu could match too.
                Field current = null, personal = null;
                Field[] fields = owner.getDeclaredFields();
                if (fields.length > 256) return MemberReader.MISSING;
                for (Field f : fields) {
                    int m = f.getModifiers();
                    if (Modifier.isStatic(m)) continue;
                    String fieldType = f.getType().getName();
                    if (fieldType.equals("net.minecraft.world.inventory.Container")) {
                        if (current != null || !Modifier.isPublic(m) || Modifier.isFinal(m)) return MemberReader.MISSING;
                        current = f;
                    } else if (fieldType.equals("net.minecraft.world.inventory.ContainerPlayer")) {
                        if (personal != null || !Modifier.isFinal(m)) return MemberReader.MISSING;
                        personal = f;
                    }
                }
                if (current == null || personal == null || !current.getType().isAssignableFrom(personal.getType())) {
                    return MemberReader.MISSING;
                }
                return MemberReader.field(t, current.getType(), current.getName());
            }
        } catch (RuntimeException | LinkageError incompatible) {
            // This fork doesn't expose the complete classic layout: no alternate container guess.
        }
        return MemberReader.MISSING;
    }

    private static final class Menu {
        final MemberReader id, slots;
        Menu(MemberReader id, MemberReader slots) {
            this.id = id;
            this.slots = slots;
        }
        static Menu probe(Class<?> t) {
            MemberReader id = MemberReader.field(t, int.class, "windowId", "containerId");
            MemberReader named = MemberReader.field(t, List.class, "slots");
            if (id != MemberReader.MISSING || named != MemberReader.MISSING) {
                if (named != MemberReader.MISSING) return new Menu(id, verifiedSlotList(id, named, false));
                // In v1_8_R3 Container.c is List<Slot>. In later mappings c can be the item snapshot!
                return new Menu(id, verifiedSlotList(id, MemberReader.field(t, List.class, "c"), true));
            }
            // Known classic Spigot layouts. Require the owner, public final modifiers, BOTH members and the
            // exact generic Slot type. Fields called i, j, k or l on other classes prove nothing.
            Menu ij = mapped(t, "i", "j");
            Menu kl = mapped(t, "k", "l");
            if (ij != null && kl == null) return ij;
            if (kl != null && ij == null) return kl;
            return new Menu(MemberReader.MISSING, MemberReader.MISSING);
        }
        private static Menu mapped(Class<?> t, String slotsName, String idName) {
            MemberReader id = MemberReader.field(t, int.class, idName);
            MemberReader slots = MemberReader.field(t, List.class, slotsName);
            Field i = id.field(), s = slots.field();
            if (i == null || s == null || i.getDeclaringClass() != s.getDeclaringClass()
                    || !i.getDeclaringClass().getName().equals("net.minecraft.world.inventory.Container")
                    || !Modifier.isPublic(i.getModifiers()) || !Modifier.isFinal(i.getModifiers())
                    || !Modifier.isPublic(s.getModifiers()) || !Modifier.isFinal(s.getModifiers())) return null;
            try {
                Type args = s.getGenericType();
                if (!(args instanceof ParameterizedType)) return null;
                Type[] elements = ((ParameterizedType) args).getActualTypeArguments();
                if (elements.length != 1 || !(elements[0] instanceof Class)
                        || !((Class<?>) elements[0]).getName().equals("net.minecraft.world.inventory.Slot")) return null;
                return new Menu(id, slots);
            } catch (RuntimeException | LinkageError invalidSignature) {
                return null;
            }
        }
        boolean matches(Object menu, int expected) {
            Object value = id.read(menu);
            return value instanceof Integer && ((Integer) value).intValue() == expected;
        }
    }

    private static MemberReader verifiedSlotList(MemberReader id, MemberReader reader, boolean legacyC) {
        Field f = reader.field();
        if (f == null || id.field() == null || id.field().getDeclaringClass() != f.getDeclaringClass()) return MemberReader.MISSING;
        try {
            Class<?> owner = f.getDeclaringClass();
            String ownerName = owner.getName();
            boolean legacy = LEGACY_CONTAINER.matcher(ownerName).matches();
            if (!legacy && (legacyC || !(ownerName.equals("net.minecraft.world.inventory.AbstractContainerMenu")
                    || ownerName.equals("net.minecraft.world.inventory.Container")))) {
                return MemberReader.MISSING;
            }
            Type generic = f.getGenericType();
            // A stripped Signature gives no evidence that the elements are protocol slots.
            if (!(generic instanceof ParameterizedType)) return MemberReader.MISSING;
            Type[] args = ((ParameterizedType) generic).getActualTypeArguments();
            if (args.length != 1 || !(args[0] instanceof Class)) return MemberReader.MISSING;
            Class<?> element = (Class<?>) args[0];
            if (!element.getName().equals(ownerName.substring(0, ownerName.lastIndexOf('.') + 1) + "Slot")) {
                return MemberReader.MISSING;
            }
            return reader;
        } catch (RuntimeException | LinkageError invalidSignature) {
            return MemberReader.MISSING;
        }
    }
}
