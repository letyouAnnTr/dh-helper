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

    // 系列分組數據結構
    public record StatItem(String displayName, long base, long current, long diff) {}
    public record CategorySeries(String seriesName, Item iconItem, List<StatItem> items) {}

    private final List<CategorySeries> seriesList = new ArrayList<>();
    private static final int SERIES_PER_PAGE = 2; // 每頁顯示 2 個大系列區塊

    private int currentPage = 0;
    private int maxPages = 1;

    private int panelWidth = 370;
    private int panelHeight = 250;
    private int panelX;
    private int panelY;

    private ButtonWidget prevBtn;
    private ButtonWidget nextBtn;

    public DailyStatsScreen() {
        super(Text.literal("Daily Stats"));
        buildSeriesData();
    }

    /**
     * 🎯 將所有數據依照 Profile 圖示與系列進行整合
     */
    private void buildSeriesData() {
        Map<String, List<DailyStatsTracker.StatMeta>> grouped = new LinkedHashMap<>();
        for (DailyStatsTracker.StatMeta meta : DailyStatsTracker.METAS) {
            grouped.computeIfAbsent(meta.category(), k -> new ArrayList<>()).add(meta);
        }

        // 對應伺服器 /profile 容器內的真實物品圖示
        Map<String, Item> iconMap = new HashMap<>();
        iconMap.put("⛏️ 挖土", Items.DIRT);
        iconMap.put("⛏️ 挖礦", Items.IRON_PICKAXE);
        iconMap.put("🌾 農耕", Items.WHEAT);
        iconMap.put("🏹 狩獵", Items.BOW);
        iconMap.put("🎣 釣魚", Items.FISHING_ROD);
        iconMap.put("🗺️ 尋寶", Items.COMPASS);
        iconMap.put("🏺 考古", Items.BRUSH);
        iconMap.put("⚔️ 地牢", Items.LANTERN);
        iconMap.put("🏆 競技", Items.DIAMOND_SWORD);
        iconMap.put("🎲 桌遊", Items.BAMBOO);
        iconMap.put("📜 其他", Items.LECTERN);

        for (Map.Entry<String, List<DailyStatsTracker.StatMeta>> entry : grouped.entrySet()) {
            String categoryName = entry.getKey();
            Item iconItem = iconMap.getOrDefault(categoryName, Items.PAPER);

            List<StatItem> itemList = new ArrayList<>();
            for (DailyStatsTracker.StatMeta meta : entry.getValue()) {
                long current = DailyStatsTracker.CURRENT_STATS.getOrDefault(meta.key(), 0L);
                long base = DailyStatsTracker.BASELINE_STATS.getOrDefault(meta.key(), current);
                long diff = current - base;
                itemList.add(new StatItem(meta.displayName(), base, current, diff));
            }

            seriesList.add(new CategorySeries(categoryName, iconItem, itemList));
        }

        this.maxPages = Math.max(1, (int) Math.ceil((double) seriesList.size() / SERIES_PER_PAGE));
    }

    @Override
    protected void init() {
        super.init();
        this.panelWidth = 370;
        this.panelHeight = 250;
        this.panelX = (this.width - this.panelWidth) / 2;
        this.panelY = (this.height - this.panelHeight) / 2;

        // ◄ 上一頁按鈕
        this.prevBtn = this.addDrawableChild(ButtonWidget.builder(Text.literal("◄"), btn -> {
            if (currentPage > 0) {
                currentPage--;
                updateButtonStates();
            }
        }).dimensions(panelX + 16, panelY + panelHeight - 28, 30, 20).build());

        // ► 下一頁按鈕
        this.nextBtn = this.addDrawableChild(ButtonWidget.builder(Text.literal("►"), btn -> {
            if (currentPage < maxPages - 1) {
                currentPage++;
                updateButtonStates();
            }
        }).dimensions(panelX + panelWidth - 46, panelY + panelHeight - 28, 30, 20).build());

        // 關閉按鈕
        this.addDrawableChild(ButtonWidget.builder(Text.literal("關閉"), btn -> this.close())
                .dimensions(panelX + (panelWidth - 70) / 2, panelY + panelHeight - 28, 70, 20)
                .build());

        updateButtonStates();
    }

    private void updateButtonStates() {
        if (prevBtn != null) prevBtn.active = (currentPage > 0);
        if (nextBtn != null) nextBtn.active = (currentPage < maxPages - 1);
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderBackground(context, mouseX, mouseY, delta);

        // 主背景黑金框
        context.fill(panelX, panelY, panelX + panelWidth, panelY + panelHeight, 0xF010141C);
        drawBorder(context, panelX, panelY, panelWidth, panelHeight, 0xFFFFAA00);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);

        // 1. 標題與頁碼
        String titleText = "📊 今日數據戰報 (" + DailyStatsTracker.currentDateStr + ")";
        context.drawCenteredTextWithShadow(this.textRenderer, Text.literal(titleText).formatted(Formatting.GOLD, Formatting.BOLD),
                panelX + panelWidth / 2, panelY + 10, 0xFFFFFFFF);
        context.fill(panelX + 15, panelY + 24, panelX + panelWidth - 15, panelY + 25, 0x40FFFFFF);

        String pageStr = (currentPage + 1) + " / " + maxPages;
        context.drawCenteredTextWithShadow(this.textRenderer, Text.literal(pageStr).formatted(Formatting.GRAY),
                panelX + panelWidth / 2, panelY + panelHeight - 22, 0xAAAAAA);

        // 2. 渲染系列區塊 (每頁 2 個)
        int startIndex = currentPage * SERIES_PER_PAGE;
        int endIndex = Math.min(seriesList.size(), startIndex + SERIES_PER_PAGE);

        int startY = panelY + 32;

        for (int i = startIndex; i < endIndex; i++) {
            CategorySeries series = seriesList.get(i);
            int indexInPage = i - startIndex;
            int cardY = startY + indexInPage * 92; // 系列卡片高度

            // 系列外框背景
            context.fill(panelX + 16, cardY, panelX + panelWidth - 16, cardY + 86, 0x501E293B);
            drawBorder(context, panelX + 16, cardY, panelWidth - 32, 86, 0x40FFFFFF);

            // 🎯 繪製 Minecraft 原生 3D 物品 Icon (Profile 物品)
            context.drawItem(new ItemStack(series.iconItem()), panelX + 22, cardY + 4);

            // 繪製系列標題 (例如: ⛏️ 挖土數據)
            context.drawTextWithShadow(this.textRenderer, Text.literal(series.seriesName() + "數據").formatted(Formatting.YELLOW, Formatting.BOLD),
                    panelX + 42, cardY + 8, 0xFFFFFFFF);

            // 繪製該系列下的所有子項目
            List<StatItem> items = series.items();
            int subStartX = panelX + 24;
            int subStartY = cardY + 26;
            int colWidth = (panelWidth - 60) / 2;

            for (int j = 0; j < items.size(); j++) {
                StatItem item = items.get(j);
                int col = j % 2;
                int row = j / 2;

                int itemX = subStartX + col * (colWidth + 8);
                int itemY = subStartY + row * 26;

                if (itemY + 22 > cardY + 84) break;

                // 子項目底框
                boolean hasDiff = item.diff() > 0;
                int subBg = hasDiff ? 0x70166534 : 0x300F172A;
                context.fill(itemX, itemY, itemX + colWidth, itemY + 22, subBg);

                // 項目名稱
                context.drawTextWithShadow(this.textRenderer, item.displayName(), itemX + 4, itemY + 3, 0xFFE0E0E0);

                // 增量與累計
                String diffStr = (hasDiff ? "+" : "") + String.format("%,d", item.diff());
                int diffWidth = this.textRenderer.getWidth(diffStr);
                int diffColor = hasDiff ? 0xFF55FF55 : 0xFF888888;
                context.drawTextWithShadow(this.textRenderer, diffStr, itemX + colWidth - diffWidth - 4, itemY + 3, diffColor);

                String detailStr = "累計: " + String.format("%,d", item.current());
                context.drawTextWithShadow(this.textRenderer, Text.literal(detailStr).formatted(Formatting.DARK_GRAY), itemX + 4, itemY + 12, 0x888888);
            }
        }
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