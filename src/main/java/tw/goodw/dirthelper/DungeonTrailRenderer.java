package tw.goodw.dirthelper;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.registry.RegistryKey;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

public final class DungeonTrailRenderer {

    // 發電機資料結構：包含方塊座標與標記時在足跡鏈中的起點索引
    public static class GeneratorData {
        public final BlockPos pos;
        public final int startIndex;

        public GeneratorData(BlockPos pos, int startIndex) {
            this.pos = pos;
            this.startIndex = startIndex;
        }
    }

    private static RegistryKey<World> lastDimensionKey = null;
    private static BlockPos dungeonEntryPos = null;
    private static final List<Vec3d> BREADCRUMB_PATH = new ArrayList<>();
    private static final List<GeneratorData> GENERATORS = new ArrayList<>();

    // 導航模式索引:
    // -1 : ❌ 關閉導航
    //  0 : ↩ 回到起點 (僅顯示進場起點至玩家光軌)
    // 1~N: ⚡ 發電機 #1, #2... (僅顯示選定發電機至玩家光軌)
    private static int navMode = 0;

    private static final double RECORD_DIST_SQ = 1.2 * 1.2;
    private static final double BACKTRACK_THRESH_SQ = 1.5 * 1.5;
    private static final double TELEPORT_THRESH_SQ = 30.0 * 30.0;

    private static KeyBinding switchKey;

    private DungeonTrailRenderer() {}

