package tw.goodw.dirthelper.mixin;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.slot.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.goodw.dirthelper.AuctionPriceTracker;

@Mixin(HandledScreen.class)
public abstract class HandledScreenTooltipMixin {
    @Shadow protected int x;
    @Shadow protected int y;
    @Shadow protected int backgroundWidth;
    @Shadow protected int backgroundHeight;

    @Invoker("getSlotAt")
    protected abstract Slot dirtHelper$invokeGetSlotAt(double mouseX, double mouseY);

    @Inject(method = "drawMouseoverTooltip", at = @At("TAIL"))
    private void dirtHelper$drawAuctionPriceGraph(DrawContext context, int mouseX, int mouseY, CallbackInfo ci) {
        Slot slot = dirtHelper$invokeGetSlotAt(mouseX, mouseY);
        if (slot == null) return;
        ItemStack stack = slot.getStack();
        AuctionPriceTracker.renderSidePanel(context, stack, x, y, backgroundWidth, backgroundHeight);
    }
}
