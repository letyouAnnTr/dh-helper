package tw.goodw.dirthelper;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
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
import net.minecraft.screen.ScreenHandler;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class AuctionPriceTracker {
    private static final String AUCTION_TITLE = "\u62cd\u8ce3\u884c";
    private static final String BUY_LORE = "\u9ede\u64ca\u8cfc\u8cb7";
    private static final Pattern PRICE = Pattern.compile("(?:\u50f9\u683c|Price)\\s*[:：]?\\s*[$＄]?\\s*([0-9][0-9,]*(?:\\.[0-9]+)?)\\s*[$＄]?");
    private static final Pattern SELLER = Pattern.compile("(?:\u8ce3\u5bb6|Seller)\\s*[:：]?\\s*(.+)");
    private static final int HISTORY_LIMIT = 2_000;
    private static final long SCAN_INTERVAL_MS = 1_000;
    private static final long SEEN_PRUNE_INTERVAL_MS = 5 * 60 * 1_000L;
    private static final long HISTORY_SAVE_INTERVAL_MS = 2_000;
    private static final DateTimeFormatter SAMPLE_TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm")
            .withZone(ZoneId.systemDefault());
    private static final long LISTING_DEDUPE_WINDOW_MS = 24 * 60 * 60 * 1_000L;
    private static final long SEEN_SAVE_INTERVAL_MS = 5_000;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type HISTORY_TYPE = new TypeToken<Map<String, ProductHistory>>() {}.getType();
    private static final Type SEEN_TYPE = new TypeToken<Map<String, SeenListing>>() {}.getType();
    private static final Path HISTORY_FILE = FabricLoader.getInstance().getConfigDir().resolve("chat-math-helper/ah-prices.json");
    private static final Path SEEN_FILE = FabricLoader.getInstance().getConfigDir().resolve("chat-math-helper/ah-seen-listings.json");
    private static final Map<String, ProductHistory> HISTORY = new HashMap<>();
    private static final Map<String, SeenListing> SEEN_LISTINGS = new HashMap<>();
    private static final ExecutorService HISTORY_WRITER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "auction-price-history-writer");
        thread.setDaemon(true);
        return thread;
    });

    private static boolean wasInAuctionHouse;
    private static long nextScanAt;
    private static long nextSeenSaveAt;
    private static long nextSeenPruneAt;
    private static long nextHistorySaveAt;
    private static boolean seenDirty;
    private static boolean historyDirty;
    private static String currentMarketTooltipKey;
    private static String currentMarketDisplayName;
    private static ScreenHandler cachedHandler;
    private static final Map<Integer, CachedSlot> SLOT_CACHE = new HashMap<>();

    private AuctionPriceTracker() {}

    public static void initialize() {
        loadHistory();
        loadSeenListings();
        ClientTickEvents.END_CLIENT_TICK.register(AuctionPriceTracker::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> flushAndStopWriter());
        ItemTooltipCallback.EVENT.register(AuctionPriceTracker::appendHistoryTooltip);
    }

    private static void tick(MinecraftClient client) {
        long now = System.currentTimeMillis();
        flushPendingSaves(now);
        if (client.player == null || client.currentScreen == null
                || !client.currentScreen.getTitle().getString().contains(AUCTION_TITLE)) {
            if (wasInAuctionHouse) {
                wasInAuctionHouse = false;
                cachedHandler = null;
                SLOT_CACHE.clear();
            }
            return;
        }

        if (!wasInAuctionHouse) {
            wasInAuctionHouse = true;
            nextScanAt = 0;
        }

        if (now < nextScanAt) return;
        nextScanAt = now + SCAN_INTERVAL_MS;

        if (now >= nextSeenPruneAt) {
            boolean pruned = SEEN_LISTINGS.entrySet().removeIf(entry -> now - entry.getValue().lastSeen > LISTING_DEDUPE_WINDOW_MS);
            seenDirty |= pruned;
            nextSeenPruneAt = now + SEEN_PRUNE_INTERVAL_MS;
        }
        ScreenHandler handler = client.player.currentScreenHandler;
        if (cachedHandler != handler) {
            cachedHandler = handler;
            SLOT_CACHE.clear();
        }
        Map<String, List<ListingCandidate>> observedListings = new HashMap<>();
        for (Slot slot : handler.slots) {
            ItemStack stack = slot.getStack();
            if (stack.isEmpty()) {
                SLOT_CACHE.remove(slot.id);
                continue;
            }
            int fingerprint = stack.hashCode();
            CachedSlot cached = SLOT_CACHE.get(slot.id);
            ListingCandidate candidate;
            if (cached != null && cached.fingerprint == fingerprint && cached.count == stack.getCount()) {
                candidate = cached.candidate;
            } else {
                candidate = parseListing(stack, client);
                SLOT_CACHE.put(slot.id, new CachedSlot(fingerprint, stack.getCount(), candidate));
            }
            if (candidate == null) continue;
            String signature = listingSignature(candidate.itemKey, candidate.totalPrice, candidate.quantity, candidate.seller);
            observedListings.computeIfAbsent(signature, ignored -> new ArrayList<>()).add(candidate);
        }

        seenDirty |= !observedListings.isEmpty();

        Set<ProductHistory> changedProducts = new HashSet<>();
        for (Map.Entry<String, List<ListingCandidate>> entry : observedListings.entrySet()) {
            List<ListingCandidate> candidates = entry.getValue();
            SeenListing seen = SEEN_LISTINGS.get(entry.getKey());
            int previousCount = seen == null || now - seen.lastSeen > LISTING_DEDUPE_WINDOW_MS ? 0 : seen.count;
            for (int i = previousCount; i < candidates.size(); i++) {
                ListingCandidate candidate = candidates.get(i);
                ProductHistory history = HISTORY.computeIfAbsent(candidate.itemKey, ignored -> new ProductHistory());
                history.displayName = candidate.displayName;
                history.samples.add(new PriceSample(candidate.totalPrice, candidate.quantity,
                        candidate.totalPrice / candidate.quantity, now, candidate.seller, null));
                if (history.samples.size() > HISTORY_LIMIT) {
                    history.samples.subList(0, history.samples.size() - HISTORY_LIMIT).clear();
                }
                changedProducts.add(history);
            }
            SEEN_LISTINGS.put(entry.getKey(), new SeenListing(Math.max(previousCount, candidates.size()), now));
        }

        if (!changedProducts.isEmpty()) {
            changedProducts.forEach(AuctionPriceTracker::recalculateStats);
            saveHistory();
        }
    }

    private static ListingCandidate parseListing(ItemStack stack, MinecraftClient client) {
        List<Text> tooltip = stack.getTooltip(Item.TooltipContext.DEFAULT, client.player, TooltipType.BASIC);
        if (!containsLine(tooltip, BUY_LORE)) return null;
        Double totalPrice = parsePrice(tooltip);
        if (totalPrice == null || totalPrice <= 0) return null;
        int quantity = Math.max(1, stack.getCount());
        String key = itemKey(stack);
        String seller = parseSeller(tooltip);
        return new ListingCandidate(key, stack.getName().getString(), totalPrice, quantity, seller);
    }

    private static void flushPendingSaves(long now) {
        if (historyDirty && now >= nextHistorySaveAt) {
            historyDirty = false;
            nextHistorySaveAt = now + HISTORY_SAVE_INTERVAL_MS;
            writeHistorySnapshot();
        }
        if (seenDirty && now >= nextSeenSaveAt) {
            seenDirty = false;
            nextSeenSaveAt = now + SEEN_SAVE_INTERVAL_MS;
            saveSeenListings();
        }
    }
