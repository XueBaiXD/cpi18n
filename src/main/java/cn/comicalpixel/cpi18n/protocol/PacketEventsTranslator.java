package cn.comicalpixel.cpi18n.protocol;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.lang.LanguageManager;
import cn.comicalpixel.cpi18n.translate.TextComponents;
import cn.comicalpixel.cpi18n.translate.TranslationService;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.manager.player.PlayerManager;
import com.github.retrooper.packetevents.protocol.chat.ChatType;
import com.github.retrooper.packetevents.protocol.chat.ChatTypes;
import com.github.retrooper.packetevents.protocol.chat.message.ChatMessage;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemLore;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.netty.channel.ChannelHelper;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import net.bai.cpi18n.packet.DisplayState;
import net.bai.cpi18n.packet.WindowState;
import net.bai.cpi18n.packet.DisplayState.View;
import net.bai.cpi18n.packet.DisplayState.Kind;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.nbt.NBTCompound;
import com.github.retrooper.packetevents.protocol.nbt.NBTList;
import com.github.retrooper.packetevents.protocol.nbt.NBTString;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.Equipment;
import com.github.retrooper.packetevents.protocol.score.ScoreFormat;
import com.github.retrooper.packetevents.protocol.util.LegacyComponent;
import com.github.retrooper.packetevents.util.adventure.AdventureSerializer;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientCloseWindow;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.netty.buffer.ByteBufHelper;
import net.bai.cpi18n.compat.BoardLabels;
import net.bai.cpi18n.compat.ScoreboardLayout;
import net.bai.cpi18n.nms.ClickWindowHeader;
import net.bai.cpi18n.nms.NmsAccess;
import com.github.retrooper.packetevents.wrapper.play.server.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;

import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.bai.cpi18n.translate.TranslationQueue;
import net.bai.cpi18n.compat.LoreLayout;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 通过 packetevents 拦截服务端发出的数据包，按接收玩家的语言改写文本。
 */
public final class PacketEventsTranslator implements net.bai.cpi18n.integration.PacketBackend {

    private final ScoreboardLayout legacyLayout;
    private final BoardLabels boardLabels;
    private static final ScoreboardLayout COMPONENTS = new ScoreboardLayout(true, false, 16);
    private static final ScoreboardLayout LONG_ENTRIES = new ScoreboardLayout(true, true, 16);

    /** 字幕翻译的软上限：超过后尽量压缩多余空白（按可见字符计） */
    private static final int LIMIT_SUBTITLE_SOFT = 64;
    /** 字幕翻译的硬上限：超过后强制截断（按可见字符计） */
    private static final int LIMIT_SUBTITLE_HARD = 96;

    /** HUD 覆盖类型：标题/字幕/actionbar 先发原包，译文回来后覆盖显示 */
    private static final int OVERLAY_TITLE = 0;
    private static final int OVERLAY_SUBTITLE = 1;
    private static final int OVERLAY_ACTION_BAR = 2;

    private static final String[] HUD = {"title", "subtitle", "actionbar"};
    private final long[] overlayLifetime = new long[HUD.length];
    private final boolean autoShort, multilineLore;
    private final ScoreboardLayout.Strategy boardStrategy;
    private final int loreWidth;
    private final int chatWaitMillis;
    private final boolean remoteScoreboard;
    private static final int MAX_DEFERRED_PER_PLAYER = 32;

    private static final Method NETTY_REF_CNT = nettyMethod("refCnt");
    private static final Method NETTY_RETAIN = nettyMethod("retain");
    private static final Method NETTY_RELEASE = nettyMethod("release");
    private final PendingPayloads payloads = new PendingPayloads(
            PacketEventsTranslator::retainPayload, PacketEventsTranslator::releasePayload);

    private final Cpi18n plugin;
    private final LanguageManager languageManager;
    private final TranslationService translationService;
    private final boolean debug;

    private final boolean chatEnabled;
    private final boolean chatActionbar;
    private final boolean titleEnabled;
    private final boolean subtitleEnabled;
    private final boolean openWindowEnabled;
    private final boolean tabEnabled, bossBarEnabled, entityNameEnabled;
    private final boolean remoteTab, remoteBossBar;
    private final boolean itemsWindow;
    private final boolean itemsSetSlot;
    private final boolean itemsEquipment;
    private final boolean refreshItems;
    private final boolean scoreboardObjective;
    private final boolean scoreboardScore;
    private final boolean scoreboardTeam;

    private final boolean remoteChat;
    private final boolean remoteTitle;
    private final boolean remoteWindow;
    private final boolean remoteItems;
    private final boolean remoteEntityName;

    private PacketListenerCommon listener;
    private PacketListenerCommon receiveListener;
    private final boolean retainCustomPayload;
    private final boolean validateWindowClick;
    private final boolean packetsEnabled;

    private final ClickWindowHeader.Format clickFormat;

    private final Map<UUID, PlayerUiState> uiStates = new ConcurrentHashMap<>();

    private final ThreadPoolExecutor deferredExecutor;


    private static final class DeferredPacket {
        private final PacketWrapper<?> packet;
        private final CompletableFuture<Void> ready;
        private final long deadline;
        private final boolean passthrough;

