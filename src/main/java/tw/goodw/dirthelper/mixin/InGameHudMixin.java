package tw.goodw.dirthelper.mixin;

import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.goodw.dirthelper.DailyStatsTracker;

@Mixin(InGameHud.class)
public abstract class InGameHudMixin {
    @Inject(method = "setOverlayMessage", at = @At("HEAD"))
    private void dirtHelper$trackOverlay(Text message, boolean tinted, CallbackInfo ci) {
        DailyStatsTracker.onOverlayMessage(message);
    }
}
