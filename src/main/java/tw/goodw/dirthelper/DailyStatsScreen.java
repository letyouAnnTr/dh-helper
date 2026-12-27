package tw.goodw.dirthelper;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.*;

public class DailyStatsScreen extends Screen {

    public record StatItem(String displayName, long base, long current, long diff) {}
    public record CategorySeries(String seriesName, Item iconItem, List<StatItem> items) {}

    private final List<CategorySeries> seriesList = new ArrayList<>();
    private final Map<String, Double> scrollOffsets = new HashMap<>();

    private static final int SERIES_PER_PAGE = 4;
    private int currentPage = 0;
    private int maxPages = 1;

    private int panelWidth = 440;
    private int panelHeight = 280;
    private int panelX;
    private int panelY;

    // 🎯 日期切換與按鈕元件
    private boolean isViewingToday = true;
    private ButtonWidget yesterdayBtn;
    private ButtonWidget todayBtn;
    private ButtonWidget prevBtn;
    private ButtonWidget nextBtn;

    public DailyStatsScreen() {
        super(Text.literal("Daily Stats"));
    }

    @Override
    protected void init() {
        super.init();

        this.panelX = (this.width - this.panelWidth) / 2;
        this.panelY = (this.height - this.panelHeight) / 2;

        int topBtnY = panelY + 6;

        // 🎯 頂部日期切換按鈕
        this.yesterdayBtn = this.addDrawableChild(ButtonWidget.builder(Text.literal("◄ 昨天"), btn -> {
            if (isViewingToday) {
                isViewingToday = false;
                buildSeriesData();
            }
        }).dimensions(panelX + 10, topBtnY, 60, 16).build());

        this.todayBtn = this.addDrawableChild(ButtonWidget.builder(Text.literal("今天 ►"), btn -> {
            if (!isViewingToday) {
                isViewingToday = true;
                buildSeriesData();
            }
        }).dimensions(panelX + panelWidth - 70, topBtnY, 60, 16).build());

        // 底部導覽按鈕
        int buttonY = panelY + panelHeight - 26;

        this.prevBtn = this.addDrawableChild(ButtonWidget.builder(Text.literal("◄ 上一頁"), btn -> {
            if (currentPage > 0) {
                currentPage--;
                updateButtonStates();
            }
        }).dimensions(panelX + 16, buttonY, 75, 20).build());

        this.nextBtn = this.addDrawableChild(ButtonWidget.builder(Text.literal("下一頁 ►"), btn -> {
            if (currentPage < maxPages - 1) {
                currentPage++;
                updateButtonStates();
            }
        }).dimensions(panelX + panelWidth - 91, buttonY, 75, 20).build());

        this.addDrawableChild(ButtonWidget.builder(Text.literal("關閉"), btn -> this.close())
                .dimensions(panelX + (panelWidth - 80) / 2, buttonY, 80, 20)
                .build());

        buildSeriesData();
    }

    private void updateButtonStates() {
        if (prevBtn != null) prevBtn.active = (currentPage > 0);
        if (nextBtn != null) nextBtn.active = (currentPage < maxPages - 1);
        if (yesterdayBtn != null) yesterdayBtn.active = isViewingToday;
        if (todayBtn != null) todayBtn.active = !isViewingToday;
    }

    private void buildSeriesData() {
        seriesList.clear();

        // 🎯 依目前選取的檢視模式切換數據來源 (今天 vs 昨天)
        Map<String, Long> currMap = isViewingToday ? DailyStatsTracker.CURRENT_STATS : DailyStatsTracker.YESTERDAY_CURRENT;
        Map<String, Long> baseMap = isViewingToday ? DailyStatsTracker.BASELINE_STATS : DailyStatsTracker.YESTERDAY_BASELINE;
        Map<String, Long> mapStats = isViewingToday ? TreasureMapTracker.TODAY_MAP_STATS : DailyStatsTracker.YESTERDAY_MAP_STATS;

        Map<String, List<DailyStatsTracker.StatMeta>> grouped = new LinkedHashMap<>();
        for (DailyStatsTracker.StatMeta meta : DailyStatsTracker.METAS) {
            grouped.computeIfAbsent(meta.category(), k -> new ArrayList<>()).add(meta);
        }

        CategorySeries treasureMapSeries = null;

        for (Map.Entry<String, List<DailyStatsTracker.StatMeta>> entry : grouped.entrySet()) {
            String category = entry.getKey();
            List<DailyStatsTracker.StatMeta> metas = entry.getValue();

            List<StatItem> statItems = new ArrayList<>();
            for (DailyStatsTracker.StatMeta meta : metas) {
                long current = currMap.getOrDefault(meta.key(), 0L);

                // 藏寶圖數據相容抓取
                if (current == 0L && mapStats != null) {
                    current = mapStats.getOrDefault(meta.key(), 0L);
                    if (current == 0L) {
                        String shortKey = meta.key().replace("藏寶圖_詳細_", "").replace("藏寶圖_品質_", "");
                        current = mapStats.getOrDefault(shortKey, 0L);
                    }
                }

                long base = baseMap.getOrDefault(meta.key(), 0L);
                long diff = Math.max(0, current - base);
                statItems.add(new StatItem(meta.displayName(), base, current, diff));
            }

            Item icon = getIconForCategory(category);
            CategorySeries series = new CategorySeries(category, icon, statItems);
            if (category.contains("藏寶圖")) {
                treasureMapSeries = series;
            } else {
                seriesList.add(series);
            }
        }

        if (treasureMapSeries != null) {
            seriesList.add(treasureMapSeries);
        }

        this.maxPages = (int) Math.ceil((double) seriesList.size() / SERIES_PER_PAGE);
        if (this.maxPages < 1) this.maxPages = 1;
        if (currentPage >= maxPages) currentPage = maxPages - 1;

        updateButtonStates();
    }

