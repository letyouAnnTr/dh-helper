package tw.goodw.dirthelper;

import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.MapRenderState;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.MapIdComponent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.item.FilledMapItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.map.MapState;
import net.minecraft.registry.Registries;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix3x2fStack;

import java.util.*;

public final class DungeonMapHud {

    public enum MarkerType {
        BATTERY,   // 🔋 電池 (赭黃蛙光體 ItemDisplay)
        CARGO      // 📦 貨物 (其他 ItemDisplay)
    }

    public static class MapMarker {
        public final UUID uuid;
        public Vec3d worldPos;
        public MarkerType type;

        public MapMarker(UUID uuid, Vec3d worldPos, MarkerType type) {
            this.uuid = uuid;
            this.worldPos = worldPos;
            this.type = type;
        }
    }

    private static final Map<UUID, MapMarker> CACHED_MARKERS = new LinkedHashMap<>();
    private static final MapRenderState MAP_RENDER_STATE = new MapRenderState();

    private static int mapSize = 144;
    private static final int MIN_SIZE = 96;
    private static final int MAX_SIZE = 280;

    private static final float FIXED_PLAYER_X = 64.0f;
    private static final float FIXED_PLAYER_Z = 96.0f;
    private static final float WORLD_TO_CANVAS_SCALE = 2.0f;

    private static MapIdComponent cachedMapId = null;
    private static MapState cachedMapState = null;

    private DungeonMapHud() {}

