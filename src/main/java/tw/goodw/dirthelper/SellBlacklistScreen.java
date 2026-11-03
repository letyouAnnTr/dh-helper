package tw.goodw.dirthelper;

import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

public class SellBlacklistScreen extends Screen {

    public SellBlacklistScreen() {
        super(Text.literal("防賣黑名單設定"));
    }

    @Override
    protected void init() {
        int buttonWidth = 100;
        int buttonHeight = 20;

        // 完成按鈕
        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("完成並儲存").formatted(Formatting.GREEN),
                button -> this.close()
        ).dimensions((this.width - buttonWidth) / 2, this.height - 25, buttonWidth, buttonHeight).build());
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);

        if (this.client == null || this.client.player == null) return;

        context.drawCenteredTextWithShadow(this.textRenderer, "點擊物品設定/取消【/sell 防賣黑名單】", this.width / 2, 12, 0xFFFFFF);
        context.drawCenteredTextWithShadow(this.textRenderer, "紅色外框與 🔒 表示已受保護（不被賣出）", this.width / 2, 25, 0xAAAAAA);

        int startX = (this.width - 9 * 18) / 2;
        int startY = 42;

        // 渲染全部 36 個欄位：前 27 個為主背包 (9~35)，後 9 個為快捷列/物品欄 (0~8)
        for (int i = 0; i < 36; i++) {
            int inventorySlot = (i < 27) ? (i + 9) : (i - 27);
            int row = (i < 27) ? (i / 9) : 3;
            int col = (i < 27) ? (i % 9) : (i - 27);

            // 快捷列 (i >= 27) 與上方主要背包空出 4 像素間距
            int slotX = startX + col * 18;
            int slotY = startY + row * 18 + (i >= 27 ? 4 : 0);

            ItemStack stack = this.client.player.getInventory().getStack(inventorySlot);

            // 槽位背景
            context.fill(slotX, slotY, slotX + 16, slotY + 16, 0x80000000);

            if (!stack.isEmpty()) {
                context.drawItem(stack, slotX, slotY);
                context.drawStackOverlay(this.textRenderer, stack, slotX, slotY);

                // 若在黑名單中，繪製紅色保護邊框與 🔒
                if (SellBlacklistManager.isBlacklisted(stack)) {
                    context.fill(slotX - 1, slotY - 1, slotX + 17, slotY, 0xFFFF0000);
                    context.fill(slotX - 1, slotY + 16, slotX + 17, slotY + 17, 0xFFFF0000);
                    context.fill(slotX - 1, slotY, slotX, slotY + 16, 0xFFFF0000);
                    context.fill(slotX + 16, slotY, slotX + 17, slotY + 16, 0xFFFF0000);
                    context.drawTextWithShadow(this.textRenderer, "🔒", slotX + 9, slotY, 0xFFFF5555);
                }
            }
        }
    }

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        if (this.client != null && this.client.player != null) {
            double mouseX = click.x();
            double mouseY = click.y();

            int startX = (this.width - 9 * 18) / 2;
            int startY = 42;

            for (int i = 0; i < 36; i++) {
                int inventorySlot = (i < 27) ? (i + 9) : (i - 27);
                int row = (i < 27) ? (i / 9) : 3;
                int col = (i < 27) ? (i % 9) : (i - 27);

                int slotX = startX + col * 18;
                int slotY = startY + row * 18 + (i >= 27 ? 4 : 0);

                if (mouseX >= slotX && mouseX <= slotX + 16 && mouseY >= slotY && mouseY <= slotY + 16) {
                    ItemStack stack = this.client.player.getInventory().getStack(inventorySlot);
                    if (!stack.isEmpty()) {
                        SellBlacklistManager.toggleBlacklist(stack);
                        return true;
                    }
                }
            }
        }
        return super.mouseClicked(click, doubled);
    }
}