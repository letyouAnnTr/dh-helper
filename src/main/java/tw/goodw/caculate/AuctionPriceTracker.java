package tw.goodw.caculate;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.registry.Registries;
import net.minecraft.screen.slot.Slot;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class AuctionPriceTracker {
    private static final String AUCTION_TITLE = "\u62cd\u8ce3\u884c";
    private static final String BUY_LORE = "\u9ede\u64ca\u8cfc\u8cb7";
    private static final Pattern PRICE = Pattern.compile("(?:\u50f9\u683c|Price)\\s*[:：]?\\s*[$＄]?\\s*([0-9][0-9,]*(?:\\.[0-9]+)?)\\s*[$＄]?");
    private static final Pattern SELLER = Pattern.compile("(?:\u8ce3\u5bb6|Seller)\\s*[:：]?\\s*(.+)");
    private static final int HISTORY_LIMIT = 2_000;
    private static final long SCAN_INTERVAL_MS = 750;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type HISTORY_TYPE = new TypeToken<Map<String, ProductHistory>>() {}.getType();
    private static final Path HISTORY_FILE = FabricLoader.getInstance().getConfigDir().resolve("chat-math-helper/ah-prices.json");
    private static final Map<String, ProductHistory> HISTORY = new HashMap<>();
    private static final Set<String> SEEN_LISTINGS = new HashSet<>();

    private static boolean wasInAuctionHouse;
    private static long nextScanAt;

    private AuctionPriceTracker() {}

    public static void initialize() {
        loadHistory();
        ClientTickEvents.END_CLIENT_TICK.register(AuctionPriceTracker::tick);
        ItemTooltipCallback.EVENT.register(AuctionPriceTracker::appendHistoryTooltip);
    }

    private static void tick(MinecraftClient client) {
        if (client.player == null || client.currentScreen == null
                || !client.currentScreen.getTitle().getString().contains(AUCTION_TITLE)) {
            wasInAuctionHouse = false;
            return;
        }

        if (!wasInAuctionHouse) {
            wasInAuctionHouse = true;
            nextScanAt = 0;
        }

        long now = System.currentTimeMillis();
        if (now < nextScanAt) return;
        nextScanAt = now + SCAN_INTERVAL_MS;

        boolean changed = false;
        for (Slot slot : client.player.currentScreenHandler.slots) {
            ItemStack stack = slot.getStack();
            if (stack.isEmpty()) continue;

            List<Text> tooltip = stack.getTooltip(Item.TooltipContext.DEFAULT, client.player, TooltipType.BASIC);
            if (!containsLine(tooltip, BUY_LORE)) continue;

            Double totalPrice = parsePrice(tooltip);
            if (totalPrice == null || totalPrice <= 0) continue;

            int quantity = Math.max(1, stack.getCount());
            String key = itemKey(stack);
            String seller = parseSeller(tooltip);
            String signature = listingSignature(key, totalPrice, quantity, seller);
            if (!SEEN_LISTINGS.add(signature)) continue;

            ProductHistory history = HISTORY.computeIfAbsent(key, ignored -> new ProductHistory());
            history.displayName = stack.getName().getString();
            history.samples.add(new PriceSample(totalPrice, quantity, totalPrice / quantity, now, seller));
            if (history.samples.size() > HISTORY_LIMIT) {
                history.samples.subList(0, history.samples.size() - HISTORY_LIMIT).clear();
            }
            changed = true;
        }

        if (changed) saveHistory();
    }

    private static void appendHistoryTooltip(ItemStack stack, Item.TooltipContext context, TooltipType type, List<Text> lines) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!isAuctionHouse(client) || !containsLine(lines, BUY_LORE)) return;

        ProductHistory history = HISTORY.get(itemKey(stack));
        if (history == null || history.samples.isEmpty()) return;

        double average = filteredAverage(history.samples);
        long included = countIncluded(history.samples);
        Text averageLine = Text.literal("\u2726 \u5e02\u5834\u5747\u50f9 " + formatPrice(average)
                + " (" + included + "/" + history.samples.size() + ")").formatted(Formatting.GREEN, Formatting.BOLD);
        int insertAt = lines.size();
        for (int i = 0; i < lines.size(); i++) {
            if (PRICE.matcher(lines.get(i).getString()).find()) {
                insertAt = i + 1;
                break;
            }
        }
        lines.add(insertAt, averageLine);
    }

    public static void renderSidePanel(DrawContext context, ItemStack stack, int mouseX, int mouseY) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!isAuctionHouse(client) || stack.isEmpty()) return;
        List<Text> tooltip = stack.getTooltip(Item.TooltipContext.DEFAULT, client.player, TooltipType.BASIC);
        if (!containsLine(tooltip, BUY_LORE)) return;

        ProductHistory history = HISTORY.get(itemKey(stack));
        if (history == null || history.samples.isEmpty()) return;

        int width = 220;
        int height = 116;
        int tooltipWidth = tooltip.stream().mapToInt(line -> client.textRenderer.getWidth(line)).max().orElse(80) + 12;
        tooltipWidth = Math.max(tooltipWidth, client.textRenderer.getWidth("\u2726 \u5e02\u5834\u5747\u50f9 " + formatPrice(filteredAverage(history.samples))) + 16);
        int tooltipX = mouseX + 12;
        if (tooltipX + tooltipWidth > client.getWindow().getScaledWidth()) tooltipX = mouseX - 12 - tooltipWidth;

        int screenWidth = client.getWindow().getScaledWidth();
        int screenHeight = client.getWindow().getScaledHeight();
        int panelX;
        if (tooltipX + tooltipWidth + width + 6 <= screenWidth) panelX = tooltipX + tooltipWidth + 6;
        else if (tooltipX - width - 6 >= 0) panelX = tooltipX - width - 6;
        else panelX = Math.max(4, Math.min(screenWidth - width - 4, mouseX < screenWidth / 2 ? tooltipX + tooltipWidth + 4 : tooltipX - width - 4));

        int panelY = Math.max(4, Math.min(screenHeight - height - 4, mouseY - 14));
        context.fill(panelX, panelY, panelX + width, panelY + height, 0xF010141C);
        context.fill(panelX, panelY, panelX + width, panelY + 1, 0xFF42D9C8);
        context.fill(panelX, panelY, panelX + 2, panelY + height, 0xFF42D9C8);
        List<PriceSample> samples = history.samples.subList(Math.max(0, history.samples.size() - 10), history.samples.size());
        String latestTime = formatSampleTime(samples.get(samples.size() - 1).capturedAt);
        context.drawTextWithShadow(client.textRenderer,
                Text.literal("\u6700\u8fd1\u5341\u7b46\u55ae\u50f9  " + latestTime).formatted(Formatting.AQUA, Formatting.BOLD),
                panelX + 8, panelY + 6, 0xFFFFFFFF);

        double min = samples.stream().mapToDouble(sample -> sample.unitPrice).min().orElse(0);
        double max = samples.stream().mapToDouble(sample -> sample.unitPrice).max().orElse(min + 1);
        if (max <= min) { max = min + 1; min = Math.max(0, min - 1); }

        int plotLeft = panelX + 34;
        int plotRight = panelX + width - 8;
        int plotTop = panelY + 25;
        int plotBottom = panelY + 82;
        for (int i = 0; i <= 2; i++) {
            int gridY = plotTop + (plotBottom - plotTop) * i / 2;
            context.fill(plotLeft, gridY, plotRight, gridY + 1, 0x66576878);
        }
        context.drawTextWithShadow(client.textRenderer, formatPrice(max), panelX + 5, plotTop - 3, 0xFFB8C2CC);
        context.drawTextWithShadow(client.textRenderer, formatPrice(min), panelX + 5, plotBottom - 7, 0xFFB8C2CC);

        int previousX = -1;
        int previousY = -1;
        for (int i = 0; i < samples.size(); i++) {
            PriceSample sample = samples.get(i);
            int pointX = samples.size() == 1 ? (plotLeft + plotRight) / 2
                    : plotLeft + (plotRight - plotLeft) * i / (samples.size() - 1);
            int pointY = plotBottom - (int)((sample.unitPrice - min) / (max - min) * (plotBottom - plotTop));
            if (previousX >= 0) drawLine(context, previousX, previousY, pointX, pointY, 0xFF42D9C8);
            context.fill(pointX - 2, pointY - 2, pointX + 3, pointY + 3, 0xFFFFD166);

            if (samples.size() <= 5 || i % 2 == 0) {
                String time = formatSampleTime(sample.capturedAt);
                int timeWidth = client.textRenderer.getWidth(time);
                context.drawTextWithShadow(client.textRenderer, time, pointX - timeWidth / 2, panelY + 91, 0xFFE3E8EF);
            }
            previousX = pointX;
            previousY = pointY;
        }
    }

    private static String formatSampleTime(long timestamp) {
        return java.time.Instant.ofEpochMilli(timestamp)
                .atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"));
    }

    private static void drawLine(DrawContext context, int x1, int y1, int x2, int y2, int color) {
        int steps = Math.max(Math.abs(x2 - x1), Math.abs(y2 - y1));
        if (steps == 0) return;
        for (int i = 0; i <= steps; i++) {
            int x = x1 + (x2 - x1) * i / steps;
            int y = y1 + (y2 - y1) * i / steps;
            context.fill(x, y, x + 1, y + 1, color);
        }
    }

    private static boolean isAuctionHouse(MinecraftClient client) {
        return client.currentScreen != null && client.currentScreen.getTitle().getString().contains(AUCTION_TITLE);
    }

    private static boolean containsLine(Collection<Text> lines, String phrase) {
        for (Text line : lines) {
            if (line.getString().contains(phrase)) return true;
        }
        return false;
    }

    private static Double parsePrice(List<Text> lines) {
        for (Text line : lines) {
            Matcher matcher = PRICE.matcher(line.getString());
            if (!matcher.find()) continue;
            try {
                return Double.parseDouble(matcher.group(1).replace(",", ""));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static String parseSeller(List<Text> lines) {
        for (Text line : lines) {
            Matcher matcher = SELLER.matcher(line.getString());
            if (matcher.find()) return matcher.group(1).trim();
        }
        return "";
    }

    private static String itemKey(ItemStack stack) {
        return Registries.ITEM.getId(stack.getItem()) + "|" + stack.getName().getString();
    }

    private static String listingSignature(String key, double totalPrice, int quantity, String seller) {
        return key + '|' + totalPrice + '|' + quantity + '|' + seller.trim().toLowerCase(Locale.ROOT);
    }

    private static double filteredAverage(List<PriceSample> samples) {
        List<Double> prices = samples.stream().map(sample -> sample.unitPrice).sorted().toList();
        if (prices.size() < 5) return prices.stream().mapToDouble(Double::doubleValue).average().orElse(0);

        double median = median(prices);
        List<Double> deviations = prices.stream().map(price -> Math.abs(price - median)).sorted().toList();
        double mad = median(deviations);
        if (mad == 0) {
            return prices.stream().filter(price -> price == median).mapToDouble(Double::doubleValue).average().orElse(median);
        }

        double cutoff = 3.0 * 1.4826 * mad;
        return prices.stream().filter(price -> Math.abs(price - median) <= cutoff)
                .mapToDouble(Double::doubleValue).average().orElse(median);
    }

    private static long countIncluded(List<PriceSample> samples) {
        List<Double> prices = samples.stream().map(sample -> sample.unitPrice).toList();
        if (prices.size() < 5) return prices.size();
        List<Double> sorted = prices.stream().sorted().toList();
        double median = median(sorted);
        double mad = median(prices.stream().map(price -> Math.abs(price - median)).sorted().toList());
        if (mad == 0) return prices.stream().filter(price -> price == median).count();
        double cutoff = 3.0 * 1.4826 * mad;
        return prices.stream().filter(price -> Math.abs(price - median) <= cutoff).count();
    }

    private static double median(List<Double> sortedValues) {
        int middle = sortedValues.size() / 2;
        return sortedValues.size() % 2 == 0
                ? (sortedValues.get(middle - 1) + sortedValues.get(middle)) / 2.0
                : sortedValues.get(middle);
    }

    private static String formatPrice(double price) {
        return String.format(Locale.ROOT, "%.2f$", price);
    }

    private static void loadHistory() {
        if (!Files.exists(HISTORY_FILE)) return;
        try {
            Type type = HISTORY_TYPE;
            Map<String, ProductHistory> loaded = GSON.fromJson(Files.readString(HISTORY_FILE), type);
            if (loaded != null) {
                for (Map.Entry<String, ProductHistory> entry : loaded.entrySet()) {
                    ProductHistory product = entry.getValue();
                    if (product == null || product.samples == null) continue;

                    List<PriceSample> uniqueSamples = new ArrayList<>();
                    Set<String> productListings = new HashSet<>();
                    for (PriceSample sample : product.samples) {
                        String signature = listingSignature(entry.getKey(), sample.totalPrice, sample.quantity, sample.seller == null ? "" : sample.seller);
                        if (productListings.add(signature)) uniqueSamples.add(sample);
                        SEEN_LISTINGS.add(signature);
                    }
                    product.samples = uniqueSamples;
                    HISTORY.put(entry.getKey(), product);
                }
                saveHistory();
            }
        } catch (IOException | RuntimeException exception) {
            System.err.println("Could not load auction price history: " + exception.getMessage());
        }
    }

    private static void saveHistory() {
        try {
            Files.createDirectories(HISTORY_FILE.getParent());
            Files.writeString(HISTORY_FILE, GSON.toJson(HISTORY, HISTORY_TYPE));
        } catch (IOException exception) {
            System.err.println("Could not save auction price history: " + exception.getMessage());
        }
    }

    private static final class ProductHistory {
        String displayName;
        List<PriceSample> samples = new ArrayList<>();
    }

    private static final class PriceSample {
        double totalPrice;
        int quantity;
        double unitPrice;
        long capturedAt;
        String seller;

        PriceSample(double totalPrice, int quantity, double unitPrice, long capturedAt, String seller) {
            this.totalPrice = totalPrice;
            this.quantity = quantity;
            this.unitPrice = unitPrice;
            this.capturedAt = capturedAt;
            this.seller = seller;
        }
    }
}
