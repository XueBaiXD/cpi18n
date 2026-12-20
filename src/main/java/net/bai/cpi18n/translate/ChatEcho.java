package net.bai.cpi18n.translate;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Stateless checks on visible chat, never on click/hover data. No second history of private messages. */
public final class ChatEcho {
    private static final Pattern COLOR = Pattern.compile("(?i)[§&](?:#[a-f0-9]{6}|[a-f0-9k-orx])");
    private static final String NAME = "[~～]?[.*]?[\\p{L}\\p{N}_][\\p{L}\\p{N}_-]{0,23}";
    private static final String TAG = "(?:\\[[^\\]\\r\\n]{1,32}\\]|【[^】\\r\\n]{1,32}】)\\s*";
    private static final String PERSON = "(?:" + TAG + "){0,2}" + NAME;
    private static final String ARROW = "(?:-+>|=>|<-+|<=|→|←|➜|➤|»|«|➝|➟|➠|➥|至|对|對)";
    private static final String SEP = "\\s*(?:[:：›>❯┃|]|" + ARROW + ")\\s*";
    private static final String COMMAND = "(?<![a-z0-9_/])/(?:[a-z0-9_.-]+:)?";
    private static final String PRIVATE_VERB = "(?:e?(?:msg|tell|whisper|w|m|pm|dm|message|reply|r)|"
            + "tmsg|sendmsg|privatemessage|bmsg|bungee(?:msg|tell|reply)|replyto|私聊|私信|密语|密語)";
    private static final Pattern PRIVATE_COMMAND = Pattern.compile("(?i)" + COMMAND + PRIVATE_VERB + "\\h+\\S");
    // A fixed destination can end before explanatory prose ("Use /warp shop to travel").
    // Free-text commands, especially whispers, always keep the rest of the line private.
    private static final String DESTINATION = "e?(?:warp|setwarp|home|sethome|delhome|tpa|tpahere)"
            + "\\h+\\S++(?=\\h+(?:when|then|to|for|now|and|or)\\b)";
    public static final String COMMAND_INPUT = "(?i:" + COMMAND + "(?:" + DESTINATION + "|(?:" + PRIVATE_VERB
            + "|e?(?:nick|nickname|realname|rename|itemname|sethome|home|delhome|setwarp|warp|pay|tp|tpa|tpahere)"
            + "|setnick|displayname|prefix|suffix|pet|pets|island|is|plot|friend|friends|invite|mail|ignore|unignore"
            + "|ban|kick|mute|unban|report|warn|profile|whois|channel|ch|chat|gchat|pchat|gc|pc|ac|tc|teammsg|tm"
            + "|guild|g|party|p|team|clan|gang|faction|f|shout|say|me|broadcast|tellraw|title)\\h+[^\\r\\n]+))";
    private static final Pattern PRIVATE = Pattern.compile("(?i)^(?:" + TAG + "){0,3}(?:"
            + "[\\[【(（](?:pm|dm|msg|whisper|private(?: message)?|私聊|私信|密语|密語|悄悄话|悄悄話)[\\]】)）]\\s*\\S"
            + "|[\\[【(（]\\s*" + PERSON + "\\s*" + ARROW + "\\s*" + PERSON + "\\s*[\\]】)）]\\s*\\S"
            + "|" + PERSON + "\\s*" + ARROW + "\\s*" + PERSON + SEP + "\\S"
            + "|[\\[【(（]?(?:(?:(?:(?:pm|msg|dm|whisper|private message) )?(?:from|to))\\s+|(?:来自|來自|发给|發給|发送给|發送給)\\s*)" + PERSON
            + "(?:\\s*[\\]】)）]\\s*|" + SEP + ")\\S"
            + "|(?:" + NAME + " (?:whisper(?:s|ed)?(?: to (?:you|me))?|(?:tells?|told|messages?|messaged) you)"
            + "|you (?:whisper(?:ed)? to|tell|told|messaged?) " + PERSON
            + "|" + NAME + "\\s*(?:悄悄地?|偷偷地?)?(?:对你|對你)[说說]|你(?:悄悄地?)?[对對]\\s*" + PERSON + "\\s*[说說]"
            + "|" + NAME + "\\s*(?:私聊你|发来私信|發來私信|悄悄地?[说說]))" + SEP + "\\S)");
    private static final String CHANNEL = "(?:global|all|local|world|team|party|guild|clan|gang|faction|staff|trade|shout|"
            + "世界|全服|公会|公會|队伍|隊伍|组队|組隊|战队|戰隊|喊话|喊話|帮派|幫派|家族)";
    private static final String CHANNEL_ID = "(?:[gpta]|gc|pc|tc|" + CHANNEL + "(?: chat|频道|頻道)?)";
    private static final Pattern CHANNEL_LINE = Pattern.compile("(?i)^(?:" + TAG + "){0,2}(?:[\\[【(（]" + CHANNEL_ID
            + "(?:[:：| ]{1,3}[^\\]】)）\\r\\n]{1,24})?[\\]】)）]|" + CHANNEL_ID + "\\s*[>»┃|›❯])"
            + "\\s*(?:" + TAG + "){0,3}<?" + NAME + "(?:\\s*" + TAG + ")?" + SEP + "\\S");
    private static final Pattern CHANNEL_COMMAND = Pattern.compile("(?i)^/(?:[a-z0-9_.-]+:)?"
            + "(?:gchat|gc|pchat|pc|ac|tc|shout|teammsg|tm|say|me|(?:g|guild|p|party|clan|gang|f|faction|team) +(?:chat|c)"
            + "|(?:ch|channel|chat) +\\S+) +(.+)$");
    private static final Pattern CHAT_GAP = Pattern.compile("(?:\\s*" + TAG + "){0,2}\\s*(?:[<>»›→➜➤❯┃|:：•◆✦-]++\\s*){1,3}|\\s+");
    private static final Pattern COMMAND_PREFIX = Pattern.compile("(?i)(?:^|.*[\\s:：>»])(?:issued (?:a )?(?:server )?command|command|指令|命令)\\s*[:：]?$");

