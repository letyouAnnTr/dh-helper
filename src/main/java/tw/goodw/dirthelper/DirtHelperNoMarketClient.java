package tw.goodw.dirthelper;

import net.fabricmc.api.ClientModInitializer;

/** Client entrypoint for the standalone build without auction market tracking. */
public final class DirtHelperNoMarketClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        DirtHelperClient.disableMarketTracking();
        new DirtHelperClient().onInitializeClient();
    }
}