    public static void initialize() {
        switchKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.dirthelper.switch_trail_mode",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_G,
                DirtHelperClient.DIRT_HELPER_CATEGORY
        ));

        // 1. 每 Tick 監聽玩家移動、切換維度與維護路線
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            ClientPlayerEntity player = client.player;
            if (player == null || client.world == null) return;

            // 檢測維度變更
            RegistryKey<World> currentDimKey = client.world.getRegistryKey();
            if (lastDimensionKey != null && !lastDimensionKey.equals(currentDimKey)) {
                clearCache();
            }
            lastDimensionKey = currentDimKey;

            // 【離場自動清空】：非地牢區域時清空快取
            if (!"地牢".equals(DirtHelperClient.findLocation(client))) {
                clearCache();
                return;
            }

            // 按下 G 鍵開啟 AR 輪盤 GUI
            while (switchKey.wasPressed()) {
                if (client.currentScreen == null) {
                    client.setScreen(new DungeonTrailMenuScreen());
                }
            }

            // 檢測大距離傳送（切層自動重置起點）
            Vec3d currentPos = player.getEntityPos();
            if (!BREADCRUMB_PATH.isEmpty()) {
                Vec3d lastRecordedPos = BREADCRUMB_PATH.getLast();
                if (currentPos.squaredDistanceTo(lastRecordedPos) > TELEPORT_THRESH_SQ) {
                    clearCache();
                }
            }

            if (dungeonEntryPos == null) {
                dungeonEntryPos = player.getBlockPos();
            }

            updateBreadcrumbs(player);
        });

        // 2. 註冊 3D 世界動態 AR 光軌渲染事件
        WorldRenderEvents.END_MAIN.register(DungeonTrailRenderer::onWorldRender);
    }

    /**
     * 手動設定/新增當前瞄準位置為發電機座標，並記錄目前足跡節點作為發電機導航起點
     */
    public static void addGeneratorAtCrosshair(MinecraftClient client) {
        if (client.player == null) return;

        BlockPos targetPos;
        HitResult hit = client.crosshairTarget;

        if (hit != null && hit.getType() == HitResult.Type.BLOCK) {
            targetPos = ((BlockHitResult) hit).getBlockPos();
        } else {
            targetPos = client.player.getBlockPos();
        }

        boolean exists = false;
        for (GeneratorData gen : GENERATORS) {
            if (gen.pos.equals(targetPos)) {
                exists = true;
                break;
            }
        }

        if (!exists) {
            int currentBreadcrumbIdx = Math.max(0, BREADCRUMB_PATH.size() - 1);
            GeneratorData data = new GeneratorData(targetPos, currentBreadcrumbIdx);
            GENERATORS.add(data);
            int id = GENERATORS.size();
            navMode = id; // 自動切換為剛標記的發電機導航
            client.player.sendMessage(Text.literal("§a[DirtHelper] 已成功標記發電機 #" + id + " 座標: " + targetPos.toShortString()), false);
        } else {
            client.player.sendMessage(Text.literal("§e[DirtHelper] 該位置已被記錄過發電機！"), false);
        }
    }

    /**
     * 動態足跡記錄與回溯消除邏輯
     */
    private static void updateBreadcrumbs(ClientPlayerEntity player) {
        if (dungeonEntryPos == null) return;

        Vec3d currentPos = new Vec3d(player.getX(), player.getY() + 0.15, player.getZ());

        if (BREADCRUMB_PATH.isEmpty()) {
            BREADCRUMB_PATH.add(new Vec3d(dungeonEntryPos.getX() + 0.5, dungeonEntryPos.getY() + 0.15, dungeonEntryPos.getZ() + 0.5));
        }

        int closestIdx = -1;
        double minSq = Double.MAX_VALUE;

        for (int i = 0; i < BREADCRUMB_PATH.size(); i++) {
            double distSq = currentPos.squaredDistanceTo(BREADCRUMB_PATH.get(i));
            if (distSq < minSq) {
                minSq = distSq;
                closestIdx = i;
            }
        }

        if (closestIdx != -1 && closestIdx < BREADCRUMB_PATH.size() - 1 && minSq < BACKTRACK_THRESH_SQ) {
            while (BREADCRUMB_PATH.size() > closestIdx + 1) {
                BREADCRUMB_PATH.removeLast();
            }
            return;
        }

        Vec3d lastPos = BREADCRUMB_PATH.getLast();
        if (currentPos.squaredDistanceTo(lastPos) > RECORD_DIST_SQ) {
            BREADCRUMB_PATH.add(currentPos);
        }
    }

    /**
     * 3D 世界渲染事件（一次嚴格只顯示一種選定導航）
     */
    private static void onWorldRender(WorldRenderContext context) {
        // 🎯 模式 -1：關閉顯示
        if (navMode == -1) return;

        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = client.player;
        if (player == null || client.gameRenderer == null || !"地牢".equals(DirtHelperClient.findLocation(client))) return;

        VertexConsumerProvider consumers = context.consumers();
        MatrixStack matrices = context.matrices();
        Camera camera = client.gameRenderer.getCamera();

        if (consumers == null || matrices == null || camera == null) return;

        Vec3d camPos = camera.getCameraPos();
        double groundY = player.getY() + 0.15;
        Vec3d currentPlayerPos = new Vec3d(player.getX(), groundY, player.getZ());

        matrices.push();
        matrices.translate(-camPos.x, -camPos.y, -camPos.z);

        MatrixStack.Entry entry = matrices.peek();
        VertexConsumer buffer = consumers.getBuffer(RenderLayers.LINES);

        // 🎯 模式 0：【僅顯示：進場起點 ➔ 玩家當前位置】的藍色 AR 光軌
        if (navMode == 0) {
            if (!BREADCRUMB_PATH.isEmpty()) {
                renderWholePath(buffer, entry, BREADCRUMB_PATH, currentPlayerPos, 0, 240, 255, 90);
                renderWholePath(buffer, entry, BREADCRUMB_PATH, currentPlayerPos, 200, 255, 240, 230);
            }
            if (dungeonEntryPos != null) {
                renderGroundBox(buffer, entry, dungeonEntryPos, 255, 215, 0, 255);
            }
        }
        // 🎯 模式 1~N：【僅顯示：選定發電機 ➔ 玩家當前位置】的綠色 AR 光軌
        else if (navMode > 0 && navMode <= GENERATORS.size()) {
            GeneratorData genData = GENERATORS.get(navMode - 1);
            Vec3d genVec = new Vec3d(genData.pos.getX() + 0.5, genData.pos.getY() + 0.15, genData.pos.getZ() + 0.5);

            // 建立以發電機為起點、一路延伸至玩家當前位置的動態路徑 List
            List<Vec3d> genPath = new ArrayList<>();
            genPath.add(genVec);

            if (!BREADCRUMB_PATH.isEmpty()) {
                int startIdx = Math.max(0, Math.min(genData.startIndex, BREADCRUMB_PATH.size() - 1));
                for (int i = startIdx; i < BREADCRUMB_PATH.size(); i++) {
                    genPath.add(BREADCRUMB_PATH.get(i));
                }
            }

            // 繪製發電機 ➔ 玩家的專屬綠色光軌與腳下地面框
            renderWholePath(buffer, entry, genPath, currentPlayerPos, 0, 255, 120, 90);
            renderWholePath(buffer, entry, genPath, currentPlayerPos, 200, 255, 240, 230);
            renderGroundBox(buffer, entry, genData.pos, 0, 255, 120, 255);
        }

        // 強制刷出 LINES 繪製
        if (consumers instanceof VertexConsumerProvider.Immediate immediate) {
            immediate.draw(RenderLayers.LINES);
        }

        matrices.pop();
    }

    private static void renderWholePath(VertexConsumer buffer, MatrixStack.Entry entry, List<Vec3d> path, Vec3d playerPos, int r, int g, int b, int a) {
        if (path.isEmpty()) return;
        for (int i = 0; i < path.size() - 1; i++) {
            renderSegment(buffer, entry, path.get(i), path.get(i + 1), r, g, b, a);
        }
        Vec3d lastPoint = path.getLast();
        renderSegment(buffer, entry, lastPoint, playerPos, r, g, b, a);
    }

    /**
     * 繪製 AR 地面標記框
     */
    private static void renderGroundBox(VertexConsumer buffer, MatrixStack.Entry entry, BlockPos pos, int r, int g, int b, int a) {
        double minX = pos.getX() + 0.05;
        double minY = pos.getY() + 0.15;
        double minZ = pos.getZ() + 0.05;
        double maxX = pos.getX() + 0.95;
        double maxZ = pos.getZ() + 0.95;

        Vec3d c1 = new Vec3d(minX, minY, minZ);
        Vec3d c2 = new Vec3d(maxX, minY, minZ);
        Vec3d c3 = new Vec3d(maxX, minY, maxZ);
        Vec3d c4 = new Vec3d(minX, minY, maxZ);

        renderSegment(buffer, entry, c1, c2, r, g, b, a);
        renderSegment(buffer, entry, c2, c3, r, g, b, a);
        renderSegment(buffer, entry, c3, c4, r, g, b, a);
        renderSegment(buffer, entry, c4, c1, r, g, b, a);
    }

    /**
     * 繪製單條 3D 渲染線段 (9 點立體加粗陣列)
     */
    private static void renderSegment(VertexConsumer buffer, MatrixStack.Entry entry, Vec3d p1, Vec3d p2, int r, int g, int b, int a) {
        double d = 0.05;

        drawSingleLine(buffer, entry, p1, p2, r, g, b, a);
        drawSingleLine(buffer, entry, p1.add(d, 0, 0), p2.add(d, 0, 0), r, g, b, a);
        drawSingleLine(buffer, entry, p1.add(-d, 0, 0), p2.add(-d, 0, 0), r, g, b, a);
        drawSingleLine(buffer, entry, p1.add(0, 0, d), p2.add(0, 0, d), r, g, b, a);
        drawSingleLine(buffer, entry, p1.add(0, 0, -d), p2.add(0, 0, -d), r, g, b, a);
        drawSingleLine(buffer, entry, p1.add(d, 0, d), p2.add(d, 0, d), r, g, b, a);
        drawSingleLine(buffer, entry, p1.add(-d, 0, d), p2.add(-d, 0, d), r, g, b, a);
        drawSingleLine(buffer, entry, p1.add(d, 0, -d), p2.add(0, 0, -d), r, g, b, a);
        drawSingleLine(buffer, entry, p1.add(-d, 0, -d), p2.add(-d, 0, -d), r, g, b, a);
    }

    private static void drawSingleLine(VertexConsumer buffer, MatrixStack.Entry entry, Vec3d p1, Vec3d p2, int r, int g, int b, int a) {
        buffer.vertex(entry, (float) p1.x, (float) p1.y, (float) p1.z)
                .color(r, g, b, a)
                .normal(entry, 0.0f, 1.0f, 0.0f)
                .lineWidth(1.0f);

        buffer.vertex(entry, (float) p2.x, (float) p2.y, (float) p2.z)
                .color(r, g, b, a)
                .normal(entry, 0.0f, 1.0f, 0.0f)
                .lineWidth(1.0f);
    }

    private static void clearCache() {
        dungeonEntryPos = null;
        BREADCRUMB_PATH.clear();
        GENERATORS.clear();
        navMode = 0;
    }

    // ==========================================
    // 🌀 360° AR 科技環形輪盤 GUI
    // ==========================================
    public static class DungeonTrailMenuScreen extends Screen {

        private int hoveredIndex = -100;

        public DungeonTrailMenuScreen() {
            super(Text.literal("AR 科技輪盤選單"));
        }

        @Override
        public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            context.fill(0, 0, this.width, this.height, 0xA0090D14);

            int cx = this.width / 2;
            int cy = this.height / 2;

            int totalSlices = GENERATORS.size() + 3;
            double angleStep = 2.0 * Math.PI / totalSlices;

            double dx = mouseX - cx;
            double dy = mouseY - cy;
            double mouseDist = Math.sqrt(dx * dx + dy * dy);

            if (mouseDist < 32) {
                hoveredIndex = -1; // 中央 Core 核心
            } else if (mouseDist >= 32 && mouseDist <= 140) {
                double angle = Math.atan2(dy, dx) + Math.PI / 2.0;
                if (angle < 0) angle += 2.0 * Math.PI;
                hoveredIndex = (int) (angle / angleStep);
            } else {
                hoveredIndex = -100;
            }

            drawSafeBorder(context, cx - 35, cy - 35, 70, 70, 0x5500F0FF);
            drawSafeBorder(context, cx - 110, cy - 110, 220, 220, 0x2200F0FF);

            // 1. 中央 Core 核心
            int coreColor = (hoveredIndex == -1) ? 0xFF00FFCC : 0xAA00F0FF;
            int coreBg = (hoveredIndex == -1) ? 0xDD330000 : 0xDD111A24;
            context.fill(cx - 30, cy - 30, cx + 30, cy + 30, coreBg);
            drawSafeBorder(context, cx - 30, cy - 30, 60, 60, coreColor);
            context.drawCenteredTextWithShadow(this.textRenderer, Text.literal(hoveredIndex == -1 ? "§c✕ 離開" : "§bAR CORE"), cx, cy - 4, 0xFFFFFFFF);

            // 2. 環形輻射卡片
            double baseRadius = 80.0;
            int cardW = 110;
            int cardH = 24;

            for (int i = 0; i < totalSlices; i++) {
                double midAngle = i * angleStep - Math.PI / 2.0 + angleStep / 2.0;
                double currentRadius = (hoveredIndex == i) ? baseRadius + 12.0 : baseRadius;

                int cardX = (int) (cx + currentRadius * Math.cos(midAngle)) - cardW / 2;
                int cardY = (int) (cy + currentRadius * Math.sin(midAngle)) - cardH / 2;

                boolean isCurrentNav = false;
                String title;

                if (i == 0) {
                    title = "❌ 關閉光軌";
                    isCurrentNav = (navMode == -1);
                } else if (i == 1) {
                    title = "↩ 回到起點";
                    isCurrentNav = (navMode == 0);
                } else if (i == totalSlices - 1) {
                    title = "§a➕ 新增發電機";
                } else {
                    int genIdx = i - 2;
                    title = "⚡ 發電機 #" + (genIdx + 1);
                    isCurrentNav = (navMode == (genIdx + 1));
                }

                int borderCol;
                int bgCol = 0xEE0B121C;

                if (hoveredIndex == i) {
                    borderCol = (i == 0 || (i >= 2 && i < totalSlices - 1)) ? 0xFFFF5555 : 0xFF00FFCC;
                } else if (isCurrentNav) {
                    borderCol = 0xFFFFD700;
                } else {
                    borderCol = 0x8800AACC;
                }

                context.fill(cardX, cardY, cardX + cardW, cardY + cardH, bgCol);
                drawSafeBorder(context, cardX, cardY, cardW, cardH, borderCol);

                String prefix = isCurrentNav ? "§e[✓] " : "";
                context.drawCenteredTextWithShadow(this.textRenderer, Text.literal(prefix + title), cardX + cardW / 2, cardY + 7, 0xFFFFFFFF);
            }

            // 3. 底部動態提示
            if (hoveredIndex == 0) {
                context.drawCenteredTextWithShadow(this.textRenderer, Text.literal("§c[左鍵] 隱藏導航光軌 (背景資料持續記錄)"), cx, cy + 120, 0xFFFFFFFF);
            } else if (hoveredIndex == 1) {
                context.drawCenteredTextWithShadow(this.textRenderer, Text.literal("§e[左鍵] 導航至進場起點足跡"), cx, cy + 120, 0xFFFFFFFF);
            } else if (hoveredIndex >= 2 && hoveredIndex < totalSlices - 1) {
                int genIdx = hoveredIndex - 2;
                BlockPos p = GENERATORS.get(genIdx).pos;
                context.drawCenteredTextWithShadow(this.textRenderer, Text.literal("§e發電機 #" + (genIdx + 1) + " (" + p.toShortString() + ")  §c[左鍵導航 / 右鍵刪除]"), cx, cy + 120, 0xFFFFFFFF);
            } else if (hoveredIndex == totalSlices - 1) {
                context.drawCenteredTextWithShadow(this.textRenderer, Text.literal("§a[左鍵] 將瞄準點設為發電機並記錄導航起點"), cx, cy + 120, 0xFFFFFFFF);
            }

            super.render(context, mouseX, mouseY, delta);
        }

        @Override
        public boolean mouseClicked(Click click, boolean doubled) {
            int totalSlices = GENERATORS.size() + 3;
            int button = click.button();

            if (hoveredIndex == -1) {
                this.close();
                return true;
            }

            if (hoveredIndex >= 0 && hoveredIndex < totalSlices) {
                if (hoveredIndex == 0) {
                    if (button == 0) {
                        navMode = -1;
                        if (this.client != null && this.client.player != null) {
                            this.client.player.sendMessage(Text.literal("§c[DirtHelper] 導航光軌已隱藏 (背景資料持續記錄)"), true);
                        }
                        this.close();
                    }
                } else if (hoveredIndex == 1) {
                    if (button == 0) {
                        navMode = 0;
                        this.close();
                    }
                } else if (hoveredIndex == totalSlices - 1) {
                    if (this.client != null) {
                        addGeneratorAtCrosshair(this.client);
                    }
                    this.close();
                } else {
                    int genIdx = hoveredIndex - 2;

                    if (button == 0) {
                        navMode = genIdx + 1;
                        this.close();
                    } else if (button == 1) {
                        GeneratorData removed = GENERATORS.remove(genIdx);
                        if (this.client != null && this.client.player != null) {
                            this.client.player.sendMessage(Text.literal("§c[DirtHelper] 已刪除發電機 #" + (genIdx + 1) + " (" + removed.pos.toShortString() + ")"), false);
                        }

                        if (navMode == genIdx + 1) {
                            navMode = 0;
                        } else if (navMode > genIdx + 1) {
                            navMode--;
                        }
                        this.clearAndInit();
                    }
                }
                return true;
            }

            return super.mouseClicked(click, doubled);
        }

        @Override
        public boolean keyPressed(KeyInput input) {
            if (switchKey.matchesKey(input) || input.key() == GLFW.GLFW_KEY_G || input.isEscape()) {
                this.close();
                return true;
            }
            return super.keyPressed(input);
        }

        private static void drawSafeBorder(DrawContext context, int x, int y, int w, int h, int color) {
            context.fill(x, y, x + w, y + 1, color);
            context.fill(x, y + h - 1, x + w, y + h, color);
            context.fill(x, y, x + 1, y + h, color);
            context.fill(x + w - 1, y, x + w, y + h, color);
        }

        @Override
        public boolean shouldPause() {
            return false;
        }
    }
}