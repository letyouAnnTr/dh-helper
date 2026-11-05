package tw.goodw.dirthelper;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.ArrayList;
import java.util.List;

public class DirtHelperTutorialScreen extends Screen {

    public record TutorialPage(String title, Item headerIcon, List<FeatureCard> cards) {}
    public record FeatureCard(Item icon, String name, String description) {}

    private final List<TutorialPage> pages = new ArrayList<>();
    private int currentPage = 0;

    private int panelWidth = 390;
    private int panelHeight = 250;
    private int panelX;
    private int panelY;

    private ButtonWidget prevBtn;
    private ButtonWidget nextBtn;

    public DirtHelperTutorialScreen() {
        super(Text.literal("DirtHelper Tutorial"));
        buildTutorialContent();
    }

    private void buildTutorialContent() {
        // 第一頁：每日戰報
        pages.add(new TutorialPage(
                "🌟 每日戰報與數據統計",
                Items.NETHER_STAR,
                List.of(
                        new FeatureCard(Items.WRITABLE_BOOK, "自動數據統計", "無需手動記錄！自動追蹤挖礦、農耕、地牢與考古等 11 大類別數據。"),
                        new FeatureCard(Items.EMERALD, "/dh daily 戰報", "隨時輸入 /dh daily 開啟視覺化數據面板，當天成長項目以綠底高亮呈現。")
                )
        ));

        // 第二頁：地牢軌跡與小地圖 (Dungeon Trail & Map HUD)
        pages.add(new TutorialPage(
                "⚔️ 地牢探險與軌跡導航",
                Items.LANTERN,
                List.of(
                        new FeatureCard(Items.COMPASS, "地牢小地圖 HUD", "畫面即時顯示地牢地圖與周圍標記，探索迷宮不再迷路。"),
                        new FeatureCard(Items.GLOWSTONE_DUST, "地牢走過軌跡", "自動記錄並渲染走過的路徑與生成點標記，防止重複走回頭路。")
                )
        ));

        // 第三頁：釣魚與魚潮 (Fish Tide & Auto Bait)
        pages.add(new TutorialPage(
                "🎣 釣魚與魚潮即時助手",
                Items.FISHING_ROD,
                List.of(
                        new FeatureCard(Items.TROPICAL_FISH, "魚潮廣播提醒", "即時監看伺服器魚潮狀態，出現特殊魚潮時第一時間提示。"),
                        new FeatureCard(Items.FISHING_ROD, "自動補充魚餌", "釣魚時當副手的魚餌耗盡，模組會自動從背包補滿同款魚餌。")
                )
        ));

        // 第四頁：自動販售與拍賣場 (Auto Sell & Auction Tracker)
        pages.add(new TutorialPage(
                "💰 自動販售與拍賣行情",
                Items.GOLD_INGOT,
                List.of(
                        new FeatureCard(Items.GOLD_NUGGET, "一鍵販售與黑名單", "配合 /dh blacklist 可設置保留物品，防止貴重寶物被自動販售賣掉。"),
                        new FeatureCard(Items.SPYGLASS, "拍賣場價格追蹤", "自動記錄與比對拍賣場歷史物品價格，快速抓出低價高值商品。")
                )
        ));

        // 第五頁：自動工具與零感同步
        pages.add(new TutorialPage(
                "🛠️ 自動工具與背景同步",
                Items.CRAFTING_TABLE,
                List.of(
                        new FeatureCard(Items.DIAMOND_PICKAXE, "自動切換工具", "挖掘不同方塊時自動切換至最適當的工具，節省手動切換時間。"),
                        new FeatureCard(Items.CLOCK, "零感背景同步", "每天首次登入與凌晨 00:00 跨日，模組會自動在背景秒讀秒關 /profile。")
                )
        ));
    }

