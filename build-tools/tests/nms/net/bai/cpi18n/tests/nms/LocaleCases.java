package net.bai.cpi18n.tests.nms;

import java.util.Locale;
import net.bai.cpi18n.nms.NmsAccess;
import static net.bai.cpi18n.tests.nms.NmsRegressionTest.eq;

final class LocaleCases {
    static void run() {
        apiPrecedence();
        handleFallback();
        alternateAccessors();
        failedMemberIsIsolated();
    }

    private static void apiPrecedence() {
        LegacyHandle last = new LegacyHandle();
        last.locale = "es_mx";
        ApiPlayer p = new ApiPlayer(last);
        p.bukkit = " Fr-CA ";
        p.paper = Locale.forLanguageTag("zh-Hant-TW");
        language("Bukkit getLocale wins", "fr_ca", p);
        eq("no Paper call on Bukkit hit", 0, p.paperCalls);
        p.bukkit = " \t ";
        language("blank Bukkit -> Paper locale (keep script)", "zh_hant_tw", p);
        eq("no spigot call on Paper hit", 0, p.spigotCalls);
        p.paper = Locale.ROOT;
        language("empty Paper -> anonymous Spigot getLocale", "pt_br", p);
        eq("no handle read on Spigot hit", 0, p.handleCalls);
        p.spigotCode = "UNd";
        language("invalid Spigot -> handle locale", "es_mx", p);
        p.bukkit = "ko-KR";
        language("a previously empty accessor is retried", "ko_kr", p);

        // A cached Member is not a cached value: other instances of the same class also read live.
        ApiPlayer other = new ApiPlayer(null);
        other.bukkit = "it_IT";
        language("other Bukkit instance", "it_it", other);
        language("original instance unchanged", "ko_kr", p);
        language("no invented default for null", null, null);
        language("no invented default for unknown class", null, new Object());
    }

    private static void handleFallback() {
        HandlePlayer p = new HandlePlayer(null);
        eq("null handle", null, NmsAccess.getHandle(p));
        language("null handle language", null, p);
        InformationHandle h = new InformationHandle();
        p.handle = h;
        eq("new handle after null", h, NmsAccess.getHandle(p));
        language("null settings/fields", null, p);
        Settings settings = new Settings();
        h.fromMethod = settings;
        settings.code = "ja-JP";
        settings.language = "ru_RU";
        h.language = "sv_SE";
        h.locale = "nl_NL";
        language("clientInformation().language() first", "ja_jp", p);
        settings.code = null;
        language("settings.language field after null method result", "ru_ru", p);
        settings.code = "de-CH";
        language("settings method is not disabled on null", "de_ch", p);
        h.fromMethod = null;
        language("handle.language before handle.locale", "sv_se", p);
        h.clientInformation = settings;
        language("clientInformation field after null accessor", "de_ch", p);
        h.clientInformation = null;
        h.language = "invalid.language";
        language("invalid handle.language -> locale field", "nl_nl", p);
        for (String invalid : new String[] { "", "  ", "und", "x_y", "en_US!!!", "abcdefghijklmnopqrstuvwxyabcdefghijklmn" }) {
            h.locale = invalid;
            language("invalid language fails open: '" + invalid + "'", null, p);
        }
        LegacyHandle legacy = new LegacyHandle();
        legacy.locale = "uk_UA";
        p.handle = legacy;
        language("replaced handle of a different class", "uk_ua", p);
        eq("returned handle is current", legacy, NmsAccess.getHandle(p));
    }