//ee
    private static void flushAndStopWriter() {
        if (historyDirty) {
            historyDirty = false;
            writeHistorySnapshot();
        }
        if (seenDirty) {
            seenDirty = false;
            saveSeenListings();
        }
        HISTORY_WRITER.shutdown();
        try {
            HISTORY_WRITER.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private static void appendHistoryTooltip(ItemStack stack, Item.TooltipContext context, TooltipType type, List<Text> lines) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!isAuctionHouse(client) || !containsLine(lines, BUY_LORE)) {
            currentMarketTooltipKey = null;
            return;
        }

        String key = itemKey(stack);
        currentMarketTooltipKey = key;
        currentMarketDisplayName = stack.getName().getString();
        ProductHistory history = HISTORY.get(key);
        int insertAt = lines.size();
        Double totalPrice = parsePrice(lines);
        for (int i = 0; i < lines.size(); i++) {
            if (PRICE.matcher(lines.get(i).getString()).find()) {
                insertAt = i + 1;
                break;
            }
        }
        if (totalPrice == null || totalPrice <= 0) return;

        int quantity = Math.max(1, stack.getCount());
        double unitPrice = totalPrice / quantity;
        lines.add(insertAt++, Text.literal("\u672c\u7d44\u55ae\u50f9: " + formatPrice(unitPrice)
                + "  (" + quantity + "\u4ef6)").formatted(Formatting.GOLD, Formatting.BOLD));

        if (history != null && history.normalPrice != null) {
            double profit = history.normalPrice - unitPrice;
            lines.add(insertAt++, Text.literal("\u6b63\u5e38\u55ae\u50f9: " + formatPrice(history.normalPrice))
                    .formatted(Formatting.AQUA, Formatting.BOLD));
            lines.add(insertAt++, Text.literal(profit >= 0
                            ? "\u9810\u4f30\u5229\u6f64  +" + formatPrice(profit) + "/\u4ef6"
                            : "\u9ad8\u65bc\u6b63\u5e38\u50f9  " + formatPrice(-profit) + "/\u4ef6")
                    .formatted(profit >= 0 ? Formatting.GREEN : Formatting.RED));
        }
        if (history == null || history.samples.isEmpty()) return;
        lines.add(insertAt++, Text.literal("\u5e02\u5834\u5747\u50f9: " + formatPrice(history.cachedAverage)
                + "  (" + history.cachedIncluded + "/" + history.samples.size() + ")").formatted(Formatting.GREEN, Formatting.BOLD));
        if (history.cachedAverage > 0) {
            double difference = (unitPrice - history.cachedAverage) / history.cachedAverage * 100;
            String comparison = difference < 0
                    ? "\u6bd4\u5e02\u5834\u5747\u50f9\u4f4e " + String.format(Locale.ROOT, "%.1f%%", -difference)
                    : difference > 0
                    ? "\u6bd4\u5e02\u5834\u5747\u50f9\u9ad8 " + String.format(Locale.ROOT, "%.1f%%", difference)
                    : "\u8207\u5e02\u5834\u5747\u50f9\u76f8\u540c";
            lines.add(insertAt, Text.literal(comparison).formatted(difference <= 0 ? Formatting.GREEN : Formatting.RED));
        }
    }

    public static void renderSidePanel(DrawContext context, ItemStack stack, int containerX, int containerY,
                                       int containerWidth, int containerHeight) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!isAuctionHouse(client) || stack.isEmpty() || !itemKey(stack).equals(currentMarketTooltipKey)) return;

        ProductHistory history = HISTORY.get(itemKey(stack));
        if (history == null || history.samples.isEmpty()) return;

        int width = 250;
        int height = 142;
        int screenWidth = client.getWindow().getScaledWidth();
        int screenHeight = client.getWindow().getScaledHeight();
        int panelX = Math.max(4, Math.min(screenWidth - width - 4, containerX + (containerWidth - width) / 2));
        int panelY = containerY - height - 6;
        if (panelY < 4) panelY = containerY + containerHeight + 6;
        panelY = Math.max(4, Math.min(screenHeight - height - 4, panelY));
        context.fill(panelX, panelY, panelX + width, panelY + height, 0xF010141C);
        context.fill(panelX, panelY, panelX + width, panelY + 1, 0xFF42D9C8);
        context.fill(panelX, panelY, panelX + 2, panelY + height, 0xFF42D9C8);
        List<PriceSample> samples = history.samples.subList(Math.max(0, history.samples.size() - 10), history.samples.size());
        String latestTime = formatSampleTime(samples.get(samples.size() - 1).capturedAt);
        context.drawTextWithShadow(client.textRenderer,
                Text.literal("\u50f9\u683c\u8da8\u52e2  \u00b7  \u6700\u8fd1" + samples.size() + "\u7b46  \u00b7  " + latestTime).formatted(Formatting.AQUA, Formatting.BOLD),
                panelX + 8, panelY + 6, 0xFFFFFFFF);

        double min = samples.stream().mapToDouble(sample -> sample.unitPrice).min().orElse(0);
        double max = samples.stream().mapToDouble(sample -> sample.unitPrice).max().orElse(min + 1);
        if (history.normalPrice != null) {
            min = Math.min(min, history.normalPrice);
            max = Math.max(max, history.normalPrice);
        }
        if (history.cachedAverage > 0) {
            min = Math.min(min, history.cachedAverage);
            max = Math.max(max, history.cachedAverage);
        }
        if (max <= min) { max = min + 1; min = Math.max(0, min - 1); }
        double padding = Math.max(1, (max - min) * 0.12);
        min = Math.max(0, min - padding);
        max += padding;

        int plotLeft = panelX + 34;
        int plotRight = panelX + width - 8;
        int plotTop = panelY + 25;
        int plotBottom = panelY + 92;
        for (int i = 0; i <= 2; i++) {
            int gridY = plotTop + (plotBottom - plotTop) * i / 2;
            context.fill(plotLeft, gridY, plotRight, gridY + 1, 0x66576878);
        }
        context.drawTextWithShadow(client.textRenderer, formatPrice(max), panelX + 5, plotTop - 3, 0xFFB8C2CC);
        context.drawTextWithShadow(client.textRenderer, formatPrice(min), panelX + 5, plotBottom - 7, 0xFFB8C2CC);

        if (history.cachedAverage > 0) {
            int y = plotBottom - (int)((history.cachedAverage - min) / (max - min) * (plotBottom - plotTop));
            drawHorizontalLine(context, plotLeft, plotRight, y, 0xFF65D98A);
        }
        if (history.normalPrice != null) {
            int y = plotBottom - (int)((history.normalPrice - min) / (max - min) * (plotBottom - plotTop));
            drawHorizontalLine(context, plotLeft, plotRight, y, 0xFFFFB84D);
        }

        int previousX = -1;
        int previousY = -1;
        for (int i = 0; i < samples.size(); i++) {
            PriceSample sample = samples.get(i);
            int pointX = samples.size() == 1 ? (plotLeft + plotRight) / 2
                    : plotLeft + (plotRight - plotLeft) * i / (samples.size() - 1);
            int pointY = plotBottom - (int)((sample.unitPrice - min) / (max - min) * (plotBottom - plotTop));
            if (previousX >= 0) drawLine(context, previousX, previousY, pointX, pointY, 0xFF42D9C8);
            context.fill(pointX - 2, pointY - 2, pointX + 3, pointY + 3, 0xFFFFD166);

            previousX = pointX;
            previousY = pointY;
        }

        int legendY = panelY + 105;
        drawLegend(context, client, panelX + 10, legendY, 0xFF42D9C8, "\u55ae\u50f9");
        if (history.cachedAverage > 0) drawLegend(context, client, panelX + 75, legendY, 0xFF65D98A, "\u5747\u50f9 " + formatPrice(history.cachedAverage));
        if (history.normalPrice != null) drawLegend(context, client, panelX + 150, legendY, 0xFFFFB84D, "\u6b63\u5e38 " + formatPrice(history.normalPrice));
        String firstTime = formatSampleTime(samples.get(0).capturedAt);
        String lastTime = formatSampleTime(samples.get(samples.size() - 1).capturedAt);
        context.drawTextWithShadow(client.textRenderer, firstTime, plotLeft, panelY + 124, 0xFFB8C2CC);
        int lastWidth = client.textRenderer.getWidth(lastTime);
        context.drawTextWithShadow(client.textRenderer, lastTime, plotRight - lastWidth, panelY + 124, 0xFFB8C2CC);
    }

    private static String formatSampleTime(long timestamp) {
        return SAMPLE_TIME_FORMATTER.format(java.time.Instant.ofEpochMilli(timestamp));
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

    private static void drawHorizontalLine(DrawContext context, int left, int right, int y, int color) {
        for (int x = left; x < right; x += 4) context.fill(x, y, Math.min(x + 2, right), y + 1, color);
    }

    private static void drawLegend(DrawContext context, MinecraftClient client, int x, int y, int color, String label) {
        context.fill(x, y + 3, x + 8, y + 5, color);
        context.drawTextWithShadow(client.textRenderer, label, x + 11, y, 0xFFE3E8EF);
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

    public static boolean setNormalPriceForHoveredItem(double price) {
        String key = currentMarketTooltipKey;
        if (key == null) return false;
        ProductHistory history = price == -1 ? HISTORY.get(key) : HISTORY.computeIfAbsent(key, ignored -> new ProductHistory());
        if (history == null) return false;
        history.displayName = currentMarketDisplayName;
        history.normalPrice = price == -1 ? null : price;
        recalculateStats(history);
        saveHistory();
        return true;
    }

    private static void recalculateStats(ProductHistory history) {
        List<PriceSample> samples = history.samples;
        List<Double> prices = samples.stream().map(sample -> sample.unitPrice).sorted().toList();
        if (prices.isEmpty()) {
            history.cachedAverage = 0;
            history.cachedIncluded = 0;
            return;
        }
        if (history.normalPrice == null && prices.size() < 5) {
            history.cachedAverage = prices.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            history.cachedIncluded = prices.size();
            return;
        }

        double center = history.normalPrice == null ? median(prices) : history.normalPrice;
        List<Double> deviations = prices.stream().map(price -> Math.abs(price - center)).sorted().toList();
        double mad = median(deviations);
        if (mad == 0) {
            List<Double> included = prices.stream().filter(price -> Math.abs(price - center) == median(deviations)).toList();
            history.cachedAverage = included.stream().mapToDouble(Double::doubleValue).average().orElse(center);
            history.cachedIncluded = included.size();
            return;
        }

        double cutoff = 3.0 * 1.4826 * mad;
        List<Double> included = prices.stream().filter(price -> Math.abs(price - center) <= cutoff).toList();
        history.cachedAverage = included.stream().mapToDouble(Double::doubleValue).average().orElse(center);
        history.cachedIncluded = included.size();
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
                Map<String, Map<Long, Integer>> listingCountsByScan = new HashMap<>();
                long now = System.currentTimeMillis();
                for (Map.Entry<String, ProductHistory> entry : loaded.entrySet()) {
                    ProductHistory product = entry.getValue();
                    if (product == null || product.samples == null) continue;
                    for (PriceSample sample : product.samples) {
                        if (now - sample.capturedAt <= LISTING_DEDUPE_WINDOW_MS && sample.capturedAt <= now) {
                            String signature = listingSignature(entry.getKey(), sample.totalPrice, sample.quantity,
                                    sample.seller == null ? "" : sample.seller);
                            listingCountsByScan.computeIfAbsent(signature, ignored -> new HashMap<>())
                                    .merge(sample.capturedAt, 1, Integer::sum);
                        }
                    }
                    recalculateStats(product);
                    HISTORY.put(entry.getKey(), product);
                }
                for (Map.Entry<String, Map<Long, Integer>> entry : listingCountsByScan.entrySet()) {
                    int maxCount = entry.getValue().values().stream().mapToInt(Integer::intValue).max().orElse(0);
                    long latestSeen = entry.getValue().keySet().stream().mapToLong(Long::longValue).max().orElse(now);
                    SEEN_LISTINGS.put(entry.getKey(), new SeenListing(maxCount, latestSeen));
                }
            }
        } catch (IOException | RuntimeException exception) {
            System.err.println("Could not load auction price history: " + exception.getMessage());
        }
    }

    private static void loadSeenListings() {
        if (!Files.exists(SEEN_FILE)) return;
        try {
            Map<String, SeenListing> loaded = GSON.fromJson(Files.readString(SEEN_FILE), SEEN_TYPE);
            if (loaded != null) {
                SEEN_LISTINGS.clear();
                SEEN_LISTINGS.putAll(loaded);
            }
        } catch (IOException | RuntimeException exception) {
            System.err.println("Could not load auction listing scan state: " + exception.getMessage());
        }
    }

    private static void saveSeenListings() {
        Map<String, SeenListing> snapshot = new HashMap<>(SEEN_LISTINGS);
        HISTORY_WRITER.execute(() -> {
            try {
                Files.createDirectories(SEEN_FILE.getParent());
                Files.writeString(SEEN_FILE, GSON.toJson(snapshot, SEEN_TYPE));
            } catch (IOException exception) {
                System.err.println("Could not save auction listing scan state: " + exception.getMessage());
            }
        });
    }

    private static void saveHistory() {
        historyDirty = true;
    }

    private static void writeHistorySnapshot() {
        Map<String, ProductHistory> snapshot = new HashMap<>(HISTORY.size());
        for (Map.Entry<String, ProductHistory> entry : HISTORY.entrySet()) {
            ProductHistory source = entry.getValue();
            ProductHistory copy = new ProductHistory();
            copy.displayName = source.displayName;
            copy.samples = new ArrayList<>(source.samples);
            copy.normalPrice = source.normalPrice;
            copy.cachedAverage = source.cachedAverage;
            copy.cachedIncluded = source.cachedIncluded;
            snapshot.put(entry.getKey(), copy);
        }
        HISTORY_WRITER.execute(() -> writeHistory(GSON.toJson(snapshot, HISTORY_TYPE)));
    }

    private static void writeHistory(String snapshot) {
        try {
            Files.createDirectories(HISTORY_FILE.getParent());
            Files.writeString(HISTORY_FILE, snapshot);
        } catch (IOException exception) {
            System.err.println("Could not save auction price history: " + exception.getMessage());
        }
    }

    private static final class ProductHistory {
        String displayName;
        List<PriceSample> samples = new ArrayList<>();
        Double normalPrice;
        double cachedAverage;
        long cachedIncluded;
    }

    private static final class PriceSample {
        double totalPrice;
        int quantity;
        double unitPrice;
        long capturedAt;
        String seller;
        Integer slotId;

        PriceSample(double totalPrice, int quantity, double unitPrice, long capturedAt, String seller, Integer slotId) {
            this.totalPrice = totalPrice;
            this.quantity = quantity;
            this.unitPrice = unitPrice;
            this.capturedAt = capturedAt;
            this.seller = seller;
            this.slotId = slotId;
        }
    }

    private record SeenListing(int count, long lastSeen) {}
    private record ListingCandidate(String itemKey, String displayName, double totalPrice, int quantity, String seller) {}
    private record CachedSlot(int fingerprint, int count, ListingCandidate candidate) {}
}