    private Item getIconForCategory(String category) {
        if (category.contains("挖土")) return Items.DIRT;
        if (category.contains("挖礦")) return Items.DIAMOND_PICKAXE;
        if (category.contains("農耕")) return Items.GOLDEN_HOE;
        if (category.contains("狩獵")) return Items.BOW;
        if (category.contains("釣魚")) return Items.FISHING_ROD;
        if (category.contains("潛水")) return Items.TRIDENT;
        if (category.contains("伐木")) return Items.IRON_AXE;
        if (category.contains("尋寶")) return Items.COMPASS;
        if (category.contains("考古")) return Items.BRUSH;
        if (category.contains("地牢")) return Items.NETHERITE_SWORD;
        if (category.contains("競技")) return Items.FEATHER;
        if (category.contains("桌遊")) return Items.CLOCK;
        if (category.contains("藏寶圖")) return Items.MAP;
        return Items.BOOK;
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderBackground(context, mouseX, mouseY, delta);
        context.fill(panelX, panelY, panelX + panelWidth, panelY + panelHeight, 0xF010141C);
        drawBorder(context, panelX, panelY, panelWidth, panelHeight, 0xFF445566);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);

        // 🎯 動態日期標題顯示
        String dateStr = isViewingToday ? DailyStatsTracker.currentDateStr : DailyStatsTracker.yesterdayDateStr;
        if (dateStr == null || dateStr.isEmpty()) {
            dateStr = isViewingToday ? java.time.LocalDate.now().toString() : java.time.LocalDate.now().minusDays(1).toString();
        }

        String titleText = (isViewingToday ? "📊 今日數據戰報 (" : "📊 昨日數據戰報 (") + dateStr + ")";
        Formatting titleColor = isViewingToday ? Formatting.GOLD : Formatting.AQUA;

        context.drawCenteredTextWithShadow(this.textRenderer,
                Text.literal(titleText).formatted(titleColor, Formatting.BOLD),
                panelX + panelWidth / 2, panelY + 8, 0xFFFFFFFF);

        String pageStr = String.format("頁碼: %d / %d", currentPage + 1, maxPages);
        context.drawCenteredTextWithShadow(this.textRenderer, Text.literal(pageStr).formatted(Formatting.GRAY),
                panelX + panelWidth / 2, panelY + panelHeight - 40, 0xFFAAAAAA);

        int startIndex = currentPage * SERIES_PER_PAGE;
        int endIndex = Math.min(seriesList.size(), startIndex + SERIES_PER_PAGE);

