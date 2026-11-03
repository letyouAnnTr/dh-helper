package tw.goodw.dirthelper;

import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.HoverEvent;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class FishTideTracker {

    private static final Map<String, String> LOCATION_MAP = Map.of(
            "玫瑰小島", "roses_island",
            "石橋鎮", "stone_bridge_town",
            "豐收原野", "harvest_farm",
            "功夫秘境", "secret_peninsula",
            "海港鎮", "harbor",
            "石泉廣場", "stone_fountain",
            "南泉小市", "south_fountain"
    );

    private static final Pattern FISH_TIDE_PATTERN = Pattern.compile("魚潮正在往\\s*(.+?)\\s*游去");
    private static boolean initialized = false;
    private static String lastMessage = "";
    private static long lastMessageAt;

    private FishTideTracker() {}

    public static void initialize() {
        if (initialized) return;
        initialized = true;

        ClientReceiveMessageEvents.CHAT.register((message, signedMessage, sender, params, receptionTimestamp) -> onMessage(message));
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> onMessage(message));
    }

    private static void onMessage(Text message) {
        if (message == null) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null) return;

        String raw = clean(message.getString());
        Matcher matcher = FISH_TIDE_PATTERN.matcher(raw);

        if (matcher.find()) {
            String locationName = matcher.group(1).trim();
            String locationId = LOCATION_MAP.get(locationName);

            if (locationId != null) {
                long now = System.currentTimeMillis();
                if (raw.equals(lastMessage) && (now - lastMessageAt < 1_500)) {
                    return;
                }
                lastMessage = raw;
                lastMessageAt = now;

                String command = "/travel tp " + locationId;

                MutableText notification = Text.literal("✦ ").formatted(Formatting.AQUA, Formatting.BOLD)
                        .append(Text.literal("魚潮出現！點擊傳送到 ").formatted(Formatting.YELLOW))
                        .append(Text.literal("[" + locationName + "]").formatted(Formatting.GREEN, Formatting.BOLD, Formatting.UNDERLINE))
                        .styled(style -> style
                                .withClickEvent(new ClickEvent.RunCommand(command))
                                .withHoverEvent(new HoverEvent.ShowText(
                                        Text.literal("§e點擊傳送到 §a" + locationName + "\n§7指令: " + command)
                                ))
                        );

                client.inGameHud.getChatHud().addMessage(notification);
            }
        }
    }

    private static String clean(String value) {
        return value.replaceAll("§.", "").replace('\u00A0', ' ').replace('\u3000', ' ').trim();
    }
}