    private ChatEcho() {}

    public static String plain(String text) {
        if (text == null) return "";
        return (text.indexOf('§') < 0 && text.indexOf('&') < 0 ? text : COLOR.matcher(text).replaceAll("")).trim();
    }

    /** Strong envelopes also work when the event was cancelled or the command must not be retained. */
    public static boolean isPrivateMessage(String line) {
        String value = plain(line);
        if (value.indexOf('/') >= 0 && PRIVATE_COMMAND.matcher(value).find()) return true;
        return hasSeparator(value) && PRIVATE.matcher(value).find();
    }

    public static boolean isChannelMessage(String line) {
        String value = plain(line);
        return (value.startsWith("/") && CHANNEL_COMMAND.matcher(value).matches())
                || (hasSeparator(value) && CHANNEL_LINE.matcher(value).find());
    }

    // Skip the envelope regexes on the common inventory/scoreboard path.
    private static boolean hasSeparator(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (":：›>❯┃|→←➜➤»«➝➟➠➥]】)）".indexOf(value.charAt(i)) >= 0) return true;
        }
        return false;
    }

    /** Called for each unexpired record. A substring, a sender alone or a single matching JSON node is not proof. */
    public static boolean matches(String line, String sender, String sent) {
        String value = plain(line), body = plain(sent);
        if (body.isEmpty() || value.isEmpty()) return false;
        if (value.equals(body)) return true;
        if (sender == null && body.charAt(0) == '/') {
            if (value.length() == body.length() - 1 && body.endsWith(value)) return true;
            // Do not mistake a help prompt ("Click /shop") for a player issuing a command.
            if (value.endsWith(body)) {
                String prefix = value.substring(0, value.length() - body.length()).trim();
                if (!prefix.isEmpty() && (":：>»┃|]】".indexOf(prefix.charAt(prefix.length() - 1)) >= 0
                        || COMMAND_PREFIX.matcher(prefix).matches())) return true;
            }
            Matcher channel = CHANNEL_COMMAND.matcher(body);
            return channel.matches() && isChannelMessage(value) && value.endsWith(channel.group(1));
        }
        String name = plain(sender);
        if (name.isEmpty()) return false;
        if (senderEcho(value, name, body)) return true;
        // Some channel plugins consume the leading switch instead of displaying it.
        if (body.length() > 1 && "!#@".indexOf(body.charAt(0)) >= 0 && isChannelMessage(value)) {
            String payload = body.substring(1).trim();
            return !payload.isEmpty() && senderEcho(value, name, payload);
        }
        return false;
    }

    private static boolean senderEcho(String line, String sender, String body) {
        if (!line.endsWith(body)) return false;
        int end = line.length() - body.length();
        // Ranks, arrows and separators may intervene, arbitrary prose may not.
        for (int start = end - sender.length() - 1; start >= 0 && start >= end - sender.length() - 64; start--) {
            if (!line.regionMatches(true, start, sender, 0, sender.length())) continue;
            if (start > 0 && (Character.isLetterOrDigit(line.charAt(start - 1)) || line.charAt(start - 1) == '_')) continue;
            if (CHAT_GAP.matcher(line).region(start + sender.length(), end).matches()) return true;
        }
        return false;
    }
}
