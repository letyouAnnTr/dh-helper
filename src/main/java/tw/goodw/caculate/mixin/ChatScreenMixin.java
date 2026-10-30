package tw.goodw.caculate.mixin;

import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.input.KeyInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.goodw.caculate.ChatMathHelperClient;

@Mixin(ChatScreen.class)
public abstract class ChatScreenMixin {
    @Shadow protected TextFieldWidget chatField;

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void chatMathHelper$fillAnswer(KeyInput input, CallbackInfoReturnable<Boolean> cir) {
        String answer = ChatMathHelperClient.activeAnswer();
        if (input.key() == 258 && answer != null) {
            chatField.setText(answer);
            cir.setReturnValue(true);
        }
    }
}