    private static void alternateAccessors() {
        language("Locale returned from getLocale", "zh_hant_tw", new Object() {
            public Locale getLocale() { return Locale.forLanguageTag("zh-Hant-TW"); }
        });
        language("String returned from locale", "de_at", new Object() {
            public String locale() { return "de-AT"; }
        });
        language("JavaBean settings", "es_mx", new HandlePlayer(new Object() {
            public Object getClientInformation() {
                return new Object() { public String getLanguage() { return "es-MX"; } };
            }
        }));
        language("handle accessor before stored locale", "it_it", new HandlePlayer(new Object() {
            public String getLanguage() { return "it_IT"; }
            private String locale = "pl_pl";
        }));
        language("unusable record settings and language accessors fall through to bean getters", "es_mx",
                new HandlePlayer(new Object() {
                    public Object clientInformation() { return new Object(); }
                    public Object getClientInformation() {
                        return new Object() {
                            public String language() { return "?"; }
                            public String getLanguage() { return "es-MX"; }
                        };
                    }
                }));
        language("throwing language accessor falls through to bean getter", "de_at",
                new HandlePlayer(new Object() {
                    public String language() { throw new IllegalStateException(); }
                    public String getLanguage() { return "de-AT"; }
                }));
        language("locale stored as Java Locale", "ja_jp", new HandlePlayer(new Object() {
            private Locale locale = Locale.JAPAN;
        }));
        InformationHandle handle = new InformationHandle();
        handle.fromMethod = new Settings();
        handle.fromMethod.code = "?";
        handle.clientInformation = new Settings();
        handle.clientInformation.language = "zh_CN";
        handle.locale = "en_US";
        language("unusable settings accessor falls back to stored settings", "zh_cn", new HandlePlayer(handle));
        language("non-language field ignored", null, new HandlePlayer(new Object() {
            private Object locale = new Object() { public String toString() { return "en_US"; } };
        }));
    }

    private static void failedMemberIsIsolated() {
        ThrowsOnce first = new ThrowsOnce("fr-FR");
        language("throwing getLocale -> Paper", "fr_fr", first);
        ThrowsOnce second = new ThrowsOnce("de-DE");
        second.working = true;
        language("same runtime class still uses primary accessor", "is_is", second);
        eq("second instance invokes primary accessor", 1, second.calls);
        OtherRuntimeClass other = new OtherRuntimeClass();
        other.working = true;
        language("subclass can use inherited accessor", "is_is", other);
        eq("other runtime class probes inherited method", 1, other.calls);
        first.working = true;
        language("same instance recovers after transient exception", "is_is", first);
        eq("retry after failure", 2, first.calls);
    }

    private static void language(String label, String expected, Object player) {
        eq(label, expected, NmsAccess.clientLanguage(player));
    }

    static class HandlePlayer {
        Object handle;
        int handleCalls;
        HandlePlayer(Object handle) { this.handle = handle; }
        public Object getHandle() { handleCalls++; return handle; }
    }

    // Not public: reflective access to getLocale on the actual anonymous implementation is required.
    private static final class ApiPlayer extends HandlePlayer {
        String bukkit, spigotCode = "pt-BR";
        Locale paper;
        int paperCalls, spigotCalls;
        private final Object extension = new Object() {
            public String getLocale() { return spigotCode; }
        };
        ApiPlayer(Object handle) { super(handle); }
        public String getLocale() { return bukkit; }
        public Locale locale() { paperCalls++; return paper; }
        public Object spigot() { spigotCalls++; return extension; }
    }

    private static class LegacyHandle { String locale; }

    private static final class InformationHandle extends LegacyHandle {
        private String language;
        private Settings fromMethod, clientInformation;
        public Settings clientInformation() { return fromMethod; }
    }

    private static final class Settings {
        private String code, language;
        public String language() { return code; }
    }

    private static class ThrowsOnce {
        final Locale fallback;
        int calls;
        boolean working;
        ThrowsOnce(String tag) { fallback = Locale.forLanguageTag(tag); }
        public String getLocale() {
            calls++;
            if (!working) throw new IllegalStateException("unavailable capability");
            return "is_IS";
        }
        public Locale locale() { return fallback; }
    }

    private static final class OtherRuntimeClass extends ThrowsOnce {
        OtherRuntimeClass() { super("en-US"); }
    }
}