    public static void initialize() {
        HudRenderCallback.EVENT.register(DungeonMapHud::onHudRender);

        ScreenEvents.BEFORE_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            if (screen instanceof ChatScreen) {
                ScreenMouseEvents.allowMouseScroll(screen).register((scr, mouseX, mouseY, horizontalAmount, verticalAmount) -> {
                    if (isMouseOverHud(mouseX, mouseY, scr.width)) {
                        if (verticalAmount > 0) {
                            mapSize = Math.min(MAX_SIZE, mapSize + 16);
                        } else if (verticalAmount < 0) {
                            mapSize = Math.max(MIN_SIZE, mapSize - 16);
                        }
                        return false;
                    }
                    return true;
                });
            }
        });
    }

    private static void onHudRender(DrawContext drawContext, RenderTickCounter tickCounter) {
        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null) return;

        if (!"地牢".equals(DirtHelperClient.findLocation(client))) {
            clearCache();
            return;
        }

        tickScanEntities(client);

        ItemStack mapStack = getHeldMapStack(player);
        if (!mapStack.isEmpty()) {
            MapIdComponent mapId = mapStack.get(DataComponentTypes.MAP_ID);
            if (mapId != null) {
                MapState mapState = FilledMapItem.getMapState(mapId, client.world);
                if (mapState != null) {
                    cachedMapId = mapId;
                    cachedMapState = mapState;
                }
            }
        }

        if (cachedMapId != null && mapStack.isEmpty()) {
            if (!playerHasCachedMap(player, cachedMapId)) {
                clearCache();
                return;
            }
        }

        if (cachedMapId == null || cachedMapState == null) return;

        renderMapOverlay(client, drawContext, player, cachedMapId, cachedMapState);
    }

    /**
     * 掃描實體並進行動態區域校驗與過期殘留清除
     */
    private static void tickScanEntities(MinecraftClient client) {
        if (client.world == null || client.player == null) return;

        Set<UUID> currentVisibleUuids = new HashSet<>();

        // 1. 掃描當前加載區域內的所有 ItemDisplayEntity
        for (Entity entity : client.world.getEntities()) {
            if (entity instanceof DisplayEntity.ItemDisplayEntity itemDisplay) {
                ItemStack stack = itemDisplay.getItemStack();
                if (stack == null || stack.isEmpty()) continue;

                MarkerType type = identifyType(stack);
                if (type != null) {
                    UUID uuid = itemDisplay.getUuid();
                    Vec3d currentPos = itemDisplay.getEntityPos();
                    currentVisibleUuids.add(uuid);

                    if (CACHED_MARKERS.containsKey(uuid)) {
                        CACHED_MARKERS.get(uuid).worldPos = currentPos;
                    } else {
                        CACHED_MARKERS.put(uuid, new MapMarker(uuid, currentPos, type));
                    }
                }
            }
        }

        // 2. 清理過期標記：只有玩家在近距離 (< 8.0 格) 且看不見該實體時才刪除快取
        Vec3d playerPos = client.player.getEntityPos();
        double removeRadiusSq = 8.0 * 8.0; // 8 格距離判定半徑

        var iterator = CACHED_MARKERS.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            UUID uuid = entry.getKey();
            MapMarker marker = entry.getValue();

            if (!currentVisibleUuids.contains(uuid)) {
                double distSq = playerPos.squaredDistanceTo(marker.worldPos);
                if (distSq < removeRadiusSq) {
                    iterator.remove();
                }
            }
        }
    }

    /**
     * 辨識標記種類 (高爐發電機排除不處理)
     */
    private static MarkerType identifyType(ItemStack stack) {
        if (stack.isOf(Items.BLAST_FURNACE)) {
            return null;
        }

        String itemId = Registries.ITEM.getId(stack.getItem()).getPath().toLowerCase();
        if (stack.isOf(Items.OCHRE_FROGLIGHT) || itemId.contains("ochre_froglight")) {
            return MarkerType.BATTERY;
        }

        return MarkerType.CARGO;
    }

    private static void clearCache() {
        cachedMapId = null;
        cachedMapState = null;
        CACHED_MARKERS.clear();
    }

    private static boolean playerHasCachedMap(ClientPlayerEntity player, MapIdComponent targetMapId) {
        if (targetMapId == null) return false;

        for (int i = 0; i < player.getInventory().size(); i++) {
            ItemStack stack = player.getInventory().getStack(i);
            if (isMapItem(stack)) {
                MapIdComponent id = stack.get(DataComponentTypes.MAP_ID);
                if (targetMapId.equals(id)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static ItemStack getHeldMapStack(ClientPlayerEntity player) {
        ItemStack mainHand = player.getMainHandStack();
        if (isMapItem(mainHand)) return mainHand;

        ItemStack offHand = player.getOffHandStack();
        if (isMapItem(offHand)) return offHand;

        return ItemStack.EMPTY;
    }

    private static boolean isMapItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        return stack.isOf(Items.FILLED_MAP) || stack.contains(DataComponentTypes.MAP_ID);
    }

    private static boolean isMouseOverHud(double mouseX, double mouseY, int windowWidth) {
        int paddingRight = 10;
        int paddingTop = 10;
        int x = windowWidth - mapSize - paddingRight;
        int y = paddingTop;

        return mouseX >= x - 5 && mouseX <= x + mapSize + 5
                && mouseY >= y - 5 && mouseY <= y + mapSize + 5;
    }

    private static void renderMapOverlay(MinecraftClient client, DrawContext drawContext, ClientPlayerEntity player, MapIdComponent mapId, MapState mapState) {
        int paddingRight = 10;
        int paddingTop = 10;
        int x = drawContext.getScaledWindowWidth() - mapSize - paddingRight;
        int y = paddingTop;

        client.getMapRenderer().update(mapId, mapState, MAP_RENDER_STATE);

        drawContext.fill(x - 2, y - 2, x + mapSize + 2, y + mapSize + 2, 0x90000000);
        drawBorder(drawContext, x - 2, y - 2, mapSize + 4, mapSize + 4, 0xFFFFAA00);

        if (client.currentScreen instanceof ChatScreen) {
            drawBorder(drawContext, x - 3, y - 3, mapSize + 6, mapSize + 6, 0xFF00FFFF);
        }

        Matrix3x2fStack matrices = drawContext.getMatrices();
        matrices.pushMatrix();
        matrices.translate((float) x, (float) y);

        float scale = (float) mapSize / 128.0f;
        matrices.scale(scale, scale);

        drawContext.drawMap(MAP_RENDER_STATE);

        renderEntityMarkersOnMap(drawContext, player);

        renderFixedVanillaPlayerMarker(drawContext, matrices);

        matrices.popMatrix();
    }

    /**
     * 將記憶體中的實體座標轉為 128x128 地圖畫布點陣，並隨原生地圖 22.5° (16階) 旋轉對齊
     */
    private static void renderEntityMarkersOnMap(DrawContext drawContext, ClientPlayerEntity player) {
        double playerX = player.getX();
        double playerZ = player.getZ();

        float rawYaw = player.getYaw();
        float snappedYaw = Math.round(rawYaw / 22.5f) * 22.5f;

        float yawRad = (float) Math.toRadians(snappedYaw);
        float cos = (float) Math.cos(yawRad);
        float sin = (float) Math.sin(yawRad);

        for (MapMarker marker : CACHED_MARKERS.values()) {
            double dx = marker.worldPos.x - playerX;
            double dz = marker.worldPos.z - playerZ;

            double rotX = -dx * cos - dz * sin;
            double rotZ =  dx * sin - dz * cos;

            float canvasX = FIXED_PLAYER_X + (float) (rotX * WORLD_TO_CANVAS_SCALE);
            float canvasZ = FIXED_PLAYER_Z + (float) (rotZ * WORLD_TO_CANVAS_SCALE);

            if (canvasX >= 0.0f && canvasX <= 128.0f && canvasZ >= 0.0f && canvasZ <= 128.0f) {
                int color;
                switch (marker.type) {
                    case BATTERY -> color = 0xFFFFFF00; // 🔋 電池：鮮黃色 (赭黃蛙光體)
                    default      -> color = 0xFF00FFFF; // 📦 貨物：青藍色
                }

                int ix = Math.round(canvasX);
                int iz = Math.round(canvasZ);

                // 標準 3x3 點陣標記 (ix - 1 至 ix + 2)
                drawContext.fill(ix - 1, iz - 1, ix + 2, iz + 2, color);
            }
        }
    }

    private static void renderFixedVanillaPlayerMarker(DrawContext drawContext, Matrix3x2fStack matrices) {
        matrices.pushMatrix();
        matrices.translate(FIXED_PLAYER_X, FIXED_PLAYER_Z);

        drawContext.fill(0, -4, 1, -3, 0xFF000000);
        drawContext.fill(-1, -3, 2, -2, 0xFF000000);
        drawContext.fill(-2, -2, 3, 1, 0xFF000000);
        drawContext.fill(-2, 1, -1, 3, 0xFF000000);
        drawContext.fill(1, 1, 2, 3, 0xFF000000);

        drawContext.fill(0, -3, 1, -2, 0xFFFFFFFF);
        drawContext.fill(-1, -2, 2, 1, 0xFFFFFFFF);
        drawContext.fill(-1, 1, 0, 2, 0xFFFFFFFF);
        drawContext.fill(1, 1, 2, 2, 0xFFFFFFFF);

        matrices.popMatrix();
    }

    private static void drawBorder(DrawContext drawContext, int x, int y, int width, int height, int color) {
        drawContext.fill(x, y, x + width, y + 1, color);
        drawContext.fill(x, y + height - 1, x + width, y + height, color);
        drawContext.fill(x, y, x + 1, y + height, color);
        drawContext.fill(x + width - 1, y, x + width, y + height, color);
    }
}