        for (int i = startIndex; i < endIndex; i++) {
            int indexInPage = i - startIndex;
            CategorySeries series = seriesList.get(i);

            int col = indexInPage % 2;
            int row = indexInPage / 2;

            int cardWidth = 200;
            int cardHeight = 104;
            int cardX = panelX + 14 + col * (cardWidth + 12);
            int cardY = panelY + 24 + row * (cardHeight + 8);

            context.fill(cardX, cardY, cardX + cardWidth, cardY + cardHeight, 0x80000000);
            drawBorder(context, cardX, cardY, cardWidth, cardHeight, 0xFF334455);

            context.drawItem(new ItemStack(series.iconItem()), cardX + 4, cardY + 4);
            context.drawTextWithShadow(this.textRenderer, Text.literal(series.seriesName()).formatted(Formatting.YELLOW, Formatting.BOLD),
                    cardX + 24, cardY + 8, 0xFFFFFFFF);

            boolean isTreasureMap = series.seriesName().contains("藏寶圖");

            if (isTreasureMap) {
                // 🎯 藏寶圖專用：橫排精緻渲染
                Map<String, Long> mapValues = new HashMap<>();
                for (StatItem item : series.items()) {
                    mapValues.put(item.displayName(), item.current());
                }

                int totalRows = 3 + 7;
                int visibleHeight = 72;
                int rowHeight = 14;
                int totalContentHeight = totalRows * rowHeight;
                int maxScroll = Math.max(0, totalContentHeight - visibleHeight);

                double scroll = Math.max(0, Math.min(maxScroll, scrollOffsets.getOrDefault(series.seriesName(), 0.0)));
                int contentY = cardY + 24;

                context.enableScissor(cardX + 2, contentY, cardX + cardWidth - 6, cardY + cardHeight - 4);

                // Row 0: 獲得總數
                int r0Y = (int) (contentY + 0 * rowHeight - scroll);
                if (r0Y + 12 >= contentY && r0Y <= cardY + cardHeight - 4) {
                    long total = mapValues.getOrDefault("獲得總數", 0L);
                    context.drawTextWithShadow(this.textRenderer, "獲得總數:", cardX + 6, r0Y, 0xFFAAAAAA);
                    context.drawTextWithShadow(this.textRenderer, String.format("%,d", total), cardX + 62, r0Y, 0xFFFFAA00);
                }

                // Row 1: 品質總計 (破舊 / 古老 / 傳說)
                int r1Y = (int) (contentY + 1 * rowHeight - scroll);
                if (r1Y + 12 >= contentY && r1Y <= cardY + cardHeight - 4) {
                    long p = mapValues.getOrDefault("破舊總計", 0L);
                    long g = mapValues.getOrDefault("古老總計", 0L);
                    long c = mapValues.getOrDefault("傳說總計", 0L);

                    context.drawTextWithShadow(this.textRenderer, "破:", cardX + 6, r1Y, 0xFFFFFF55);
                    context.drawTextWithShadow(this.textRenderer, String.valueOf(p), cardX + 22, r1Y, 0xFFFFFF55);

                    context.drawTextWithShadow(this.textRenderer, "古:", cardX + 54, r1Y, 0xFFFF55FF);
                    context.drawTextWithShadow(this.textRenderer, String.valueOf(g), cardX + 70, r1Y, 0xFFFF55FF);

                    context.drawTextWithShadow(this.textRenderer, "傳:", cardX + 102, r1Y, 0xFFFFAA00);
                    context.drawTextWithShadow(this.textRenderer, String.valueOf(c), cardX + 118, r1Y, 0xFFFFAA00);
                }

                // Row 2: 分隔線標題
                int r2Y = (int) (contentY + 2 * rowHeight - scroll);
                if (r2Y + 12 >= contentY && r2Y <= cardY + cardHeight - 4) {
                    context.drawTextWithShadow(this.textRenderer, "── 各活動掉落 ──", cardX + 46, r2Y, 0xFF667788);
                }

                // Row 3 ~ 9: 7 大活動橫向數據
                String[] acts = {"挖土", "釣魚", "考古", "農耕", "挖礦", "狩獵", "其他"};
                for (int a = 0; a < acts.length; a++) {
                    String act = acts[a];
                    int actY = (int) (contentY + (3 + a) * rowHeight - scroll);
                    if (actY + 12 >= contentY && actY <= cardY + cardHeight - 4) {
                        long p = mapValues.getOrDefault(act + "-破舊", 0L);
                        long g = mapValues.getOrDefault(act + "-古老", 0L);
                        long c = mapValues.getOrDefault(act + "-傳說", 0L);

                        context.drawTextWithShadow(this.textRenderer, act, cardX + 6, actY, 0xFFDDDDDD);

                        context.drawTextWithShadow(this.textRenderer, "破:", cardX + 38, actY, 0xFFAAAAAA);
                        context.drawTextWithShadow(this.textRenderer, String.valueOf(p), cardX + 52, actY, 0xFFFFFF55);

                        context.drawTextWithShadow(this.textRenderer, "古:", cardX + 80, actY, 0xFFAAAAAA);
                        context.drawTextWithShadow(this.textRenderer, String.valueOf(g), cardX + 94, actY, 0xFFFF55FF);

                        context.drawTextWithShadow(this.textRenderer, "傳:", cardX + 122, actY, 0xFFAAAAAA);
                        context.drawTextWithShadow(this.textRenderer, String.valueOf(c), cardX + 136, actY, 0xFFFFAA00);
                    }
                }

                context.disableScissor();

                // 滾動條
                if (maxScroll > 0) {
                    int barX = cardX + cardWidth - 5;
                    int barY = contentY;
                    int barHeight = cardHeight - 28;

                    context.fill(barX, barY, barX + 2, barY + barHeight, 0x40FFFFFF);

                    int thumbHeight = Math.max(8, (int) ((double) visibleHeight / totalContentHeight * barHeight));
                    int thumbY = barY + (int) ((scroll / maxScroll) * (barHeight - thumbHeight));
                    context.fill(barX, thumbY, barX + 2, thumbY + thumbHeight, 0xFFFFAA00);
                }
            } else {
                // 🎯 一般數據卡片：雙欄渲染
                List<StatItem> items = series.items();
                int totalRows = (items.size() + 1) / 2;
                int visibleHeight = 72;
                int totalContentHeight = totalRows * 15;
                int maxScroll = Math.max(0, totalContentHeight - visibleHeight);

                double scroll = Math.max(0, Math.min(maxScroll, scrollOffsets.getOrDefault(series.seriesName(), 0.0)));
                int contentY = cardY + 24;

                context.enableScissor(cardX + 2, contentY, cardX + cardWidth - 6, cardY + cardHeight - 4);

                for (int j = 0; j < items.size(); j++) {
                    StatItem item = items.get(j);
                    int subCol = j % 2;
                    int subRow = j / 2;

                    int itemX = cardX + 6 + subCol * 96;
                    int itemY = (int) (contentY + subRow * 15 - scroll);

                    if (itemY + 12 >= contentY && itemY <= cardY + cardHeight - 4) {
                        int valColor = item.displayName().contains("總數") ? 0xFFFFAA00 : 0xFF55FF55;
                        context.drawTextWithShadow(this.textRenderer, item.displayName() + ":", itemX, itemY, 0xFFAAAAAA);
                        context.drawTextWithShadow(this.textRenderer, String.format("%,d", item.diff()), itemX + 60, itemY, valColor);
                    }
                }

                context.disableScissor();

                if (maxScroll > 0) {
                    int barX = cardX + cardWidth - 5;
                    int barY = contentY;
                    int barHeight = cardHeight - 28;

                    context.fill(barX, barY, barX + 2, barY + barHeight, 0x40FFFFFF);

                    int thumbHeight = Math.max(8, (int) ((double) visibleHeight / totalContentHeight * barHeight));
                    int thumbY = barY + (int) ((scroll / maxScroll) * (barHeight - thumbHeight));
                    context.fill(barX, thumbY, barX + 2, thumbY + thumbHeight, 0xFFFFAA00);
                }
            }
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        int startIndex = currentPage * SERIES_PER_PAGE;
        int endIndex = Math.min(seriesList.size(), startIndex + SERIES_PER_PAGE);

        for (int i = startIndex; i < endIndex; i++) {
            int indexInPage = i - startIndex;
            CategorySeries series = seriesList.get(i);

            int col = indexInPage % 2;
            int row = indexInPage / 2;

            int cardWidth = 200;
            int cardHeight = 104;
            int cardX = panelX + 14 + col * (cardWidth + 12);
            int cardY = panelY + 24 + row * (cardHeight + 8);

            if (mouseX >= cardX && mouseX <= cardX + cardWidth && mouseY >= cardY && mouseY <= cardY + cardHeight) {
                int totalRows;
                int rowHeight;

                if (series.seriesName().contains("藏寶圖")) {
                    totalRows = 3 + 7;
                    rowHeight = 14;
                } else {
                    totalRows = (series.items().size() + 1) / 2;
                    rowHeight = 15;
                }

                int visibleHeight = 72;
                int totalContentHeight = totalRows * rowHeight;
                int maxScroll = Math.max(0, totalContentHeight - visibleHeight);

                if (maxScroll > 0) {
                    double current = scrollOffsets.getOrDefault(series.seriesName(), 0.0);
                    double next = Math.max(0, Math.min(maxScroll, current - verticalAmount * 12.0));
                    scrollOffsets.put(series.seriesName(), next);
                    return true;
                }
            }
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    private void drawBorder(DrawContext context, int x, int y, int width, int height, int color) {
        context.fill(x, y, x + width, y + 1, color);
        context.fill(x, y + height - 1, x + width, y + height, color);
        context.fill(x, y, x + 1, y + height, color);
        context.fill(x + width - 1, y, x + width, y + height, color);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}