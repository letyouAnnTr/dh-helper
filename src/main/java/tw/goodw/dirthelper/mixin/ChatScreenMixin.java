package tw.goodw.dirthelper.mixin;

import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.goodw.dirthelper.DirtHelperClient;

@Mixin(ChatScreen.class)
public abstract class ChatScreenMixin extends Screen {

    protected ChatScreenMixin(Text title) {
        super(title);
    }

    @Shadow protected TextFieldWidget chatField;

    // 原有補全數學題答案邏輯
    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void dirtHelper$fillAnswer(KeyInput input, CallbackInfoReturnable<Boolean> cir) {
        String answer = DirtHelperClient.activeAnswer();
        if (input.key() == 258 && answer != null) {
            chatField.setText(answer);
            cir.setReturnValue(true);
        }
    }

    // 在聊天畫面初始化完成時加入右下角關閉按鈕
    @Inject(method = "init", at = @At("TAIL"))
    private void dirtHelper$addCloseButton(CallbackInfo ci) {
        // 縮小輸入框寬度，留出右側空間給關閉按鈕
        if (this.chatField != null) {
            this.chatField.setWidth(this.width - 24);
        }

        // 建立紅色 ✕ 關閉按鈕
        ButtonWidget closeButton = ButtonWidget.builder(
                        Text.literal("✕").formatted(Formatting.RED, Formatting.BOLD),
                        button -> this.close()
                )
                .dimensions(this.width - 18, this.height - 14, 14, 12)
                .build();

        this.addDrawableChild(closeButton);
    }
}