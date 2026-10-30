package tw.goodw.caculate;

import net.fabricmc.api.ClientModInitializer;

/** Client entrypoint for the standalone build without auction market tracking. */
public final class ChatMathHelperNoMarketClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ChatMathHelperClient.disableMarketTracking();
        new ChatMathHelperClient().onInitializeClient();
    }
}
