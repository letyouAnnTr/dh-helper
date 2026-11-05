package tw.goodw.dirthelper;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.ArrayList;
import java.util.List;

public class DirtHelperTutorialScreen extends Screen {

    public record TutorialPage(String title, Item headerIcon, List<FeatureCard> cards) {}
    public record FeatureCard(Item icon, String name, String description) {}

    private final List<TutorialPage> pages = new ArrayList<>();
    private int currentPage = 0;

    private int panelWidth = 380;
    private int panelHeight = 240;
    private int panelX;
    private int panelY;

    private ButtonWidget prevBtn;
    private ButtonWidget nextBtn;

    public DirtHelperTutorialScreen() {
        super(Text.literal("DirtHelper Tutorial"));
        buildTutorialContent();
    }

    private void buildTutorialContent() {
        // 第一頁：歡迎與核心理念
        pages.add(new TutorialPage(
                "🌟 歡迎使用 DirtHelper 助手",
                Items.NETHER_STAR,
                List.of(
                        new FeatureCard(Items.COMPASS, "自動數據統計", "無需手動記錄！模組會自動追蹤你每日的挖礦、農耕、地牢與考古進度。"),
                        new FeatureCard(Items.WRITABLE_BOOK, "每日戰報面板", "隨時輸入 /dh daily 開啟視覺化數據面板，掌握今日收益與累計成果。")
                )
        ));

        // 第二頁：背景自動同步機制
        pages.add(new TutorialPage(
                "🔄 背景自動同步機制",
                Items.CLOCK,
                List.of(
                        new FeatureCard(Items.COMMAND_BLOCK, "零感手動操作", "每天第一次登入與凌晨 00:00 跨日，模組會自動在背景發送 /profile <ID>。"),
                        new FeatureCard(Items.BARRIER, "秒讀秒關不干擾", "數據讀取只需 0.05 秒並自動關閉伺服器選單；若你在操作箱子會自動延後避讓。")
                )
        ));

        // 第三頁：戰報介面特色
        pages.add(new TutorialPage(
                "📊 戰報面板與卡片閱讀",
                Items.CHEST,
                List.of(
                        new FeatureCard(Items.GOLD_INGOT, "11 大數據系列", "涵蓋挖土、挖礦、農耕、狩獵、釣魚、尋寶、考古、地牢、競技、桌遊與其他。"),
                        new FeatureCard(Items.EMERALD, "增量高亮提示", "當天有成長的項目將以綠底高亮呈現 +增量；未變動項目呈現 +0，清爽不洗屏。")
                )
        ));

        // 第四頁：實用輔助功能
        pages.add(new TutorialPage(
                "🛠️ 更多實用自動化工具",
                Items.CRAFTING_TABLE,
                List.of(
                        new FeatureCard(Items.DIAMOND_PICKAXE, "自動切換工具", "挖掘不同方塊時，自動切換至最適當的工具。"),
                        new FeatureCard(Items.FISHING_ROD, "自動補充魚餌", "釣魚魚餌耗盡時自動補滿；支援黑名單過濾物品販售。")
                )
        ));
    }

    @Override
    protected void init() {
        super.init();
        this.panelX = (this.width - this.panelWidth) / 2;
        this.panelY = (this.height - this.panelHeight) / 2;

        // ◄ 上一步
        this.prevBtn = this.addDrawableChild(ButtonWidget.builder(Text.literal("◄ 上一步"), btn -> {
            if (currentPage > 0) {
                currentPage--;
                updateButtonStates();
            }
        }).dimensions(panelX + 16, panelY + panelHeight - 28, 75, 20).build());

        // 下一步 ► / 完成
        this.nextBtn = this.addDrawableChild(ButtonWidget.builder(Text.literal("下一步 ►"), btn -> {
            if (currentPage < pages.size() - 1) {
                currentPage++;
                updateButtonStates();
            } else {
                finishTutorial();
            }
        }).dimensions(panelX + panelWidth - 91, panelY + panelHeight - 28, 75, 20).build());

        // 跳過教學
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

        // 主面板黑金背景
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

        // 2. 頁碼標示 (1 / 4)
        String pageStr = (currentPage + 1) + " / " + pages.size();
        context.drawCenteredTextWithShadow(this.textRenderer, Text.literal(pageStr).formatted(Formatting.GRAY),
                panelX + panelWidth / 2, panelY + panelHeight - 40, 0x888888);

        // 3. 渲染圖文卡片 (每頁 2 張大卡片)
        int startY = panelY + 40;
        List<FeatureCard> cards = page.cards();

        for (int i = 0; i < cards.size(); i++) {
            FeatureCard card = cards.get(i);
            int cardY = startY + i * 65;

            // 卡片外框與背景
            context.fill(panelX + 16, cardY, panelX + panelWidth - 16, cardY + 58, 0x601E293B);
            drawBorder(context, panelX + 16, cardY, panelWidth - 32, 58, 0x30FFFFFF);

            // 卡片左側 3D 物品圖示
            context.drawItem(new ItemStack(card.icon()), panelX + 24, cardY + 12);

            // 卡片名稱
            context.drawTextWithShadow(this.textRenderer, Text.literal(card.name()).formatted(Formatting.YELLOW, Formatting.BOLD),
                    panelX + 48, cardY + 10, 0xFFFFFFFF);

            // 卡片多行說明文字
            int maxTextWidth = panelWidth - 75;
            List<Text> wrappedLines = this.textRenderer.wrapLines(Text.literal(card.description()).formatted(Formatting.GRAY), maxTextWidth);

            int lineY = cardY + 24;
            for (Text line : wrappedLines) {
                context.drawTextWithShadow(this.textRenderer, line, panelX + 48, lineY, 0xCCCCCC);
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