        private DeferredPacket(PacketWrapper<?> packet, CompletableFuture<Void> ready, int waitMillis, boolean passthrough) {
            this.packet = packet;
            this.ready = ready;
            this.passthrough = passthrough;
            this.deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMillis);
        }
    }

    private static final class PlayerUiState {
        private volatile ScoreboardLayout board;
        private final Map<String, ObjectiveState> objectives = new LinkedHashMap<>();
        private final Map<String, TeamState> teams = new LinkedHashMap<>();
        private final Map<String, ScoreState> scores = new LinkedHashMap<>();
        private DisplayState displays = new DisplayState();
        /** 标题/字幕/actionbar 的覆盖序号：只允许最新一条的译文覆盖显示 */
        private long titleSequence;
        private long subtitleSequence;
        private long actionBarSequence;
        /** 还有多少条延迟补发的聊天尚未真正发出，用来保证后续聊天不会插队 */
        private final Deque<DeferredPacket> chat = new ArrayDeque<>();
        /** 计分板首次发送时远程译文还没回来，稍后补发一次刷新 */
        private boolean scoreboardRefreshPending;
        private final WindowState window = new WindowState();
        private final Set<CompletableFuture<Void>> pendingScoreboard = new HashSet<>();
    }

    private static final class ObjectiveState {
        private final String name;
        private final String display;
        private String sent;
        private final WrapperPlayServerScoreboardObjective.RenderType renderType;

        private final ScoreFormat format;

        private ObjectiveState(String name, String display, WrapperPlayServerScoreboardObjective.RenderType renderType, ScoreFormat format) {
            this.format = format;
            this.name = name;
            this.display = this.sent = display;
            this.renderType = renderType;
        }
    }

    private static final class TeamState {
        private final String name;
        private final String display;
        private final String prefix;
        private final String suffix;
        private final WrapperPlayServerTeams.NameTagVisibility visibility;
        private final WrapperPlayServerTeams.CollisionRule collision;
        private final NamedTextColor color;
        private final WrapperPlayServerTeams.OptionData optionData;
        private final List<String> rawPlayers;
        private String[] sent;

        private TeamState(String name, String display, String prefix, String suffix,
                          WrapperPlayServerTeams.NameTagVisibility visibility,
                          WrapperPlayServerTeams.CollisionRule collision,
                          NamedTextColor color,
                          WrapperPlayServerTeams.OptionData optionData,
                          List<String> rawPlayers) {
            this.name = name;
            this.display = display;
            this.prefix = prefix;
            this.suffix = suffix;
            this.visibility = visibility;
            this.collision = collision;
            this.color = color;
            this.optionData = optionData;
            this.rawPlayers = rawPlayers;
            this.sent = new String[]{display, prefix, suffix};
        }
    }

    private static final class ScoreState {
        private final String objective;
        private final String entry;
        private final int value;
        private final String sentEntry;

        // Modern scores have a separate display component. Their holder key is never translated.
        private final boolean separateDisplay;
        private final Component display;
        private final Component sentDisplay;
        private final ScoreFormat format;

        private ScoreState(String objective, String entry, int value, String sentEntry) {
            this(objective, entry, value, sentEntry, false, null, null, null);
        }

        private ScoreState(String objective, String entry, int value, String sentEntry, boolean separateDisplay,
                           Component display, Component sentDisplay, ScoreFormat format) {
            this.separateDisplay = separateDisplay;
            this.display = display;
            this.sentDisplay = sentDisplay;
            this.format = format;
            this.objective = objective;
            this.entry = entry;
            this.value = value;
            this.sentEntry = sentEntry;
        }
    }

    public PacketEventsTranslator(Cpi18n plugin) {
        this.plugin = plugin;
        this.languageManager = plugin.getLanguageManager();
        this.translationService = plugin.getTranslationService();
        this.debug = plugin.isDebugEnabled();
        for (int i = 0; i < HUD.length; i++) {
            int ms = plugin.getConfig().getInt("translation.overlay-expiration." + HUD[i] + "-ms",
                    i == OVERLAY_ACTION_BAR ? 1200 : 2000);
            overlayLifetime[i] = TimeUnit.MILLISECONDS.toNanos(Math.max(0, Math.min(10000, ms)));
        }
        this.boardStrategy = ScoreboardLayout.Strategy.parse(plugin.getConfig().getString("packets.scoreboard.layout", "balanced"));
        this.autoShort = plugin.getConfig().getBoolean("packets.scoreboard.auto-short", true);
        this.multilineLore = plugin.getConfig().getBoolean("packets.items.multiline-lore", true);
        this.loreWidth = Math.max(0, Math.min(160, plugin.getConfig().getInt("packets.items.lore-width", 0)));

        this.chatEnabled = plugin.getConfig().getBoolean("packets.chat.enabled", true);
        this.chatActionbar = plugin.getConfig().getBoolean("packets.chat.actionbar", true);
        this.titleEnabled = plugin.getConfig().getBoolean("packets.title", true);
        this.subtitleEnabled = plugin.getConfig().getBoolean("packets.subtitle", true);
        this.openWindowEnabled = plugin.getConfig().getBoolean("packets.open-window", true);
        this.tabEnabled = plugin.getConfig().getBoolean("packets.tab", true);
        this.bossBarEnabled = plugin.getConfig().getBoolean("packets.bossbar", true);
        this.entityNameEnabled = plugin.getConfig().getBoolean("packets.entity-name", true);
        this.itemsWindow = plugin.getConfig().getBoolean("packets.items.window", true);
        this.refreshItems = itemsWindow && plugin.getConfig().getBoolean("packets.items.refresh-after-translation", true);
        this.itemsSetSlot = plugin.getConfig().getBoolean("packets.items.set-slot", true);
        this.itemsEquipment = plugin.getConfig().getBoolean("packets.items.equipment", true);
        this.scoreboardObjective = plugin.getConfig().getBoolean("packets.scoreboard.objective", true);
        this.scoreboardScore = plugin.getConfig().getBoolean("packets.scoreboard.score", true);
        this.boardLabels = new BoardLabels(plugin.getConfig().getBoolean("translation.enabled", true)
                ? plugin.getConfig().getConfigurationSection("packets.scoreboard.short-terms") : null);
        this.legacyLayout = new ScoreboardLayout(false, false,
                plugin.getConfig().getInt("packets.scoreboard.team-field-limit", 16));

        // 队伍包在 score=false 时只翻译显示名/前缀/后缀（与 EnderTranslate 做法一致），
        // 不改写队伍成员列表，避免行标识变化导致的重编码掉线
        this.scoreboardTeam = plugin.getConfig().getBoolean("packets.scoreboard.team", true);

        this.retainCustomPayload = plugin.getConfig().getBoolean("compat.retain-custom-payload", false);
        this.validateWindowClick = plugin.getConfig().getBoolean("compat.validate-window-click", true);
        this.packetsEnabled = plugin.getConfig().getBoolean("packets.enabled", true);
        this.clickFormat = validateWindowClick && packetsEnabled ? detectClickFormat() : null;

        List<String> remoteTypes = readRemoteTypes(plugin);
        boolean hasRemote = translationService.hasRemote();
        boolean ordered = "ordered".equalsIgnoreCase(plugin.getConfig().getString("translation.remote.chat-delivery", "immediate"));
        this.chatWaitMillis = ordered ? Math.max(0, Math.min(2000,
                plugin.getConfig().getInt("translation.remote.chat-wait-ms", 250))) : 0;
        this.remoteScoreboard = hasRemote && remoteTypes.contains("scoreboard");
        this.remoteTab = hasRemote && remoteTypes.contains("tab");
        this.remoteBossBar = hasRemote && remoteTypes.contains("bossbar");
        this.remoteChat = hasRemote && remoteTypes.contains("chat");
        this.remoteTitle = hasRemote && remoteTypes.contains("title");
        this.remoteWindow = hasRemote && (remoteTypes.contains("window") || remoteTypes.contains("gui"));
        this.remoteItems = hasRemote && (remoteTypes.contains("items") || remoteTypes.contains("item") || remoteTypes.contains("inventory"));
        this.remoteEntityName = hasRemote && (remoteTypes.contains("entity-name") || remoteTypes.contains("entity") || remoteTypes.contains("holo") || remoteTypes.contains("hologram") || remoteTypes.contains("nameplate"));

        final AtomicInteger counter = new AtomicInteger();
        this.deferredExecutor = new ThreadPoolExecutor(2, 2, 30L, TimeUnit.SECONDS,
                new TranslationQueue(),
                new ThreadFactory() {
                    @Override
                    public Thread newThread(Runnable runnable) {
                        Thread thread = new Thread(runnable, "cpi18n-defer-" + counter.incrementAndGet());
                        thread.setDaemon(true);
                        return thread;
                    }
                }, new ThreadPoolExecutor.AbortPolicy());
    }

    private static List<String> readRemoteTypes(Cpi18n plugin) {
        List<String> configured = plugin.getConfig().getStringList("translation.remote.apply-to");
        if (!plugin.getConfig().isList("translation.remote.apply-to")) {
            configured = Arrays.asList("chat", "title", "window", "items");
        }
        List<String> result = new ArrayList<>(configured.size());
        for (String value : configured) {
            if (value != null) result.add(value.trim().toLowerCase(Locale.ROOT));
        }
        return result;
    }

    public void register() {
        if (!packetsEnabled) {
            plugin.getLogger().warning("packets.enabled = false：已关闭所有数据包改写");
            return;
        }
        this.listener = PacketEvents.getAPI().getEventManager().registerListener(
                new PacketListenerAbstract(PacketListenerPriority.NORMAL) {
                    @Override
                    public void onPacketSend(PacketSendEvent event) {
                        if (plugin.getTranslationService() != translationService) return;
                        if (event.isCancelled()) return;
                        PacketWrapper<?> previous = event.getLastUsedWrapper();
                        try {
                            handle(event, previous);
                        } catch (Throwable throwable) {
                            event.setLastUsedWrapper(previous);
                            if (debug) plugin.getLogger().warning("处理数据包 " + event.getPacketType() + " 时出错: " + throwable);
                        }
                    }
                });

        if (retainCustomPayload || validateWindowClick || itemsWindow || itemsSetSlot || (openWindowEnabled && remoteWindow)) {
            this.receiveListener = PacketEvents.getAPI().getEventManager().registerListener(
                    new PacketListenerAbstract(PacketListenerPriority.LOWEST) {
                        @Override
                        public void onPacketReceive(PacketReceiveEvent event) {
                            if (plugin.getTranslationService() != translationService) return;
                            try {
                                if (!event.isCancelled() && event.getPacketType() == PacketType.Play.Client.CLOSE_WINDOW) {
                                    PacketWrapper<?> previous = event.getLastUsedWrapper();
                                    int index = ByteBufHelper.readerIndex(event.getByteBuf());
                                    try {
                                        windowClosed(event.getPlayer(), new WrapperPlayClientCloseWindow(event).getWindowId());
                                    } finally {
                                        event.setLastUsedWrapper(previous);
                                        ByteBufHelper.readerIndex(event.getByteBuf(), index);
                                    }
                                }
                                if (retainCustomPayload) retainIncomingPayload(event);
                                if (validateWindowClick) rejectOutOfRangeClick(event);
                            } catch (Exception throwable) {
                                if (debug) plugin.getLogger().warning("[debug] 入站处理失败: " + throwable);
                            }
                        }
                    });
        }
    }

    private static ClickWindowHeader.Format detectClickFormat() {
        try {
            ServerVersion version = PacketEvents.getAPI().getServerManager().getVersion();
            return version == null ? null : ClickWindowHeader.detect(Bukkit.getBukkitVersion(),
                    version.getReleaseName(), version.getProtocolVersion());
        } catch (RuntimeException | LinkageError incompatible) {
            return null;
        }
    }

    private void rejectOutOfRangeClick(PacketReceiveEvent event) {
        if (clickFormat == null || event.getPacketType() != PacketType.Play.Client.CLICK_WINDOW) return;
        try {
            // A previous listener may have changed the wrapper but not the original bytes.
            if (event.isCancelled() || event.getLastUsedWrapper() != null || event.getServerVersion() == null
                    || event.getServerVersion().getProtocolVersion() != clickFormat.protocol
                    || event.getUser() == null || event.getUser().getClientVersion() == null
                    || event.getUser().getClientVersion().getProtocolVersion() != clickFormat.protocol) return;
            Object player = event.getPlayer();
            Object buf = event.getByteBuf();
            if (!(player instanceof Player) || buf == null) return;
            int length = Math.min(clickFormat.maxBytes, ByteBufHelper.readableBytes(buf));
            if (length < 3) return;
            byte[] prefix = new byte[length]; // at most 12 bytes, regardless of items/NBT sent by the client
            ByteBufHelper.getBytes(buf, ByteBufHelper.readerIndex(buf), prefix); // absolute read, after packet id
            ClickWindowHeader header = clickFormat.read(prefix);
            if (header != null && NmsAccess.rejectsClick(player, header.windowId, header.slot)) event.setCancelled(true);
        } catch (RuntimeException | LinkageError incompatible) {
            // Read-only failure: preserve the original indices, wrapper, payload and cancellation state.
        }
    }

    private void retainIncomingPayload(PacketReceiveEvent event) {
        if (event.getPacketType() != PacketType.Play.Client.PLUGIN_MESSAGE) return;
        final Object raw = event.getByteBuf();
        if (raw == null || NETTY_REF_CNT == null || NETTY_RETAIN == null || NETTY_RELEASE == null) return;
        payloads.hold(raw, ticket -> Bukkit.getScheduler().runTaskLater(plugin, ticket, 60L));
    }

    private static boolean retainPayload(Object raw) {
        try {
            int count = (Integer) NETTY_REF_CNT.invoke(raw);
            if (count <= 0) return false;
            NETTY_RETAIN.invoke(raw);
            return true;
        } catch (Exception throwable) {
            return false;
        }
    }

    private static void releasePayload(Object raw) {
        try {
            if ((Integer) NETTY_REF_CNT.invoke(raw) > 0) NETTY_RELEASE.invoke(raw);
        } catch (Exception ignored) {}
    }

    private static Method nettyMethod(String name) {
        try {
            return Class.forName("io.netty.buffer.ByteBuf").getMethod(name);
        } catch (Throwable throwable) {
            return null;
        }
    }

    private void handle(PacketSendEvent event, PacketWrapper<?> previous) {
        PacketTypeCommon type = event.getPacketType();
        boolean prefetchRemote;
        String context = "chat";

        if (type == PacketType.Play.Server.JOIN_GAME || type == PacketType.Play.Server.CONFIGURATION_START) {
            Object recipient = event.getPlayer();
            if (recipient instanceof Player) forget(((Player) recipient).getUniqueId());
            return;
        } else if (type == PacketType.Play.Server.CLOSE_WINDOW) {
            try { windowClosed(event.getPlayer(), new WrapperPlayServerCloseWindow(event).getWindowId()); }
            finally { event.setLastUsedWrapper(previous); }
            return;
        } else if (type == PacketType.Play.Server.RESPAWN) {
            Object recipient = event.getPlayer();
            if (recipient instanceof Player) {
                PlayerUiState state = uiStates.get(((Player) recipient).getUniqueId());
                if (state != null) {
                    state.window.reset(0);
                    state.displays.clearEntities();
                    invalidateTitleOverlays((Player) recipient);
                    bumpSequence((Player) recipient, OVERLAY_ACTION_BAR);
                }
            }
            return;
        } else if (type == PacketType.Play.Server.OPEN_HORSE_WINDOW) {
            Object recipient = event.getPlayer();
            if (recipient instanceof Player) state((Player) recipient).window.reset(-1);
            return;
        } else if (type == PacketType.Play.Server.PLAYER_LIST_HEADER_AND_FOOTER) {
            if (!tabEnabled) return;
            context = "tab";
            prefetchRemote = false;
        } else if (type == PacketType.Play.Server.BOSS_BAR) {
            if (!bossBarEnabled) return;
            context = "bossbar";
            prefetchRemote = false;
        } else if (type == PacketType.Play.Server.CHAT_MESSAGE) {
            // Since 1.19 the player chat packet can be signed. Never rewrite or defer it.
            if (!chatEnabled || event.getServerVersion() == null
                    || event.getServerVersion().isNewerThanOrEquals(ServerVersion.V_1_19)) return;
            prefetchRemote = false;
        } else if (type == PacketType.Play.Server.SYSTEM_CHAT_MESSAGE || type == PacketType.Play.Server.ACTION_BAR) {
            if (!chatEnabled || (type == PacketType.Play.Server.ACTION_BAR && !chatActionbar)) return;
            prefetchRemote = false;
        } else if (type == PacketType.Play.Server.TITLE || type == PacketType.Play.Server.SET_TITLE_TEXT
                || type == PacketType.Play.Server.SET_TITLE_SUBTITLE || type == PacketType.Play.Server.CLEAR_TITLES
                || type == PacketType.Play.Server.SET_TITLE_TIMES) {
            if (!titleEnabled && !subtitleEnabled && !(type == PacketType.Play.Server.TITLE && chatEnabled && chatActionbar)) return;
            prefetchRemote = false;
        } else if (type == PacketType.Play.Server.OPEN_WINDOW) {
            if (!openWindowEnabled && !itemsWindow && !itemsSetSlot) return;
            context = "window";
            prefetchRemote = remoteWindow;
        } else if (type == PacketType.Play.Server.WINDOW_ITEMS) {
            if (!itemsWindow) return;
            context = "item-name";
            prefetchRemote = remoteItems;
        } else if (type == PacketType.Play.Server.SET_SLOT) {
            if (!itemsSetSlot) return;
            context = "item-name";
            prefetchRemote = remoteItems;
        } else if (type == PacketType.Play.Server.ENTITY_EQUIPMENT) {
            if (!itemsEquipment) return;
            context = "item-name";
            prefetchRemote = remoteItems;
        } else if (type == PacketType.Play.Server.SCOREBOARD_OBJECTIVE
                || type == PacketType.Play.Server.UPDATE_SCORE || type == PacketType.Play.Server.TEAMS
                || type == PacketType.Play.Server.RESET_SCORE) {
            context = "scoreboard";
            if (!scoreboardObjective && !scoreboardScore && !scoreboardTeam) return;
            if (type == PacketType.Play.Server.TEAMS && !scoreboardTeam && !scoreboardScore) return;
            if ((type == PacketType.Play.Server.UPDATE_SCORE || type == PacketType.Play.Server.RESET_SCORE) && !scoreboardScore) return;
            prefetchRemote = false;
        } else if (type == PacketType.Play.Server.ENTITY_METADATA || type == PacketType.Play.Server.SPAWN_LIVING_ENTITY) {
            if (!entityNameEnabled) return;
            context = "entity";
            prefetchRemote = false;
        } else {
            if (entityNameEnabled && (type == PacketType.Play.Server.DESTROY_ENTITIES
                    || type == PacketType.Play.Server.SPAWN_ENTITY || type == PacketType.Play.Server.SPAWN_PLAYER
                    || type == PacketType.Play.Server.SPAWN_PAINTING || type == PacketType.Play.Server.SPAWN_EXPERIENCE_ORB
                    || type == PacketType.Play.Server.SPAWN_WEATHER_ENTITY)) {
                try { trackEntities(event, type); }
                finally { event.setLastUsedWrapper(previous); }
            }
            return;
        }

        Object rawPlayer = event.getPlayer();
        if (!(rawPlayer instanceof Player)) return;
        Player player = (Player) rawPlayer;
        String targetLocale = languageManager.getPlayerLocale(player.getUniqueId());
        Function<String, String> localizer = localizer(targetLocale, false, prefetchRemote);

        boolean changed = false;
        try (TranslationService.Scope scope = translationService.scope(player.getUniqueId(), context)) {
            if (type == PacketType.Play.Server.CHAT_MESSAGE) {
                WrapperPlayServerChatMessage wrapper = new WrapperPlayServerChatMessage(event);
                // 聊天内容不写入 temp.yml 长期缓存（量太大且基本不会重复）
                Function<String, String> chatLocalizer = localizer(targetLocale, false, prefetchRemote, false);
                ChatMessage message = wrapper.getMessage();
                if (message != null && message.getType() == ChatTypes.GAME_INFO) {
                    // actionbar 是可覆盖的 HUD 状态：先按词典/原文发包，远端译文回来后再覆盖
                    scope.context("actionbar");
                    long sequence = bumpSequence(player, OVERLAY_ACTION_BAR);
                    Component original = message.getChatContent();
                    changed = handleChat(wrapper, chatLocalizer, targetLocale);
                    if (chatActionbar && remoteChat && original != null) {
                        overlayActionBar(player, wrapper.getSerializers(), message, original, targetLocale, sequence);
                    }
                } else {
                    if (message == null) return;
                    ClientVersion version = wrapper.getClientVersion();
                    changed = handleOrderedChat(event, player, wrapper, message.getChatContentJson(version),
                            targetLocale, value -> message.setChatContentJson(version, value));
                    if (event.isCancelled()) return;
                }
            } else if (type == PacketType.Play.Server.SYSTEM_CHAT_MESSAGE) {
                WrapperPlayServerSystemChatMessage wrapper = new WrapperPlayServerSystemChatMessage(event);
                if (wrapper.isOverlay() || wrapper.getType() == ChatTypes.GAME_INFO) {
                    if (chatActionbar) {
                        changed = handleHud(player, wrapper, wrapper.getMessage(), targetLocale, OVERLAY_ACTION_BAR,
                                wrapper::setMessage, WrapperPlayServerActionBar::new);
                    }
                } else {
                    changed = handleOrderedChat(event, player, wrapper, wrapper.getMessageJson(), targetLocale,
                            wrapper::setMessageJson);
                    if (event.isCancelled()) return;
                }
            } else if (type == PacketType.Play.Server.ACTION_BAR) {
                WrapperPlayServerActionBar wrapper = new WrapperPlayServerActionBar(event);
                changed = handleHud(player, wrapper, wrapper.getActionBarText(), targetLocale, OVERLAY_ACTION_BAR,
                        wrapper::setActionBarText, WrapperPlayServerActionBar::new);
            } else if (type == PacketType.Play.Server.SET_TITLE_TEXT) {
                if (!titleEnabled) return;
                WrapperPlayServerSetTitleText wrapper = new WrapperPlayServerSetTitleText(event);
                changed = handleHud(player, wrapper, wrapper.getTitle(), targetLocale, OVERLAY_TITLE,
                        wrapper::setTitle, WrapperPlayServerSetTitleText::new);
            } else if (type == PacketType.Play.Server.SET_TITLE_SUBTITLE) {
                if (!subtitleEnabled) return;
                WrapperPlayServerSetTitleSubtitle wrapper = new WrapperPlayServerSetTitleSubtitle(event);
                changed = handleHud(player, wrapper, wrapper.getSubtitle(), targetLocale, OVERLAY_SUBTITLE,
                        wrapper::setSubtitle, WrapperPlayServerSetTitleSubtitle::new);
            } else if (type == PacketType.Play.Server.CLEAR_TITLES || type == PacketType.Play.Server.SET_TITLE_TIMES) {
                invalidateTitleOverlays(player);
                return;
            } else if (type == PacketType.Play.Server.TITLE) {
                WrapperPlayServerTitle wrapper = new WrapperPlayServerTitle(event);
                WrapperPlayServerTitle.TitleAction action = wrapper.getAction();
                if (action == WrapperPlayServerTitle.TitleAction.SET_TITLE) {
                    scope.context("title");
                    long sequence = bumpSequence(player, OVERLAY_TITLE);
                    Component original = wrapper.getTitle();
                    changed = handleTitle(wrapper, localizer);
                    if (titleEnabled && remoteTitle && original != null) {
                        overlayTitle(player, wrapper.getSerializers(), action, original, targetLocale, sequence);
                    }
                } else if (action == WrapperPlayServerTitle.TitleAction.SET_SUBTITLE) {
                    scope.context("subtitle");
                    long sequence = bumpSequence(player, OVERLAY_SUBTITLE);
                    Component original = wrapper.getSubtitle();
                    changed = handleTitle(wrapper, localizer);
                    if (subtitleEnabled && remoteTitle && original != null) {
                        overlayTitle(player, wrapper.getSerializers(), action, original, targetLocale, sequence);
                    }
                } else if (action == WrapperPlayServerTitle.TitleAction.SET_ACTION_BAR) {
                    if (!chatEnabled || !chatActionbar) return;
                    changed = handleHud(player, wrapper, wrapper.getActionBar(), targetLocale, OVERLAY_ACTION_BAR,
                            wrapper::setActionBar, translated -> new WrapperPlayServerTitle(action, null, null, translated, 0, 0, 0));
                } else {
                    // 时间/隐藏/重置：让还在翻译中的旧标题译文失效，避免串到下一段标题上
                    invalidateTitleOverlays(player);
                    changed = handleTitle(wrapper, localizer);
                }
            } else if (type == PacketType.Play.Server.OPEN_WINDOW) {
                PlayerUiState session = state(player);
                session.window.reset(-1);
                WrapperPlayServerOpenWindow window = new WrapperPlayServerOpenWindow(event);
                WindowState.Ticket ticket = session.window.reset(window.getContainerId(), targetLocale);
                try (TranslationService.Scope viewing = translationService.viewing(ticket.token)) {
                    changed = handleOpenWindow(window, TextComponents.contextual(
                            translationService, targetLocale, knownTitleLocalizer(targetLocale, localizer)));
                }
            } else if (type == PacketType.Play.Server.WINDOW_ITEMS) {
                WrapperPlayServerWindowItems items = new WrapperPlayServerWindowItems(event);
                ItemLookup lookup = new ItemLookup(player, targetLocale, localizer, items.getWindowId(), -1);
                try (TranslationService.Scope viewing = lookup.viewing()) {
                    List<ItemStack> contents = items.getItems();
                    if (contents != null) {
                        int index = 0;
                        for (ItemStack item : contents) {
                            lookup.slot = index++;
                            changed |= translateItem(items, item, lookup, targetLocale);
                        }
                    }
                }
            } else if (type == PacketType.Play.Server.SET_SLOT) {
                WrapperPlayServerSetSlot slot = new WrapperPlayServerSetSlot(event);
                ItemLookup lookup = new ItemLookup(player, targetLocale, localizer, slot.getWindowId(),
                        slot.getSlot() < 0 ? -2 : slot.getSlot());
                try (TranslationService.Scope viewing = lookup.viewing()) {
                    changed = translateItem(slot, slot.getItem(), lookup, targetLocale);
                }
            } else if (type == PacketType.Play.Server.ENTITY_EQUIPMENT) {
                changed = handleEquipment(new WrapperPlayServerEntityEquipment(event), new ItemLookup(localizer), targetLocale);
            } else if (type == PacketType.Play.Server.SCOREBOARD_OBJECTIVE) {
                changed = handleScoreboardObjective(new WrapperPlayServerScoreboardObjective(event),
                        boardLocalizer(player, state(player), targetLocale, remoteScoreboard, true), player);
            } else if (type == PacketType.Play.Server.UPDATE_SCORE) {
                WrapperPlayServerUpdateScore score = new WrapperPlayServerUpdateScore(event);
                Function<String, String> board = boardLocalizer(player, targetLocale);
                changed = event.getServerVersion() != null && event.getServerVersion().isNewerThanOrEquals(ServerVersion.V_1_20_3)
                        ? handleModernScore(score, board, player) : handleScoreboardScore(score, board, player);
            } else if (type == PacketType.Play.Server.RESET_SCORE) {
                WrapperPlayServerResetScore reset = new WrapperPlayServerResetScore(event);
                removeScores(player, reset.getTargetName(), reset.getObjective());
            } else if (type == PacketType.Play.Server.TEAMS) {
                changed = handleScoreboardTeam(new WrapperPlayServerTeams(event), boardLocalizer(player, targetLocale), player);
            } else if (type == PacketType.Play.Server.PLAYER_LIST_HEADER_AND_FOOTER) {
                changed = handleTab(new WrapperPlayServerPlayerListHeaderAndFooter(event), player, targetLocale);
            } else if (type == PacketType.Play.Server.BOSS_BAR) {
                changed = handleBar(new WrapperPlayServerBossBar(event), player, targetLocale);
            } else if (type == PacketType.Play.Server.ENTITY_METADATA) {
                WrapperPlayServerEntityMetadata packet = new WrapperPlayServerEntityMetadata(event);
                changed = handleNames(packet, packet.getEntityId(), packet.getEntityMetadata(), packet::setEntityMetadata,
                        player, targetLocale);
            } else if (type == PacketType.Play.Server.SPAWN_LIVING_ENTITY) {
                WrapperPlayServerSpawnLivingEntity packet = new WrapperPlayServerSpawnLivingEntity(event);
                state(player).displays.spawn(packet.getEntityId(), false);
                changed = handleNames(packet, packet.getEntityId(), packet.getEntityMetadata(), packet::setEntityMetadata,
                        player, targetLocale);
            }
        } catch (Throwable e) {
            if (debug) plugin.getLogger().warning("发包处理异常: " + e.getMessage());
            event.setLastUsedWrapper(previous);
            return;
        }

        if (changed) event.markForReEncode(true);
        else event.setLastUsedWrapper(previous);
    }

    private static final class ViewsSnapshot implements Views {
        final Map<UUID, PlayerUiState> players = new HashMap<>();
    }

    @Override public Views snapshotViews() {
        ViewsSnapshot snapshot = new ViewsSnapshot();
        uiStates.forEach((id, state) -> {
            synchronized (state) {
                PlayerUiState copy = new PlayerUiState();
                copy.board = state.board;
                for (ObjectiveState original : state.objectives.values()) {
                    ObjectiveState objective = new ObjectiveState(original.name, original.display, original.renderType, original.format);
                    objective.sent = original.sent;
                    copy.objectives.put(objective.name, objective);
                }
                copy.scores.putAll(state.scores);
                copy.window.reset(state.window.window());
                copy.displays = state.displays.snapshot(true, true, true);
                for (TeamState team : state.teams.values()) {
                    TeamState next = new TeamState(team.name, team.display, team.prefix, team.suffix,
                            team.visibility, team.collision, team.color, team.optionData, new ArrayList<>(team.rawPlayers));
                    next.sent = team.sent.clone();
                    copy.teams.put(team.name, next);
                }
                snapshot.players.put(id, copy);
            }
        });
        return snapshot;
    }

    @Override public void restoreViews(Views views) {
        if (!(views instanceof ViewsSnapshot)) return;
        ((ViewsSnapshot) views).players.forEach((id, state) -> {
            if (plugin.getServer().getPlayer(id) == null) return;
            if (state.board != COMPONENTS && state.board != LONG_ENTRIES) state.board = legacyLayout;
            if (!scoreboardObjective) state.objectives.clear();
            if (!scoreboardScore) state.scores.clear();
            if (!scoreboardScore && !scoreboardTeam) state.teams.clear();
            if (!tabEnabled || !bossBarEnabled || !entityNameEnabled) {
                state.displays = state.displays.snapshot(tabEnabled, bossBarEnabled, entityNameEnabled);
            }
            uiStates.putIfAbsent(id, state);
        });
    }

    public void shutdown() {
        payloads.close();

        if (listener != null) {
            try { PacketEvents.getAPI().getEventManager().unregisterListener(listener); } catch (RuntimeException | LinkageError ignored) {}
            listener = null;
        }
        if (receiveListener != null) {
            try { PacketEvents.getAPI().getEventManager().unregisterListener(receiveListener); } catch (RuntimeException | LinkageError ignored) {}
            receiveListener = null;
        }
        deferredExecutor.shutdownNow();
        // /cpi18n reload must not silently drop chat packets we have already cancelled.
        if (plugin.isEnabled() && Bukkit.isPrimaryThread()) {
            uiStates.forEach((id, state) -> {
                Player player = plugin.getServer().getPlayer(id);
                if (player == null || !player.isOnline()) return;
                synchronized (state.chat) {
                    while (!state.chat.isEmpty()) {
                        DeferredPacket pending = state.chat.removeFirst();
                        try {
                            PacketEvents.getAPI().getPlayerManager().sendPacketSilently(player, pending.packet);
                        } catch (RuntimeException | LinkageError failure) {
                            if (debug) plugin.getLogger().warning("重载时转发聊天失败: " + failure);
                        }
                    }
                }
            });
        }
        uiStates.values().forEach(state -> state.window.close());
        uiStates.clear();
    }

    private boolean handleChat(WrapperPlayServerChatMessage wrapper, Function<String, String> localizer, String targetLocale) {
        if (!chatEnabled) return false;
        ChatMessage message = wrapper.getMessage();
        if (message == null) return false;

        ChatType position = message.getType();
        // 不按 CHAT 位置直接跳过：部分核心/插件把击杀、经验等广播也发在 CHAT 位置。
        // 真正的玩家聊天由 PlayerListener 记录，下面用 containsPlayerText 整条跳过。
        if (position == ChatTypes.GAME_INFO && !chatActionbar) return false;

        ClientVersion version = wrapper.getClientVersion();
        String json;
        try {
            json = message.getChatContentJson(version);
        } catch (Exception throwable) {
            return false;
        }

        return translateChatJson(json, localizer, targetLocale, value -> message.setChatContentJson(version, value));
    }

    private boolean translateChatJson(String json, Function<String, String> localizer, String targetLocale,
                                      Consumer<String> update) {
        TextComponents.Message message = new TextComponents.Message(json);
        if (json == null || translationService.isPlayerMessage(message)) return false;
        boolean mixed = targetLocale.startsWith("zh") && message.any(TextComponents::containsHan);
        return updateChat(message, json, targetLocale, mixed ? mixedLocalizer(localizer, targetLocale)
                : localizer, update);
    }

    private boolean handleOrderedChat(PacketSendEvent event, Player player, PacketWrapper<?> wrapper,
                                      String json, String locale, Consumer<String> update) {
        TextComponents.Message message = new TextComponents.Message(json);
        boolean skip = json == null || translationService.isPlayerMessage(message);
        boolean mixed = !skip && locale.startsWith("zh") && message.any(TextComponents::containsHan);
        // Immediate mode: parse and translate once. The original packet is never cancelled for HTTP.
        if (!remoteChat || chatWaitMillis == 0) {
            if (skip) return false;
            Function<String, String> immediate = text -> languageManager.localizeChat(text, locale, remoteChat ? deferredExecutor : null);
            return updateChat(message, json, locale, mixed ? mixedLocalizer(immediate, locale) : immediate, update);
        }
        // Even a cache hit must not pass a pending message from the same connection.
        if (defer(player, wrapper, skip ? null : pendingTranslations(message, locale, mixed, false, new ArrayList<>()), skip)) {
            event.setCancelled(true);
            return false;
        }
        if (skip) return false;
        Function<String, String> local = dictionaryLocalizer(locale);
        return updateChat(message, json, locale, mixed ? mixedLocalizer(local, locale) : local, update);
    }

    private boolean updateChat(TextComponents.Message message, String json, String locale, Function<String, String> localizer,
                                      Consumer<String> update) {
        String translated = message.translate(TextComponents.contextual(translationService, locale, localizer));
        if (translated != null && !translated.equals(json)) {
            update.accept(translated);
            return true;
        }
        return false;
    }

    private Function<String, String> dictionaryLocalizer(final String targetLocale) {
        // 聊天内容不进长期缓存
        return text -> languageManager.localize(text, targetLocale, false);
    }

    private Function<String, String> mixedLocalizer(Function<String, String> base, String locale) {
        return text -> {
            if (text == null || text.isEmpty()) return text;
            if (TextComponents.containsHan(text)) return translationService.translateMixedLocal(text, locale);
            return isLowercaseLiteral(text) || isUppercaseLabel(text)
                    ? translationService.translateCustomLiteral(text, locale) : base.apply(text);
        };
    }

    private static boolean isLowercaseLiteral(String text) {
        String value = text.trim();
        if (value.isEmpty()) return false;
        boolean hasLetter = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isWhitespace(c)) return false;
            if (Character.isLetter(c)) {
                hasLetter = true;
                if (Character.isUpperCase(c)) return false;
            }
        }
        return hasLetter;
    }

    private static boolean isUppercaseLabel(String text) {
        int letters = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isLetter(c)) continue;
            if (c >= 128 || Character.isLowerCase(c)) return false;
            letters++;
        }
        return letters >= 2;
    }

    private boolean handleTitle(WrapperPlayServerTitle wrapper, Function<String, String> localizer) {
        WrapperPlayServerTitle.TitleAction action = wrapper.getAction();
        if (action == WrapperPlayServerTitle.TitleAction.SET_TITLE) {
            if (!titleEnabled) return false;
            Component translated = translateComponent(wrapper, wrapper.getTitle(), localizer);
            if (translated != null) {
                wrapper.setTitle(translated);
                return true;
            }
        } else if (action == WrapperPlayServerTitle.TitleAction.SET_SUBTITLE) {
            if (!subtitleEnabled) return false;
            Component translated = translateComponent(wrapper, wrapper.getSubtitle(), localizer);
            if (translated != null) {
                wrapper.setSubtitle(limitSubtitle(wrapper, translated));
                return true;
            }
        }
        return false;
    }

    /**
     * 限制字幕翻译的长度：尽量 64 字以内，最高 96 字。
     * 只截断文本节点，保留颜色/样式等组件结构；处理失败时返回原组件。
     */
    private Component limitSubtitle(PacketWrapper<?> holder, Component component) {
        try {
            String json = holder.getSerializers().asJson(component);
            String limited = TextComponents.limitSubtitle(json, LIMIT_SUBTITLE_SOFT, LIMIT_SUBTITLE_HARD);
            if (limited == null || limited.equals(json)) return component;
            Component result = holder.getSerializers().fromJson(limited);
            return result == null ? component : result;
        } catch (Throwable throwable) {
            return component;
        }
    }

    private CompletableFuture<Void> pendingTranslations(TextComponents.Message message, String locale, boolean mixed,
                                                         boolean persist, List<CompletableFuture<Void>> jobs) {
        if (message.hasTemplate(translationService, locale)) return null;
        // Visit the same trimmed lines as the final send. Never submit player text or mixed-node literals.
        message.translate(value -> {
            if (!value.startsWith("i18n:") && !(mixed && (TextComponents.containsHan(value)
                    || isLowercaseLiteral(value) || isUppercaseLabel(value)))) {
                CompletableFuture<Void> job = translationService.warmAsync(value, locale, persist, deferredExecutor);
                if (!job.isDone() || TranslationService.hasNewResult(job)) jobs.add(job);
            }
            return value;
        });
        if (jobs.isEmpty()) return null;
        return jobs.size() == 1 ? jobs.get(0) : CompletableFuture.allOf(jobs.toArray(new CompletableFuture<?>[0]));
    }

    /*
     * ==================== HUD 覆盖（先发原包，译好后覆盖） ====================
     */

    /** 同一类 HUD 文本每来一条新包就自增序号，旧译文只能覆盖到对应序号的显示。 */
    private long bumpSequence(Player player, int kind) {
        PlayerUiState state = state(player);
        synchronized (state) {
            if (kind == OVERLAY_TITLE) return ++state.titleSequence;
            if (kind == OVERLAY_SUBTITLE) return ++state.subtitleSequence;
            return ++state.actionBarSequence;
        }
    }

    private long currentSequence(Player player, int kind) {
        PlayerUiState state = uiStates.get(player.getUniqueId());
        if (state == null) return -1L;
        synchronized (state) {
            if (kind == OVERLAY_TITLE) return state.titleSequence;
            if (kind == OVERLAY_SUBTITLE) return state.subtitleSequence;
            return state.actionBarSequence;
        }
    }

    /** 时间/隐藏/重置包会让还没发出去的旧标题译文失效。 */
    private void invalidateTitleOverlays(Player player) {
        PlayerUiState state = state(player);
        synchronized (state) {
            state.titleSequence++;
            state.subtitleSequence++;
        }
    }

    /** Split HUD packets use their own wire types. Never retain the event or its buffer for a later overlay. */
    private boolean handleHud(Player player, PacketWrapper<?> wrapper, Component original, String locale, int kind,
                              Consumer<Component> update, Function<Component, PacketWrapper<?>> overlay) {
        try (TranslationService.Scope ignored = translationService.nested(HUD[kind])) {
            return updateHud(player, wrapper, original, locale, kind, update, overlay);
        }
    }

    private boolean updateHud(Player player, PacketWrapper<?> wrapper, Component original, String locale, int kind,
                              Consumer<Component> update, Function<Component, PacketWrapper<?>> overlay) {
        long sequence = bumpSequence(player, kind);
        if (original == null) return false;
        boolean actionBar = kind == OVERLAY_ACTION_BAR;
        boolean remote = actionBar ? remoteChat : remoteTitle;
        String json = wrapper.getSerializers().asJson(original);
        if (actionBar && translationService.isPlayerMessage(new TextComponents.Message(json))) return false;
        Component translated = translateComponent(wrapper, original, localizer(locale, false, false, !actionBar));
        if (translated != null) {
            update.accept(kind == OVERLAY_SUBTITLE ? limitSubtitle(wrapper, translated) : translated);
        }
        if (remote) {
            overlayHud(player, wrapper.getSerializers(), original, locale, kind, sequence, overlay);
        }
        return translated != null;
    }

    private void overlayTitle(Player player, AdventureSerializer serializer, WrapperPlayServerTitle.TitleAction action,
                              Component original, String locale, long sequence) {
        int kind = action == WrapperPlayServerTitle.TitleAction.SET_TITLE ? OVERLAY_TITLE : OVERLAY_SUBTITLE;
        overlayHud(player, serializer, original, locale, kind, sequence, translated ->
                new WrapperPlayServerTitle(action, kind == OVERLAY_TITLE ? translated : null,
                        kind == OVERLAY_SUBTITLE ? translated : null, null, 0, 0, 0));
    }

    private void overlayActionBar(Player player, AdventureSerializer serializer, ChatMessage message,
                                  Component original, String locale, long sequence) {
        overlayHud(player, serializer, original, locale, OVERLAY_ACTION_BAR, sequence, translated -> {
            message.setChatContent(translated);
            return new WrapperPlayServerChatMessage(message);
        });
    }

    private void overlayHud(Player player, AdventureSerializer serializer, Component original, String locale,
                            int kind, long sequence, Function<Component, PacketWrapper<?>> packet) {
        if (deferredExecutor.isShutdown()) return;
        UUID id = player.getUniqueId();
        PlayerUiState session = uiStates.get(id);
        if (session == null) return;
        String json = serializer.asJson(original);
        TextComponents.Message message = new TextComponents.Message(json);
        boolean persist = kind != OVERLAY_ACTION_BAR;
        if (!persist && translationService.isPlayerMessage(message)) return;
        // Reuse the same pending request for all viewers. Never occupy a second worker waiting for the first.
        long deadline = System.nanoTime() + overlayLifetime[kind];
        List<CompletableFuture<Void>> jobs = new ArrayList<>();
        CompletableFuture<Void> ready = pendingTranslations(message, locale, false, persist, jobs);
        if (ready == null || overlayLifetime[kind] == 0) return;
        ready.thenRun(() -> {
            if (System.nanoTime() - deadline >= 0 || !active(id, session)
                    || currentSequence(player, kind) != sequence || jobs.stream().noneMatch(TranslationService::hasNewResult)) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!active(id, session) || !player.isOnline()
                        || System.nanoTime() - deadline >= 0 || currentSequence(player, kind) != sequence
                        || !locale.equals(languageManager.getPlayerLocale(id))) return;
                try (TranslationService.Scope ignored = translationService.scope(id, HUD[kind])) {
                    String translated = message.translate(localizer(locale, false, false, persist));
                    if (translated == null || translated.equals(json)) return;
                    if (kind == OVERLAY_SUBTITLE) {
                        translated = TextComponents.limitSubtitle(translated, LIMIT_SUBTITLE_SOFT, LIMIT_SUBTITLE_HARD);
                    }
                    User user = PacketEvents.getAPI().getPlayerManager().getUser(player);
                    if (user == null || user.getChannel() == null) return;
                    PacketWrapper<?> update = packet.apply(serializer.fromJson(translated));
                    ChannelHelper.runInEventLoop(user.getChannel(), () -> {
                        if (!active(id, session) || !ChannelHelper.isOpen(user.getChannel())
                                || user.getEncoderState() != ConnectionState.PLAY || System.nanoTime() - deadline >= 0
                                || currentSequence(player, kind) != sequence || !locale.equals(languageManager.getPlayerLocale(id))) return;
                        user.sendPacketSilently(update);
                    });
                } catch (RuntimeException | LinkageError error) {
                    if (debug) plugin.getLogger().warning("HUD 翻译更新失败: " + error);
                }
            });
        });
    }

    /** One ordered queue per connection. Never wait on an HTTP future or mutate a packet from a worker. */
    private boolean defer(Player player, PacketWrapper<?> packet, CompletableFuture<Void> ready, boolean passthrough) {
        if (chatWaitMillis == 0 || deferredExecutor.isShutdown()) return false;
        PlayerUiState session = state(player);
        synchronized (session.chat) {
            if (deferredExecutor.isShutdown() || uiStates.get(player.getUniqueId()) != session) return false;
            if (session.chat.isEmpty()) {
                if (ready == null || ready.isDone()) return false;
                try {
                    Bukkit.getScheduler().runTask(plugin, () -> drainDeferred(player, session));
                } catch (RuntimeException stopped) {
                    return false;
                }
            }
            // At the hard limit, forward the oldest original instead of letting the newest jump the queue.
            if (session.chat.size() >= MAX_DEFERRED_PER_PLAYER * 4) {
                sendDeferred(player, session.chat.removeFirst());
            }
            packet.setBuffer(null);
            session.chat.addLast(new DeferredPacket(packet, ready, chatWaitMillis, passthrough));
            return true;
        }
    }

    private void drainDeferred(Player player, PlayerUiState session) {
        UUID id = player.getUniqueId();
        if (uiStates.get(id) != session || !player.isOnline() || deferredExecutor.isShutdown()) return;
        String locale = languageManager.getPlayerLocale(id);
        boolean flush = false;
        Function<String,String> local = localizer(locale, false, false, false);
        for (int count = 0; count < MAX_DEFERRED_PER_PLAYER; count++) {
            // Serialize each send with the hard-limit path, never a network wait or the whole batch.
            synchronized (session.chat) {
                DeferredPacket item = session.chat.peekFirst();
                if (item == null) return;
                flush |= session.chat.size() >= MAX_DEFERRED_PER_PLAYER;
                if (!flush && item.ready != null && !item.ready.isDone() && System.nanoTime() - item.deadline < 0) break;
                session.chat.removeFirst();
                try (TranslationService.Scope ignored = translationService.scope(id, "chat")) {
                    if (!item.passthrough) translateDeferred(item.packet, locale, local);
                } catch (RuntimeException | LinkageError error) {
                    if (debug) plugin.getLogger().warning("延迟聊天翻译失败: " + error);
                }
                sendDeferred(player, item);
                if (session.chat.isEmpty()) return;
            }
        }
        Bukkit.getScheduler().runTask(plugin, () -> drainDeferred(player, session));
    }

    private void sendDeferred(Player player, DeferredPacket item) {
        try {
            PacketEvents.getAPI().getPlayerManager().sendPacketSilently(player, item.packet);
        } catch (RuntimeException | LinkageError error) {
            if (debug) plugin.getLogger().warning("延迟聊天发送失败: " + error);
        }
    }

    private void translateDeferred(PacketWrapper<?> packet, String locale, Function<String, String> localizer) {
        if (packet instanceof WrapperPlayServerChatMessage) {
            handleChat((WrapperPlayServerChatMessage) packet, localizer, locale);
        } else if (packet instanceof WrapperPlayServerSystemChatMessage) {
            WrapperPlayServerSystemChatMessage system = (WrapperPlayServerSystemChatMessage) packet;
            translateChatJson(system.getMessageJson(), localizer, locale, system::setMessageJson);
        }
    }

    private boolean handleOpenWindow(WrapperPlayServerOpenWindow wrapper, Function<String, String> localizer) {
        if (!openWindowEnabled) return false;
        Component translated = translateComponent(wrapper, wrapper.getTitle(), localizer);
        if (translated != null) {
            wrapper.setTitle(translated);
            return true;
        }
        return false;
    }

    private void windowClosed(Object recipient, int window) {
        if (!(recipient instanceof Player)) return;
        PlayerUiState session = uiStates.get(((Player) recipient).getUniqueId());
        if (session != null) session.window.closeWindow(window);
    }

    private boolean active(UUID id, PlayerUiState session) {
        return plugin.getTranslationService() == translationService && !deferredExecutor.isShutdown()
                && uiStates.get(id) == session;
    }

    private void refreshInventory(Player player, PlayerUiState session) {
        WindowState.Ticket ticket = session.window.refresh(languageManager.getPlayerLocale(player.getUniqueId()));
        refreshInventory(player, session, ticket, false);
    }

    /** Main thread only. Do not reopen menus or replay an old title, cursor, item list or state ID. */
    private void refreshInventory(Player player, PlayerUiState session, WindowState.Ticket ticket, boolean remote) {
        if (!session.window.begin(ticket, remote)) return;
        try {
            UUID id = player.getUniqueId();
            if (!active(id, session) || !player.isOnline()
                    || !ticket.locale.equals(languageManager.getPlayerLocale(id))
                    || NmsAccess.containerSlotCount(player, ticket.window) <= 0) return;
            org.bukkit.inventory.ItemStack cursor = player.getItemOnCursor();
            if (cursor != null && cursor.getType() != org.bukkit.Material.AIR) return;
            if (active(id, session) && session.window.current(ticket)) player.updateInventory();
        } catch (RuntimeException | LinkageError failure) {
            if (debug) plugin.getLogger().warning("Inventory refresh unavailable: " + failure);
        } finally {
            session.window.end(ticket);
        }
    }

    private void watchItem(UUID id, PlayerUiState session, WindowState.Ticket ticket, int slot, CompletableFuture<Void> job) {
        if (!session.window.watch(ticket, job, slot)) return;
        job.whenComplete((result, error) -> {
            WindowState.Ticket ready = session.window.complete(job, error == null && TranslationService.hasNewResult(job));
            if (ready == null || !active(id, session)) return;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!active(id, session) || !session.window.current(ready)) return;
                Player player = plugin.getServer().getPlayer(id);
                if (player != null) refreshInventory(player, session, ready, true);
            }, session.window.delayTicks());
        });
    }

    private static final class ItemText {
        String result;
        CompletableFuture<Void> job;
    }

    /** Packet-local only. Identical GUI buttons share lookups, but never between name and lore scopes.
     * The completion callback captures IDs and a ticket, not this packet's memo or an ItemStack. */
    private final class ItemLookup {
        final Function<String,String> name, lore;
        private WindowState.Ticket ticket;
        private int slot;

        ItemLookup(Function<String,String> fallback) {
            name = lore = fallback;
        }

        ItemLookup(Player player, String locale, Function<String,String> fallback, int window, int slot) {
            this.slot = slot;
            if (!remoteItems || window <= 0) {
                name = lore = fallback;
                return;
            }
            UUID id = player.getUniqueId();
            PlayerUiState session = uiStates.get(id);
            if (session != null && slot >= -1 && active(id, session) && locale.equals(languageManager.getPlayerLocale(id))) {
                ticket = session.window.items(window, locale);
            }
            // A late packet must not recreate a view or submit unscoped remote work.
            if (ticket == null) {
                name = lore = localizer(locale, false, false);
                return;
            }
            if (session.window.refreshing(ticket)) {
                name = lore = localizer(locale, false, false);
                return;
            }
            session.window.replace(ticket, slot);
            name = lookup(id, session, locale);
            lore = slot == -1 ? lookup(id, session, locale) : name;
        }

        TranslationService.Scope viewing() {
            return ticket == null ? null : translationService.viewing(ticket.token);
        }

        private Function<String,String> lookup(UUID id, PlayerUiState session, String locale) {
            Map<String, ItemText> memo = slot == -1 ? new HashMap<>() : null;
            return TextComponents.contextual(translationService, locale, text -> {
                ItemText value = memo == null ? null : memo.get(text);
                if (value == null) {
                    if (!session.window.current(ticket)) return languageManager.localize(text, locale);
                    ItemText found = new ItemText();
                    found.result = languageManager.localizeItem(text, locale, refreshItems ? job -> found.job = job : null);
                    if (memo != null && memo.size() < 512) memo.put(text, found);
                    value = found;
                }
                if (value.job != null) watchItem(id, session, ticket, slot, value.job);
                return value.result;
            });
        }
    }

    private boolean handleEquipment(WrapperPlayServerEntityEquipment wrapper, ItemLookup localizer, String locale) {
        if (!itemsEquipment) return false;
        List<Equipment> equipment = wrapper.getEquipment();
        if (equipment == null || equipment.isEmpty()) return false;
        boolean changed = false;
        for (Equipment piece : equipment) {
            changed |= translateItem(wrapper, piece.getItem(), localizer, locale);
        }
        return changed;
    }

    /** From 1.20.5 the display name and lore are components. Keep all unrelated component patches intact. */
    private boolean translateItemComponents(PacketWrapper<?> holder, ItemStack item, ItemLookup localizer, String locale) {
        if (!item.hasComponentPatches()) return false;
        Component name = item.getComponentOr(ComponentTypes.CUSTOM_NAME, null);
        Component translated = translateComponent(holder, name, localizer.name);
        ItemLore lore = item.getComponentOr(ComponentTypes.LORE, null);
        List<Component> changedLines = null;
        if (lore != null && !lore.getLines().isEmpty()) {
            AdventureSerializer serializer = holder.getSerializers();
            List<Component> lines = lore.getLines();
            List<String> raw = new ArrayList<>(lines.size());
            for (Component line : lines) raw.add(serializer.asJson(line));
            List<String> rendered = translateLore(raw, localizer.lore, locale);
            if (!raw.equals(rendered)) {
                changedLines = new ArrayList<>(rendered.size());
                for (int i = 0; i < rendered.size(); i++) {
                    String value = rendered.get(i);
                    Component line = i < raw.size() && raw.get(i).equals(value) ? lines.get(i) : serializer.fromJson(value);
                    if (line == null) { changedLines = null; break; }
                    changedLines.add(line);
                }
            }
        }
        if (translated != null) item.setComponent(ComponentTypes.CUSTOM_NAME, translated);
        if (changedLines != null) item.setComponent(ComponentTypes.LORE, new ItemLore(changedLines));
        return translated != null || changedLines != null;
    }

    private boolean translateItem(PacketWrapper<?> wrapper, ItemStack item, ItemLookup localizer, String locale) {
        if (item == null || item.isEmpty()) return false;
        // Use the server packet format even for clients connected through a protocol translator.
        if (wrapper.getServerVersion().isNewerThanOrEquals(ServerVersion.V_1_20_5)) {
            return translateItemComponents(wrapper, item, localizer, locale);
        }
        NBTCompound tag = item.getNBT();
        if (tag == null) return false;
        NBTCompound display = tag.getCompoundTagOrNull("display");
        if (display == null) return false;
        NBTString name = display.getStringTagOrNull("Name");
        NBTList<NBTString> lore = display.getTagListOfTypeOrNull("Lore", NBTString.class);
        if (name == null && (lore == null || lore.size() == 0)) return false;
        boolean changed = false;
        if (name != null) {
            String original = name.getValue();
            String translated = TextComponents.translateJson(original, localizer.name);
            if (translated != null && !translated.equals(original)) {
                display.setTag("Name", new NBTString(translated));
                changed = true;
            }
        }
        if (lore != null && lore.size() > 0) {
            List<String> raw = new ArrayList<>(lore.size());
            for (int i = 0; i < lore.size(); i++) {
                NBTString line = lore.getTag(i);
                if (line == null) return changed;
                raw.add(line.getValue());
            }
            List<String> rendered = translateLore(raw, localizer.lore, locale);
            if (!raw.equals(rendered)) {
                NBTList<NBTString> replacement = NBTList.createStringList();
                for (String line : rendered) replacement.addTag(new NBTString(line));
                display.setTag("Lore", replacement);
                changed = true;
            }
        }
        return changed;
    }

    private List<String> translateLore(List<String> lines, Function<String, String> localizer, String locale) {
        try (TranslationService.Scope ignored = translationService.nested("item-lore")) {
            if (!multilineLore) return LoreLayout.translateLines(lines, localizer);
            return LoreLayout.translate(lines, localizer, loreWidth, text -> languageManager.localize(text, locale));
        }
    }

    private PlayerUiState boardState(Player player, PacketWrapper<?> packet) {
        PlayerUiState state = state(player);
        ServerVersion server = packet.getServerVersion();
        ClientVersion client = packet.getClientVersion();
        boolean components = server != null && client != null && client != ClientVersion.UNKNOWN
                && server.isNewerThanOrEquals(ServerVersion.V_1_13)
                && client.isNewerThanOrEquals(ClientVersion.V_1_13);
        state.board = !components ? legacyLayout : server.isNewerThanOrEquals(ServerVersion.V_1_18)
                && client.isNewerThanOrEquals(ClientVersion.V_1_18) ? LONG_ENTRIES : COMPONENTS;
        return state;
    }

    private boolean handleScoreboardObjective(WrapperPlayServerScoreboardObjective wrapper, Function<String, String> localizer, Player player) {
        // REMOVE usually lacks a display name. Forget the objective and its scores before reading it.
        PlayerUiState state = boardState(player, wrapper);
        if (wrapper.getMode() == WrapperPlayServerScoreboardObjective.ObjectiveMode.REMOVE) {
            synchronized (state) {
                state.objectives.remove(wrapper.getName());
                state.scores.values().removeIf(score -> score.objective.equals(wrapper.getName()));
            }
            return false;
        }
        if (!scoreboardObjective) return false;
        if (wrapper.getDisplayName() == null) {
            synchronized (state) { state.objectives.remove(wrapper.getName()); }
            return false;
        }
        String original = readField(state.board, wrapper.getSerializers(), LegacyComponent.wrapOrEmpty(wrapper.getDisplayName()));
        ObjectiveState objective = new ObjectiveState(wrapper.getName(), original, wrapper.getRenderType(), wrapper.getScoreFormat());
        synchronized (state) {
            state.objectives.put(wrapper.getName(), objective);
        }
        String translated = renderField(state.board, original, localizer);
        if (original.equals(translated)) return false;
        wrapper.setDisplayName(writeField(state.board, wrapper.getSerializers(), translated).getComponent());
        synchronized (state) { objective.sent = translated; }
        return true;
    }

    private void removeScores(Player player, String entry, String objective) {
        PlayerUiState state = uiStates.get(player.getUniqueId());
        if (state == null) return;
        List<ScoreState> removed = new ArrayList<>();
        synchronized (state) {
            Iterator<ScoreState> rows = state.scores.values().iterator();
            while (rows.hasNext()) {
                ScoreState score = rows.next();
                if (!score.entry.equals(entry)) continue;
                if (objective != null && !objective.isEmpty() && !objective.equals(score.objective)) continue;
                if (!entry.equals(score.sentEntry)) removed.add(score);
                rows.remove();
            }
        }
        // An empty objective means all objectives, not just the last matching one.
        for (ScoreState score : removed) {
            PacketEvents.getAPI().getPlayerManager().sendPacketSilently(player, new WrapperPlayServerUpdateScore(
                    score.sentEntry, WrapperPlayServerUpdateScore.Action.REMOVE_ITEM, score.objective, Optional.empty()));
        }
    }

    private Component scoreDisplay(PacketWrapper<?> wrapper, String key, Component display, PlayerUiState state,
                                   Function<String, String> localizer) {
        if (display != null) {
            AdventureSerializer serializer = wrapper.getSerializers();
            String original = serializer.asJson(display);
            String translated = ScoreboardLayout.component(original, localizer);
            return original.equals(translated) ? display : serializer.fromJson(translated);
        }
        if (isPlayerEntry(key) || isEntryInAnyTeam(state, key)) return null;
        String translated = ScoreboardLayout.fit(key, Integer.MAX_VALUE, localizer);
        return key.equals(translated) || !hasVisibleText(translated) ? null : new LegacyComponent(translated).getComponent();
    }

    private boolean handleModernScore(WrapperPlayServerUpdateScore wrapper, Function<String, String> localizer, Player player) {
        String key = wrapper.getEntityName(), objective = wrapper.getObjectiveName();
        if (key == null || objective == null || !wrapper.getValue().isPresent()) return false;
        PlayerUiState state = boardState(player, wrapper);
        Component original = wrapper.getEntityDisplayName();
        Component translated = scoreDisplay(wrapper, key, original, state, localizer);
        synchronized (state) {
            state.scores.put(objective + '\0' + key, new ScoreState(objective, key, wrapper.getValue().get(),
                    key, true, original, translated, wrapper.getScoreFormat()));
        }
        if (Objects.equals(original, translated)) return false;
        wrapper.setEntityDisplayName(translated);
        return true;
    }

    private boolean handleScoreboardScore(WrapperPlayServerUpdateScore wrapper, Function<String, String> localizer, Player player) {
        String entry = wrapper.getEntityName();
        if (entry == null || entry.isEmpty()) return false;
        String objective = wrapper.getObjectiveName();
        if (wrapper.getAction() == WrapperPlayServerUpdateScore.Action.REMOVE_ITEM) {
            removeScores(player, entry, objective);
            return false;
        }
        if (objective == null || objective.isEmpty()) return false;
        PlayerUiState state = boardState(player, wrapper);
        boolean identity = isPlayerEntry(entry) || isEntryInAnyTeam(state, entry);
        String desired = identity ? entry : translateEntryKeepingSuffix(entry, localizer, state.board.entryLimit);

        String key = objective + '\u0000' + entry;
        List<WrapperPlayServerUpdateScore> removals = new ArrayList<>(1);
        boolean changed = false;

        synchronized (state) {
            ScoreState previous = state.scores.get(key);

            Optional<Integer> value = wrapper.getValue();
            if (!value.isPresent()) return false;

            // 防止两行内容翻译后完全相同导致合并错乱，补 §r
            if (!identity && hasScoreEntry(state, objective, desired, previous)) {
                String unique = uniqueEntry(state, objective, desired, previous);
                desired = unique == null ? entry : unique;
            }

            if (previous != null && !previous.sentEntry.equals(desired)) {
                removals.add(new WrapperPlayServerUpdateScore(previous.sentEntry,
                        WrapperPlayServerUpdateScore.Action.REMOVE_ITEM, objective, Optional.empty()));
            }
            // 首次改名只删除未被其他显示行占用的原名。
            if (previous == null && !entry.equals(desired) && !hasScoreEntry(state, objective, entry, null)) {
                removals.add(new WrapperPlayServerUpdateScore(entry,
                        WrapperPlayServerUpdateScore.Action.REMOVE_ITEM, objective, Optional.empty()));
            }

            state.scores.put(key, new ScoreState(objective, entry, value.get(), desired));
            if (!entry.equals(desired)) {
                wrapper.setEntityName(desired);
                changed = true;
            }
        }

        PlayerManager manager = PacketEvents.getAPI().getPlayerManager();
        for (WrapperPlayServerUpdateScore removal : removals) {
            manager.sendPacketSilently(player, removal);
        }
        return changed;
    }

    private static boolean hasVisibleText(String text) {
        if (text == null) return false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\u00a7') {
                i++;
                continue;
            }
            if (!Character.isWhitespace(c)) return true;
        }
        return false;
    }

    /**
     * 纯 Entry 计分板（如 EntryScoreboardUtils）会在行文本末尾附加一个不可见的
     * "§x" 作为该行的唯一标识。翻译时必须原样保留它，否则多行会撞名、互相覆盖，
     * 表现为行错乱/重复/消失。
     */
    private String translateEntryKeepingSuffix(String entry, Function<String, String> localizer, int limit) {
        String suffix = invisibleSuffix(entry);
        String core = suffix.isEmpty() ? entry : entry.substring(0, entry.length() - suffix.length());
        if (core.isEmpty()) return entry;
        int budget = Math.max(1, limit - suffix.length());
        String translated = ScoreboardLayout.fit(core, budget, localizer);
        if (!hasVisibleText(translated)) return entry;
        return translated + suffix;
    }

    /** 取末尾的 "§x" 形式不可见标识；没有则返回空串。 */
    private static String invisibleSuffix(String entry) {
        if (entry == null || entry.length() < 2) return "";
        return entry.charAt(entry.length() - 2) == '\u00a7' ? entry.substring(entry.length() - 2) : "";
    }

    private static boolean isEntryInAnyTeam(PlayerUiState state, String entry) {
        if (entry == null || entry.isEmpty()) return false;
        synchronized (state) {
            for (TeamState team : state.teams.values()) {
                if (team.rawPlayers.contains(entry)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasScoreEntry(PlayerUiState state, String objective, String entry, ScoreState except) {
        for (ScoreState score : state.scores.values()) {
            if (score != except && objective.equals(score.objective) && entry.equals(score.sentEntry)) return true;
        }
        return false;
    }

    private static String uniqueEntry(PlayerUiState state, String objective, String entry, ScoreState except) {
        String candidate = entry;
        for (int i = 0; i < 8 && hasScoreEntry(state, objective, candidate, except); i++) {
            String padded = appendInvisible(candidate, state.board.entryLimit);
            if (padded == null) return null;
            candidate = padded;
        }
        return hasScoreEntry(state, objective, candidate, except) ? null : candidate;
    }

    // 追加不可见标记，不超过该协议的行标识长度。
    private static String appendInvisible(String text, int limit) {
        return text == null || text.isEmpty() || text.length() + 2 > limit ? null : text + "§r";
    }

    private boolean handleScoreboardTeam(WrapperPlayServerTeams wrapper, Function<String, String> localizer, Player player) {
        PlayerUiState state = boardState(player, wrapper);
        WrapperPlayServerTeams.TeamMode mode = wrapper.getTeamMode();
        String name = wrapper.getTeamName();
        List<String> members = wrapper.getPlayers() == null ? new ArrayList<>() : new ArrayList<>(wrapper.getPlayers());
        Optional<WrapperPlayServerTeams.ScoreBoardTeamInfo> optional = wrapper.getTeamInfo();
        TeamState team;
        AdventureSerializer serializer = wrapper.getSerializers();
        synchronized (state) {
            TeamState previous = state.teams.get(name);
            if (mode == WrapperPlayServerTeams.TeamMode.REMOVE) {
                state.teams.remove(name);
                return false;
            }
            if (mode == WrapperPlayServerTeams.TeamMode.ADD_ENTITIES || mode == WrapperPlayServerTeams.TeamMode.REMOVE_ENTITIES) {
                if (previous != null) {
                    if (mode == WrapperPlayServerTeams.TeamMode.REMOVE_ENTITIES) previous.rawPlayers.removeAll(members);
                    else for (String member : members) if (!previous.rawPlayers.contains(member)) previous.rawPlayers.add(member);
                }
                return false;
            }
            if (optional == null || !optional.isPresent()) return false;
            // UPDATE changes formatting, not membership. An empty list here does NOT empty a team.
            if (mode == WrapperPlayServerTeams.TeamMode.UPDATE && previous != null) members = new ArrayList<>(previous.rawPlayers);
            WrapperPlayServerTeams.ScoreBoardTeamInfo info = optional.get();
            team = new TeamState(name, readField(state.board, serializer, info.getLegacyDisplayName()),
                    readField(state.board, serializer, info.getLegacyPrefix()), readField(state.board, serializer, info.getLegacySuffix()),
                    info.getTagVisibility(), info.getCollisionRule(), info.getColor(),
                    info.getOptionData(), members);
            state.teams.put(name, team);
        }
        if (!scoreboardTeam) return false;
        WrapperPlayServerTeams.ScoreBoardTeamInfo info = optional.get();
        String[] next = renderTeam(state.board, team, localizer);
        if (Arrays.equals(next, team.sent)) return false;
        if (!Objects.equals(next[0], team.display)) {
            info.setLegacyDisplayName(writeField(state.board, serializer, next[0]));
        }
        if (!Objects.equals(next[1], team.prefix)) {
            info.setLegacyPrefix(writeField(state.board, serializer, next[1]));
        }
        if (!Objects.equals(next[2], team.suffix)) {
            info.setLegacySuffix(writeField(state.board, serializer, next[2]));
        }
        synchronized (state) { team.sent = next; }
        return true;
    }

    // Modern fields must not round-trip through legacy text: that loses RGB, fonts and children.
    private String readField(ScoreboardLayout board, AdventureSerializer serializer, LegacyComponent component) {
        if (component == null) return null;
        return board == legacyLayout ? component.getLegacy() : serializer.asJson(component.getComponent());
    }

    private LegacyComponent writeField(ScoreboardLayout board, AdventureSerializer serializer, String value) {
        if (value == null) return LegacyComponent.empty();
        return board == legacyLayout ? new LegacyComponent(value) : new LegacyComponent(serializer.fromJson(value));
    }

    private String renderField(ScoreboardLayout board, String source, Function<String,String> localizer) {
        if (source == null) return null;
        return board == legacyLayout ? board.display(source, localizer) : ScoreboardLayout.component(source, localizer);
    }

    private String[] renderTeam(ScoreboardLayout board, TeamState team, Function<String,String> localizer) {
        String display = renderField(board, team.display, localizer);
        if (board == legacyLayout) {
            String[] row = board.team(team.prefix, team.suffix, canSplitToSuffix(team.rawPlayers), localizer);
            return new String[]{display, row[0], row[1]};
        }
        String prefix = renderField(board, team.prefix, localizer);
        String label = team.prefix == null ? null : new TextComponents.Message(team.prefix).visibleText();
        return new String[]{display, prefix, renderField(board, team.suffix, ScoreboardLayout.valueLocalizer(label, localizer))};
    }

    /** 只允许跨越零宽的颜色代码；空格占宽，不能挪动其两边的内容。 */
    private static boolean canSplitToSuffix(Collection<String> entries) {
        if (entries == null || entries.isEmpty()) return false;
        for (String entry : entries) {
            if (entry == null || !ChatColor.stripColor(entry).isEmpty()) return false;
        }
        return true;
    }


    // A stand-alone menu title can share its spelling with a player, unlike chat or an item name.
    private Function<String,String> knownTitleLocalizer(String locale, Function<String,String> fallback) {
        Function<String,String> title = text -> {
            String label = translationService.knownTitle(text, locale);
            return label != null ? label : fallback.apply(text);
        };
        return title;
    }

    private Function<String, String> boardLocalizer(Player player, String locale) {
        return boardLocalizer(player, state(player), locale, remoteScoreboard, false);
    }

    /** Combine simultaneous cache completions into a single refresh for this connection. */
    private Function<String, String> boardLocalizer(Player player, PlayerUiState session, String locale,
                                                    boolean prefetch, boolean title) {
        UUID id = player.getUniqueId();
        Consumer<CompletableFuture<Void>> observe = ready -> {
            synchronized (session) {
                if (session.pendingScoreboard.size() >= 128 || !session.pendingScoreboard.add(ready)) return;
            }
            ready.whenComplete((unused, failure) -> {
                synchronized (session) {
                    session.pendingScoreboard.remove(ready);
                    if (failure != null || !TranslationService.hasNewResult(ready) || session.scoreboardRefreshPending
                            || !active(id, session) || !locale.equals(languageManager.getPlayerLocale(id))) return;
                    session.scoreboardRefreshPending = true;
                }
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    synchronized (session) { session.scoreboardRefreshPending = false; }
                    if (active(id, session) && player.isOnline()) refreshPlayer(player, true);
                }, 1L);
            });
        };
        // As for tab/bossbar, the active scope selects the scene. One lookup returns both the
        // provisional value and any pending request, including a completion racing this call.
        Function<String,String> lookup = prefetch ? text -> languageManager.localizeItem(text, locale, observe)
                : text -> languageManager.localize(text, locale);
        return ScoreboardLayout.withStrategy(title ? knownTitleLocalizer(locale, lookup) : lookup,
                locale, boardStrategy, autoShort, text -> {
            String override = boardLabels.match(text, locale);
            return override != null && !plugin.getPlayerNames().contains(text) ? override : null;
        });
    }

    /** Only display fields can make the round trip. In particular never replay ADD, spawn or a metadata list. */
    private static final class DisplayPackets {
        private DisplayPackets() { }

        static boolean field(int index, ServerVersion version, boolean textDisplay) {
            if (index == 2) return true;
            if (!textDisplay || version == null || version.isOlderThan(ServerVersion.V_1_19_4)) return false;
            // 1.20.2 inserted the display teleport duration before the text field.
            return index == (version.isOlderThan(ServerVersion.V_1_20_2) ? 22 : 23);
        }

        /** The wire format follows the server-side wrapper, not a possibly Via-translated client version. */
        static View read(int id, EntityData<?> data, ServerVersion version, AdventureSerializer serializer) {
            if (version == null) return null;
            int index = data.getIndex();
            Object value = data.getValue();
            if (index == 2 && version.isOlderThan(ServerVersion.V_1_13)) {
                if (data.getType() != EntityDataTypes.STRING || !(value instanceof String) || ((String) value).isEmpty()) return null;
                return View.entity(Kind.LEGACY, id, index, (String) value);
            }
            if (index == 2) {
                if (!(value instanceof Optional)) return null;
                value = ((Optional<?>) value).orElse(null);
            }
            if (value instanceof Component && data.getType() == (index == 2
                    ? EntityDataTypes.OPTIONAL_ADV_COMPONENT : EntityDataTypes.ADV_COMPONENT)) {
                if (Component.empty().equals(value)) return null;
                return View.entity(index == 2 ? Kind.OPTIONAL_COMPONENT : Kind.DISPLAY_COMPONENT,
                        id, index, serializer.asJson((Component) value));
            }
            if (value instanceof String && data.getType() == (index == 2
                    ? EntityDataTypes.OPTIONAL_COMPONENT : EntityDataTypes.COMPONENT)) {
                String json = ((String) value).trim();
                if (!json.startsWith("{") && !json.startsWith("[") && !json.startsWith("\"")) return null;
                if ("\"\"".equals(json) || Component.empty().equals(serializer.fromJson(json))) return null;
                return View.entity(index == 2 ? Kind.OPTIONAL_JSON : Kind.DISPLAY_JSON, id, index, (String) value);
            }
            return null;
        }

        /** Build a fresh field; incoming EntityData and lists may be shared with another listener or viewer. */
        static EntityData<?> metadata(View view, String text, AdventureSerializer serializer) {
            switch (view.kind) {
                case LEGACY: return new EntityData<>(view.index, EntityDataTypes.STRING, text);
                case OPTIONAL_COMPONENT: return new EntityData<>(view.index, EntityDataTypes.OPTIONAL_ADV_COMPONENT,
                        Optional.of(serializer.fromJson(text)));
                case OPTIONAL_JSON: return new EntityData<>(view.index, EntityDataTypes.OPTIONAL_COMPONENT, Optional.of(text));
                case DISPLAY_COMPONENT: return new EntityData<>(view.index, EntityDataTypes.ADV_COMPONENT, serializer.fromJson(text));
                case DISPLAY_JSON: return new EntityData<>(view.index, EntityDataTypes.COMPONENT, text);
                default: throw new IllegalArgumentException("Not entity metadata: " + view.kind);
            }
        }

        static PacketWrapper<?> update(View view, String text, String footer, AdventureSerializer serializer) {
            if (view.kind == Kind.TAB) {
                return new WrapperPlayServerPlayerListHeaderAndFooter(serializer.fromJson(text), serializer.fromJson(footer));
            }
            if (view.kind == Kind.BAR) {
                WrapperPlayServerBossBar packet = new WrapperPlayServerBossBar(view.bar, WrapperPlayServerBossBar.Action.UPDATE_TITLE);
                packet.setTitle(serializer.fromJson(text));
                return packet;
            }
            return new WrapperPlayServerEntityMetadata(view.entity,
                    Collections.<EntityData<?>>singletonList(metadata(view, text, serializer)));
        }
    }

    private boolean handleTab(WrapperPlayServerPlayerListHeaderAndFooter packet, Player player, String locale) {
        PlayerUiState session = state(player);
        session.displays.clearTab();
        Component header = packet.getHeader(), footer = packet.getFooter();
        if (header == null || footer == null || (Component.empty().equals(header) && Component.empty().equals(footer))) return false;
        AdventureSerializer serializer = packet.getSerializers();
        View view = View.tab(serializer.asJson(header), serializer.asJson(footer));
        session.displays.remember(view);
        Function<String, String> local = displayLocalizer(player.getUniqueId(), session, view, locale, true);
        String top = render(view, local);
        String bottom = TextComponents.translateJson(view.footer, local);
        if (!view.changed(top, bottom)) return false;
        if (!view.source.equals(top)) packet.setHeader(serializer.fromJson(top));
        if (!view.footer.equals(bottom)) packet.setFooter(serializer.fromJson(bottom));
        view.sent(top, bottom);
        return true;
    }

    private boolean handleBar(WrapperPlayServerBossBar packet, Player player, String locale) {
        WrapperPlayServerBossBar.Action action = packet.getAction();
        if (action != WrapperPlayServerBossBar.Action.ADD && action != WrapperPlayServerBossBar.Action.UPDATE_TITLE
                && action != WrapperPlayServerBossBar.Action.REMOVE) return false;
        UUID id = packet.getUUID();
        if (id == null) return false;
        PlayerUiState session = state(player);
        session.displays.removeBar(id);
        if (action == WrapperPlayServerBossBar.Action.REMOVE || packet.getTitle() == null
                || Component.empty().equals(packet.getTitle())) return false;
        AdventureSerializer serializer = packet.getSerializers();
        View view = View.bar(id, serializer.asJson(packet.getTitle()));
        session.displays.remember(view);
        String title = render(view, displayLocalizer(player.getUniqueId(), session, view, locale, true));
        if (!view.changed(title, null)) return false;
        packet.setTitle(serializer.fromJson(title));
        view.sent(title, null);
        return true;
    }

    /** Spawn also invalidates a reused numeric ID, even without a preceding destroy packet. */
    private void trackEntities(PacketSendEvent event, PacketTypeCommon type) {
        Object raw = event.getPlayer();
        if (!(raw instanceof Player)) return;
        Player player = (Player) raw;
        PlayerUiState session = uiStates.get(player.getUniqueId());
        if (type == PacketType.Play.Server.SPAWN_ENTITY) {
            WrapperPlayServerSpawnEntity spawn = new WrapperPlayServerSpawnEntity(event);
            boolean display = spawn.getEntityType() == EntityTypes.TEXT_DISPLAY;
            if (display || session != null) state(player).displays.spawn(spawn.getEntityId(), display);
        } else if (session != null) {
            DisplayState views = session.displays;
            if (type == PacketType.Play.Server.DESTROY_ENTITIES) {
                int[] ids = new WrapperPlayServerDestroyEntities(event).getEntityIds();
                if (ids != null) for (int id : ids) views.spawn(id, false);
            } else if (type == PacketType.Play.Server.SPAWN_PLAYER) {
                views.spawn(new WrapperPlayServerSpawnPlayer(event).getEntityId(), false);
            } else if (type == PacketType.Play.Server.SPAWN_PAINTING) {
                views.spawn(new WrapperPlayServerSpawnPainting(event).getEntityId(), false);
            } else if (type == PacketType.Play.Server.SPAWN_EXPERIENCE_ORB) {
                views.spawn(new WrapperPlayServerSpawnExperienceOrb(event).getEntityId(), false);
            } else if (type == PacketType.Play.Server.SPAWN_WEATHER_ENTITY) {
                views.spawn(new WrapperPlayServerSpawnWeatherEntity(event).getEntityId(), false);
            }
        }
    }

    private boolean handleNames(PacketWrapper<?> packet, int id, List<EntityData<?>> metadata,
                                Consumer<List<EntityData<?>>> replace, Player player, String locale) {
        if (metadata == null || metadata.isEmpty()) return false;
        PlayerUiState session = state(player);
        boolean display = session.displays.isDisplay(id);
        List<EntityData<?>> changed = null;
        for (int i = 0; i < metadata.size(); i++) {
            EntityData<?> data = metadata.get(i);
            if (data == null || !DisplayPackets.field(data.getIndex(), packet.getServerVersion(), display)) continue;
            // Empty optional, unsupported serializer or an empty replacement must all forget the old original.
            session.displays.clearField(id, data.getIndex());
            AdventureSerializer serializer = packet.getSerializers();
            View view = DisplayPackets.read(id, data, packet.getServerVersion(), serializer);
            if (view == null) continue;
            session.displays.remember(view);
            String name = render(view, displayLocalizer(player.getUniqueId(), session, view, locale, true));
            if (!view.changed(name, null)) continue;
            if (changed == null) changed = new ArrayList<>(metadata);
            changed.set(i, DisplayPackets.metadata(view, name, serializer));
            view.sent(name, null);
        }
        if (changed == null) return false;
        replace.accept(changed);
        return true;
    }

    private static String render(View view, Function<String, String> local) {
        return view.kind == Kind.LEGACY ? localizedName(view.source, local) : TextComponents.translateJson(view.source, local);
    }

    private Function<String, String> displayLocalizer(UUID id, PlayerUiState session, View view, String locale, boolean prefetch) {
        boolean remote = view.kind == Kind.TAB ? remoteTab : view.kind == Kind.BAR ? remoteBossBar : remoteEntityName;
        if (!prefetch || !remote) return localizer(locale, false, false);
        // Use the same key-aware nonblocking observer as items. The active scope determines the context.
        Consumer<CompletableFuture<Void>> observe = job -> {
            if (!session.displays.watch(view, job)) return;
            job.whenComplete((result, error) -> {
                if (session.displays.complete(job, error == null && TranslationService.hasNewResult(job))) {
                    scheduleDisplays(id, session);
                }
            });
        };
        return TextComponents.contextual(translationService, locale, text -> languageManager.localizeItem(text, locale, observe));
    }

    private static String localizedName(String name, Function<String, String> localizer) {
        String result = TextComponents.translateLegacy(name, localizer);
        return name.equals(result) ? name : clampWords(result, 128);
    }

    private Component translateComponent(PacketWrapper<?> holder, Component component, Function<String, String> localizer) {
        if (component == null) return null;
        try {
            String json = holder.getSerializers().asJson(component);
            String translated = TextComponents.translateJson(json, localizer);
            if (translated == null || translated.equals(json)) return null;
            return holder.getSerializers().fromJson(translated);
        } catch (Exception throwable) {
            return null;
        }
    }

    private boolean isPlayerEntry(String entry) {
        String plain = ChatColor.stripColor(entry);
        // A bare score holder can be an offline account. Renaming it breaks score removal/team membership.
        if (plugin.getPlayerNames().contains(plain) || isUuid(plain)) return true;
        if (entry.length() < 1 || entry.length() > 16) return false;
        for (int i = 0; i < entry.length(); i++) {
            char c = entry.charAt(i);
            if (!(c == '_' || c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9')) return false;
        }
        return true;
    }


    /** 超长截断：尽量在靠近上限的空格处断句，保留空格，末尾补省略号。 */
    private static String clampWords(String value, int maxChars) {
        if (value == null || value.isEmpty()) return value;
        if (value.length() <= maxChars) return value;
        if (maxChars <= 1) return "…";
        String cut = safeSubstring(value, maxChars - 1);
        int space = cut.lastIndexOf(' ');
        // 只有断点离上限很近（最多丢 1/4 长度）时才退回词边界，
        // 否则直接切在上限。避免 16 上限的文本因为空格靠前被截成 "Current…" 这种
        if (space > 0 && cut.length() - space <= maxChars / 4 + 1) {
            cut = cut.substring(0, space);
        }
        int end = cut.length();
        while (end > 0 && Character.isWhitespace(cut.charAt(end - 1))) end--;
        cut = cut.substring(0, end);
        return cut.isEmpty() ? "…" : cut + "…";
    }

    private static String safeSubstring(String text, int maxChars) {
        if (text == null || maxChars <= 0) return "";
        if (text.length() <= maxChars) return text;
        int end = maxChars;
        if (Character.isHighSurrogate(text.charAt(end - 1))) end--;
        while (end > 0 && text.charAt(end - 1) == '§') end--;
        return text.substring(0, end);
    }

    private static boolean isUuid(String value) {
        if (value.length() != 36) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (i == 8 || i == 13 || i == 18 || i == 23) {
                if (c != '-') return false;
            } else if (Character.digit(c, 16) < 0) {
                return false;
            }
        }
        return true;
    }

    private PlayerUiState state(Player player) {
        UUID id = player.getUniqueId();
        PlayerUiState existing = uiStates.get(id);
        if (existing != null) return existing;
        PlayerUiState created = new PlayerUiState();
        created.board = legacyLayout;
        PlayerUiState previous = uiStates.putIfAbsent(id, created);
        return previous == null ? created : previous;
    }

    public void forget(UUID uuid) {
        PlayerUiState removed = uiStates.remove(uuid);
        if (removed != null) removed.window.close();
    }

    public void refreshPlayer(final Player player) {
        refreshPlayer(player, false);
    }

    private void refreshPlayer(final Player player, final boolean scoreboardOnly) {
        if (player == null || deferredExecutor.isShutdown() || plugin.getTranslationService() != translationService) return;
        if (!Bukkit.isPrimaryThread()) {
            Bukkit.getScheduler().runTask(plugin, () -> refreshPlayer(player, scoreboardOnly));
            return;
        }
        if (!player.isOnline()) return;
        UUID id = player.getUniqueId();
        final PlayerUiState state = scoreboardOnly ? uiStates.get(id) : state(player);
        if (state == null) return;
        if (!scoreboardOnly) {
            if (state.displays.refresh()) scheduleDisplays(id, state);
            if (itemsWindow || itemsSetSlot) refreshInventory(player, state);
        }

        synchronized (state) {
            if (state.objectives.isEmpty() && state.teams.isEmpty() && state.scores.isEmpty()) return;
        }
        // Order the read AND silent sends with REMOVE/UPDATE on this connection. Never queue
        // a packet snapshot from the tick thread that could resurrect a removed score or team.
        try {
            User user = PacketEvents.getAPI().getPlayerManager().getUser(player);
            if (user == null || user.getChannel() == null) return;
            ChannelHelper.runInEventLoop(user.getChannel(), () -> {
                if (!active(id, state) || !ChannelHelper.isOpen(user.getChannel()) || user.getEncoderState() != ConnectionState.PLAY) return;
                try (TranslationService.Scope ignored = translationService.scope(id, "scoreboard")) {
                    refreshBoard(player, user, scoreboardOnly, state);
                } catch (RuntimeException | LinkageError failure) {
                    if (debug) plugin.getLogger().warning("Board refresh failed: " + failure);
                }
            });
        } catch (RuntimeException | LinkageError failure) {
            if (debug) plugin.getLogger().warning("Board refresh unavailable: " + failure);
        }
    }

    private void refreshBoard(Player player, User user, boolean scoreboardOnly, PlayerUiState state) {
        UUID id = player.getUniqueId();
        String locale = languageManager.getPlayerLocale(id);
        boolean prefetch = !scoreboardOnly && remoteScoreboard;
        Function<String, String> localizer = boardLocalizer(player, state, locale, prefetch, false);
        Function<String, String> titles = boardLocalizer(player, state, locale, prefetch, true);
        AdventureSerializer serializer = user.getSerializers();
        List<PacketWrapper<?>> packets = new ArrayList<>();
        List<WrapperPlayServerUpdateScore> scoreRemovals = new ArrayList<>();
        List<Runnable> sent = new ArrayList<>();

        synchronized (state) {
            for (ObjectiveState objective : state.objectives.values()) {
                String display = renderField(state.board, objective.display, titles);
                if (Objects.equals(display, objective.sent)) continue;
                packets.add(new WrapperPlayServerScoreboardObjective(
                        objective.name,
                        WrapperPlayServerScoreboardObjective.ObjectiveMode.UPDATE,
                        writeField(state.board, serializer, display).getComponent(),
                        objective.renderType == null ? WrapperPlayServerScoreboardObjective.RenderType.INTEGER : objective.renderType, objective.format));
                sent.add(() -> objective.sent = display);
            }

            if (scoreboardTeam) {
                for (TeamState team : state.teams.values()) {
                    String[] next = renderTeam(state.board, team, localizer);
                    if (Arrays.equals(next, team.sent)) continue;
                    WrapperPlayServerTeams.ScoreBoardTeamInfo info = new WrapperPlayServerTeams.ScoreBoardTeamInfo(
                            writeField(state.board, serializer, next[0]),
                            writeField(state.board, serializer, next[1]),
                            writeField(state.board, serializer, next[2]),
                            team.visibility == null ? WrapperPlayServerTeams.NameTagVisibility.ALWAYS : team.visibility,
                            team.collision == null ? WrapperPlayServerTeams.CollisionRule.ALWAYS : team.collision,
                            team.color,
                            team.optionData == null ? WrapperPlayServerTeams.OptionData.NONE : team.optionData);
                    packets.add(new WrapperPlayServerTeams(team.name, WrapperPlayServerTeams.TeamMode.UPDATE, info, new ArrayList<>(team.rawPlayers)));
                    sent.add(() -> team.sent = next);
                }
            }

            // Recompute from source, not the previous viewer language. Reserve original keys first.
            Set<String> used = new HashSet<>(state.scores.keySet());
            for (Map.Entry<String, ScoreState> row : state.scores.entrySet()) {
                ScoreState score = row.getValue();
                if (score.separateDisplay) {
                    WrapperPlayServerUpdateScore update = new WrapperPlayServerUpdateScore(score.entry,
                            WrapperPlayServerUpdateScore.Action.CREATE_OR_UPDATE_ITEM, score.objective,
                            score.value, score.display, score.format);
                    Component display = scoreDisplay(update, score.entry, score.display, state, localizer);
                    if (!Objects.equals(display, score.sentDisplay)) {
                        update.setEntityDisplayName(display);
                        packets.add(update);
                        sent.add(() -> row.setValue(new ScoreState(score.objective, score.entry, score.value, score.entry,
                                true, score.display, display, score.format)));
                    }
                    continue;
                }
                String desired = isPlayerEntry(score.entry) || isEntryInAnyTeam(state, score.entry)
                        ? score.entry : translateEntryKeepingSuffix(score.entry, localizer, state.board.entryLimit);
                String key = score.objective + '\0';
                if (!desired.equals(score.entry)) {
                    for (int n = 0; n < 8 && used.contains(key + desired); n++) {
                        String padded = appendInvisible(desired, state.board.entryLimit);
                        if (padded == null || padded.equals(desired)) break;
                        desired = padded;
                    }
                    if (used.contains(key + desired)) desired = score.entry;
                }
                used.add(key + desired);
                if (desired.equals(score.sentEntry)) continue;
                scoreRemovals.add(new WrapperPlayServerUpdateScore(score.sentEntry,
                        WrapperPlayServerUpdateScore.Action.REMOVE_ITEM, score.objective, Optional.empty()));
                packets.add(new WrapperPlayServerUpdateScore(desired, WrapperPlayServerUpdateScore.Action.CREATE_OR_UPDATE_ITEM,
                        score.objective, Optional.of(score.value)));
                ScoreState next = new ScoreState(score.objective, score.entry, score.value, desired);
                sent.add(() -> row.setValue(next));
            }
            if (packets.isEmpty() || !active(id, state) || !locale.equals(languageManager.getPlayerLocale(id))) return;
            for (PacketWrapper<?> removal : scoreRemovals) user.sendPacketSilently(removal);
            for (int i = 0; i < packets.size(); i++) {
                user.sendPacketSilently(packets.get(i));
                sent.get(i).run();
            }
        }
    }

    /** Resolve the Bukkit player on the main thread, then order the final checks and send with outbound packets. */
    private void scheduleDisplays(UUID id, PlayerUiState session) {
        if (!active(id, session)) return;
        try {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!active(id, session)) return;
                try {
                    Player player = plugin.getServer().getPlayer(id);
                    User user = player == null || !player.isOnline() ? null : PacketEvents.getAPI().getPlayerManager().getUser(player);
                    if (user == null || user.getChannel() == null) {
                        session.displays.finish(false);
                        return;
                    }
                    ChannelHelper.runInEventLoop(user.getChannel(), () -> sendDisplays(id, session, user));
                } catch (RuntimeException | LinkageError failure) {
                    session.displays.finish(false);
                    if (debug) plugin.getLogger().warning("UI refresh unavailable: " + failure);
                }
            });
        } catch (RuntimeException | LinkageError unavailable) {
            session.displays.finish(false);
        }
    }

    private void sendDisplays(UUID id, PlayerUiState session, User user) {
        DisplayState displays = session.displays;
        boolean active = false;
        try {
            if (!active(id, session) || !ChannelHelper.isOpen(user.getChannel())
                    || user.getEncoderState() != ConnectionState.PLAY) return;
            active = true;
            for (DisplayState.Work work : displays.batch()) {
                if (!displays.current(work)) continue;
                View view = work.view;
                String locale = languageManager.getPlayerLocale(id);
                try (TranslationService.Scope ignored = translationService.scope(id, view.kind.context)) {
                    Function<String, String> local = displayLocalizer(id, session, view, locale, work.prefetch);
                    String text = render(view, local);
                    String footer = view.footer == null ? null : TextComponents.translateJson(view.footer, local);
                    if (!view.changed(text, footer)) continue;
                    PacketWrapper<?> packet = DisplayPackets.update(view, text, footer, user.getSerializers());
                    if (!active(id, session) || !displays.current(work)
                            || !locale.equals(languageManager.getPlayerLocale(id))) continue;
                    user.sendPacketSilently(packet);
                    view.sent(text, footer);
                } catch (RuntimeException | LinkageError failure) {
                    if (debug) plugin.getLogger().warning("UI refresh failed (" + view.kind + "): " + failure);
                }
            }
        } finally {
            if (displays.finish(active)) scheduleDisplays(id, session);
        }
    }

    private Function<String, String> localizer(final String targetLocale, final boolean blocking, final boolean prefetch) {
        return localizer(targetLocale, blocking, prefetch, true);
    }

    /** @param persist 是否把译文写入 temp.yml 长期缓存（聊天内容传 false） */
    private Function<String, String> localizer(final String targetLocale, final boolean blocking,
                                               final boolean prefetch, final boolean persist) {
        return TextComponents.contextual(translationService, targetLocale, text -> {
            if (blocking) return languageManager.localizeBlocking(text, targetLocale, persist);
            return prefetch ? languageManager.localizeWithPrefetch(text, targetLocale, persist)
                    : languageManager.localize(text, targetLocale, persist);
        });
    }


}