    @Override
    protected void init() {
        super.init();
        this.panelX = (this.width - this.panelWidth) / 2;
        this.panelY = (this.height - this.panelHeight) / 2;

        this.prevBtn = this.addDrawableChild(ButtonWidget.builder(Text.literal("◄ 上一步"), btn -> {
            if (currentPage > 0) {
                currentPage--;
                updateButtonStates();
            }
        }).dimensions(panelX + 16, panelY + panelHeight - 28, 75, 20).build());

        this.nextBtn = this.addDrawableChild(ButtonWidget.builder(Text.literal("下一步 ►"), btn -> {
            if (currentPage < pages.size() - 1) {
                currentPage++;
                updateButtonStates();
            } else {
                finishTutorial();
            }
        }).dimensions(panelX + panelWidth - 91, panelY + panelHeight - 28, 75, 20).build());

        this.addDrawableChild(ButtonWidget.builder(Text.literal("跳過教學"), btn -> finishTutorial())
                .dimensions(panelX + (panelWidth - 70) / 2, panelY + panelHeight - 28, 70, 20)
                .build());

        updateButtonStates();
    }

    private void updateButtonStates() {
        if (prevBtn != null) prevBtn.active = (currentPage > 0);
        if (nextBtn != null) {
            if (currentPage == pages.size() - 1) {
                nextBtn.setMessage(Text.literal("開始體驗！").formatted(Formatting.GREEN));
            } else {
                nextBtn.setMessage(Text.literal("下一步 ►"));
            }
        }
    }

    private void finishTutorial() {
        DailyStatsTracker.setTutorialCompleted(true);
        this.close();
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        super.renderBackground(context, mouseX, mouseY, delta);

        context.fill(panelX, panelY, panelX + panelWidth, panelY + panelHeight, 0xF010141C);
        drawBorder(context, panelX, panelY, panelWidth, panelHeight, 0xFFFFAA00);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);

        TutorialPage page = pages.get(currentPage);

        // 1. 頁面標題列與大圖示
        context.drawItem(new ItemStack(page.headerIcon()), panelX + 16, panelY + 10);
        context.drawTextWithShadow(this.textRenderer, Text.literal(page.title()).formatted(Formatting.GOLD, Formatting.BOLD),
                panelX + 38, panelY + 14, 0xFFFFFFFF);
        context.fill(panelX + 15, panelY + 30, panelX + panelWidth - 15, panelY + 31, 0x40FFFFFF);

        // 2. 頁碼標示 (1 / 5)
        String pageStr = (currentPage + 1) + " / " + pages.size();
        context.drawCenteredTextWithShadow(this.textRenderer, Text.literal(pageStr).formatted(Formatting.GRAY),
                panelX + panelWidth / 2, panelY + panelHeight - 40, 0x888888);

        // 3. 渲染圖文卡片
        int startY = panelY + 38;
        List<FeatureCard> cards = page.cards();

        for (int i = 0; i < cards.size(); i++) {
            FeatureCard card = cards.get(i);
            int cardY = startY + i * 66;

            context.fill(panelX + 16, cardY, panelX + panelWidth - 16, cardY + 60, 0x601E293B);
            drawBorder(context, panelX + 16, cardY, panelWidth - 32, 60, 0x30FFFFFF);

            context.drawItem(new ItemStack(card.icon()), panelX + 24, cardY + 14);

            context.drawTextWithShadow(this.textRenderer, Text.literal(card.name()).formatted(Formatting.YELLOW, Formatting.BOLD),
                    panelX + 48, cardY + 10, 0xFFFFFFFF);

            int maxTextWidth = panelWidth - 75;
            List<OrderedText> wrappedLines = this.textRenderer.wrapLines(Text.literal(card.description()).formatted(Formatting.GRAY), maxTextWidth);

            int lineY = cardY + 24;
            for (OrderedText line : wrappedLines) {
                context.drawTextWithShadow(this.textRenderer, line, panelX + 48, lineY, 0xFFCCCCCC);
                lineY += 10;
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