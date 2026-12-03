package com.zhongbai233.net_music_can_play_bili.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.zhongbai233.net_music_can_play_bili.block.LyricProjectorBlock;
import com.zhongbai233.net_music_can_play_bili.blockentity.LiveStreamerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.blockentity.ModernTurntableBlockEntity;
import com.zhongbai233.net_music_can_play_bili.blockentity.LyricProjectorBlockEntity;
import com.zhongbai233.net_music_can_play_bili.blockentity.ProjectionFrame;
import com.zhongbai233.net_music_can_play_bili.blockentity.VideoProjectorBlockEntity;
import com.zhongbai233.net_music_can_play_bili.gui.LyricProjectorScreen;
import com.zhongbai233.net_music_can_play_bili.gui.VideoProjectorScreen;
import com.zhongbai233.net_music_can_play_bili.item.MediaManagementToolItem;
import com.zhongbai233.net_music_can_play_bili.item.ProjectorBlockItem;
import com.zhongbai233.net_music_can_play_bili.network.ProjectorFramePacket;
import com.zhongbai233.net_music_can_play_bili.network.ProjectorPlacementPacket;
import com.zhongbai233.net_music_can_play_bili.network.ProjectorPlacementResult;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import com.zhongbai233.net_music_can_play_bili.client.renderer.LyricFrameLayout;
import com.zhongbai233.net_music_can_play_bili.client.renderer.RenderVertexUtils;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.TriState;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import org.jspecify.annotations.Nullable;

/** 新设备先选两角再安装，已放设备可从设置页或媒体管理工具重选。选角与安装之间可自由移动。 */
public final class ProjectorFrameSelection {
    private static ProjectorFrameSelection active;
    private static boolean waitForRelease;
    private final @Nullable BlockEntity target;
    private final @Nullable ProjectorBlockItem held;
    private final InteractionHand hand;
    private final ClientLevel level;
    private final LocalPlayer player;
    private ProjectionSelectionPlane plane;
    /** 手持模式选定的第二角，移动到安装点时保持在原世界位置。 */
    private @Nullable Vec3 lockedCorner;
    private int placementRequest;
    private double reach = 12;

    private ProjectorFrameSelection(@Nullable BlockEntity target, @Nullable ProjectorBlockItem held,
            InteractionHand hand, ClientLevel level, LocalPlayer player) {
        this.target = target;
        this.held = held;
        this.hand = hand;
        this.level = level;
        this.player = player;
    }

    /** 固定正在编辑的设备并向服务器登记，关闭设置后进入世界空间预览。 */
    public static void begin(BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.getConnection() == null) {
            return;
        }
        BlockEntity target = mc.level.getBlockEntity(pos);
        if (!(target instanceof VideoProjectorBlockEntity || target instanceof LyricProjectorBlockEntity)) {
            return;
        }
        active = new ProjectorFrameSelection(target, null, InteractionHand.MAIN_HAND, mc.level, mc.player);
        mc.getConnection().send(new ProjectorFramePacket(pos, false, Optional.empty()));
        if (mc.screen != null) {
            mc.setScreen(null);
        }
    }

    /** 优先消费配置手势，防止选角同时触发放置、破坏、工具绑定或副手操作。 */
    public static void onInteraction(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null || ControlConsoleRoamingSession.isActive()) {
            return;
        }
        if (event.isUseItem() && !waitForRelease) {
            if (active == null) {
                if (!startFromHand(mc, event.getHand())) return;
                waitForRelease = true;
            } else if (!active.consumeClick(mc, event.getHand())) {
                return;
            }
        } else if (active == null && !event.isUseItem()) {
            return;
        }
        event.setSwingHand(false);
        event.setCanceled(true);
    }

    /** 保留物品在音源上的绑定交互。手持投影仪时第一次右键直接定角。 */
    private static boolean startFromHand(Minecraft mc, InteractionHand hand) {
        if (!mc.player.mayBuild() || mc.player.isShiftKeyDown() || mc.getConnection() == null) return false;
        ItemStack stack = hand == InteractionHand.MAIN_HAND ? mc.player.getMainHandItem() : mc.player.getOffhandItem();
        var hit = mc.hitResult instanceof BlockHitResult block && block.getType() == HitResult.Type.BLOCK ? block : null;
        var device = hit == null ? null : mc.level.getBlockEntity(hit.getBlockPos());
        if (stack.getItem() instanceof ProjectorBlockItem projector) {
            if ((mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.ENTITY)
                    || device instanceof ModernTurntableBlockEntity || device instanceof LiveStreamerBlockEntity) return false;
            active = new ProjectorFrameSelection(null, projector, hand, mc.level, mc.player);
            active.plane = active.aimedPlane();
            return true;
        }
        if (hand == InteractionHand.MAIN_HAND && stack.getItem() instanceof MediaManagementToolItem
                && (device instanceof VideoProjectorBlockEntity || device instanceof LyricProjectorBlockEntity)) {
            begin(hit.getBlockPos());
            return true;
        }
        return false;
    }

    /** 选角期间只处理原来的手。主手空闲时让副手的安装优先于空手打开箱子。 */
    private boolean consumeClick(Minecraft mc, InteractionHand inputHand) {
        boolean useOffHand = hand == InteractionHand.OFF_HAND && inputHand == InteractionHand.MAIN_HAND
                && player.getMainHandItem().isEmpty();
        if (inputHand != hand && !useOffHand) return false;
        if (held != null && placementRequest == 0 && (player.getItemInHand(hand).getItem() != held || player.isShiftKeyDown())) {
            cancel();
            return false;
        }
        waitForRelease = true;
        if (!click(mc)) return true;
        if (!useOffHand) return false;
        if (mc.gameMode != null && mc.hitResult instanceof BlockHitResult hit
                && mc.gameMode.useItemOn(player, hand, hit).consumesAction())
            player.swing(hand);
        return true;
    }

    /** 返回 true 时只放行这一次原版安装；前两角及等待确认期间不消耗物品。 */
    private boolean click(Minecraft mc) {
        if (placementRequest != 0) return false;
        if (lockedCorner != null) {
            if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK || mc.getConnection() == null)
                return false;
            var context = new BlockPlaceContext(player, hand, player.getItemInHand(hand), hit);
            BlockPos pos = context.getClickedPos();
            var frame = plane.frame(pos, lockedCorner);
            if (!context.canPlace() || !frame.isValid()) {
                player.sendOverlayMessage(Component.translatable("gui.net_music_can_play_bili.frame.retry_install"));
                return false;
            }
            placementRequest = ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE);
            mc.getConnection().send(new ProjectorPlacementPacket(level.dimension().identifier(), pos,
                    hand == InteractionHand.OFF_HAND, frame, placementRequest));
            return true;
        }
        if (plane == null) {
            plane = aimedPlane();
            return false;
        }
        Vec3 corner = plane.corner(player.getEyePosition(), player.getLookAngle());
        ProjectionFrame frame = corner == null ? null : plane.frame(reference(), corner);
        if (frame == null || !frame.isValid()) {
            return false;
        }
        if (target == null) {
            lockedCorner = corner;
        } else if (mc.getConnection() != null) {
            mc.getConnection().send(new ProjectorFramePacket(target.getBlockPos(), false, Optional.of(frame)));
            active = null;
        }
        return false;
    }

    private BlockPos reference() {
        return target == null ? BlockPos.containing(plane.origin()) : target.getBlockPos();
    }

    public static void mountingInteraction(PlayerInteractEvent.RightClickBlock event) {
        if (active != null && active.placementRequest != 0 && event.getEntity() == active.player && event.getHand() == active.hand)
            event.setUseBlock(TriState.FALSE);
    }

    public static void placementResult(ProjectorPlacementResult result) {
        if (active == null || active.placementRequest == 0 || result.requestId() != active.placementRequest) return;
        if (result.placed()) active = null;
        else {
            active.placementRequest = 0;
            active.player.sendOverlayMessage(Component.translatable("gui.net_music_can_play_bili.frame.retry_install"));
        }
    }

    private ProjectionSelectionPlane aimedPlane() {
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        Vec3 end = eye.add(look.scale(reach));
        // 新放设备的第一次单击直接锁角。远处有墙时优先取墙面，瞄准空气时仍用近处的自由幕。
        Vec3 rayEnd = held == null ? end : eye.add(look.scale(ProjectionFrame.MAX_DISTANCE));
        BlockHitResult hit = level.clip(new ClipContext(eye, rayEnd, ClipContext.Block.OUTLINE,
                ClipContext.Fluid.NONE, player));
        if (hit.getType() == HitResult.Type.BLOCK && hit.getDirection().getAxis().isHorizontal()) {
            return ProjectionSelectionPlane.wall(hit.getLocation(), hit.getDirection());
        }
        return ProjectionSelectionPlane.air(hit.getType() == HitResult.Type.BLOCK ? hit.getLocation() : end,
                player.getYRot());
    }

    public static void onScroll(InputEvent.MouseScrollingEvent event) {
        if (active != null) {
            if (active.plane == null) {
                active.reach = Math.clamp(active.reach + event.getScrollDeltaY(), 2, ProjectionFrame.MAX_DISTANCE);
            }
            event.setCanceled(true);
        }
    }

    public static void onTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (waitForRelease && !mc.options.keyUse.isDown()) {
            waitForRelease = false;
        }
        if (active != null && (mc.level != active.level || mc.player != active.player || !active.player.isAlive()
                || (active.target != null && (active.target.isRemoved() || active.level.getBlockEntity(active.target.getBlockPos()) != active.target))
                || (active.held != null && active.placementRequest == 0 && active.player.getItemInHand(active.hand).getItem() != active.held))) {
            cancel();
        }
    }

    public static void onOpening(ScreenEvent.Opening event) {
        if (active != null) {
            if (event.getNewScreen() instanceof PauseScreen && active.target == null) {
                event.setCanceled(true);
            } else if (event.getNewScreen() instanceof PauseScreen) {
                BlockPos pos = active.target.getBlockPos();
                event.setNewScreen(active.target instanceof LyricProjectorBlockEntity
                        ? new LyricProjectorScreen(pos) : new VideoProjectorScreen(pos));
            }
            cancel();
        }
    }

    private static void cancel() {
        var connection = Minecraft.getInstance().getConnection();
        if (connection != null && active.target != null) {
            connection.send(new ProjectorFramePacket(active.target.getBlockPos(), true, Optional.empty()));
        }
        active = null;
    }

    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        active = null;
        waitForRelease = false;
    }

    /** 准星下显示操作顺序和实际幕布尺寸。 */
    public static void onHud(RenderGuiEvent.Post event) {
        if (active == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        var g = event.getGuiGraphics();
        int x = g.guiWidth() / 2, y = g.guiHeight() / 2 + 23;
        BlockPos pos = active.reference();
        var title = active.target == null ? Component.translatable("gui.net_music_can_play_bili.frame.new_screen")
                : Component.translatable("gui.net_music_can_play_bili.frame.target",
                        active.target.getBlockState().getBlock().getName(), pos.getX(), pos.getY(), pos.getZ());
        g.centeredText(mc.font, title, x, y, 0xFFFFD78C);
        Component hint = Component.translatable("gui.net_music_can_play_bili.frame.first", (int) active.reach);
        if (active.lockedCorner != null) {
            var frame = active.plane.frame(pos, active.lockedCorner);
            hint = active.placementRequest != 0 ? Component.translatable("gui.net_music_can_play_bili.frame.installing")
                    : Component.translatable("gui.net_music_can_play_bili.frame.install", (int) frame.width(), (int) frame.screenHeight());
        } else if (active.plane != null) {
            Vec3 second = active.plane.corner(active.player.getEyePosition(), active.player.getLookAngle());
            ProjectionFrame frame = second == null ? null : active.plane.frame(pos, second);
            hint = frame == null || !frame.isValid() ? Component.translatable("gui.net_music_can_play_bili.frame.invalid")
                    : Component.translatable(active.held == null ? "gui.net_music_can_play_bili.frame.second"
                            : "gui.net_music_can_play_bili.frame.lock_second", (int) frame.width(), (int) frame.screenHeight());
        }
        g.centeredText(mc.font, hint, x, y + 12, 0xFFFFFFFF);
    }

    /** 把对角框、校准图或两行字幕示例提交到世界渲染队列，空闲设备也可预览。 */
    public static void onGeometry(SubmitCustomGeometryEvent event) {
        if (active == null) {
            return;
        }
        var mc = Minecraft.getInstance();
        var plane = active.plane == null ? active.aimedPlane() : active.plane;
        Vec3 eye = active.player.getEyePosition();
        Vec3 opposite = active.lockedCorner != null ? active.lockedCorner : active.plane == null ? null : plane.corner(eye, active.player.getLookAngle());
        Vec3 camera = mc.gameRenderer.getMainCamera().position();
        Vec3 first = plane.origin().subtract(camera);
        var collector = event.getSubmitNodeCollector();
        PoseStack stack = new PoseStack();
        stack.translate(first.x, first.y, first.z);
        float yaw = (float) Math.toDegrees(Math.atan2(plane.normal().x, plane.normal().z));
        stack.mulPose(Axis.YP.rotationDegrees(yaw));
        double w = opposite == null ? 0 : opposite.subtract(plane.origin()).dot(plane.right());
        double h = opposite == null ? 0 : opposite.y - plane.origin().y;
        boolean valid = opposite != null && plane.frame(active.reference(), opposite).isValid();
        int color = valid ? 0xFF75E7D8 : 0xFFFFCC77;
        boolean lyrics = active.target instanceof LyricProjectorBlockEntity
                || active.held != null && active.held.getBlock() instanceof LyricProjectorBlock;
        collector.submitCustomGeometry(stack, RenderTypes.lines(), (pose, buffer) -> {
            line(buffer, pose, -0.17, 0, 0.17, 0, color);
            line(buffer, pose, 0, -0.17, 0, 0.17, color);
            if (opposite != null) {
                line(buffer, pose, 0, 0, w, 0, color);
                line(buffer, pose, w, 0, w, h, color);
                line(buffer, pose, w, h, 0, h, color);
                line(buffer, pose, 0, h, 0, 0, color);
                if (valid && !lyrics) {
                    for (int i = 1; i < 4; i++) {
                        line(buffer, pose, w * i / 4, 0, w * i / 4, h, 0x9983BDB8);
                        line(buffer, pose, 0, h * i / 4, w, h * i / 4, 0x9983BDB8);
                    }
                }
            }
        });
        if (valid && lyrics) {
            var original = Component.translatable("gui.net_music_can_play_bili.frame.lyric_sample");
            var translation = Component.translatable("gui.net_music_can_play_bili.frame.translation_sample");
            float width = (float) Math.abs(w), height = (float) Math.abs(h);
            var rows = active.target instanceof LyricProjectorBlockEntity projector && projector.getProjectionMode() >= 1
                    ? LyricFrameLayout.scrolling(mc.font, width, height, List.of(
                            Component.translatable("gui.net_music_can_play_bili.frame.previous_lyric"), original,
                            Component.translatable("gui.net_music_can_play_bili.frame.next_lyric")), 1, 1, 0xFFFFFFFF)
                    : LyricFrameLayout.subtitles(mc.font, width, height, original, 0xFFFFFFFF, translation, 0xFF85DFD5);
            stack.translate(w / 2, h / 2, 0.005);
            for (var row : rows) {
                stack.pushPose();
                stack.translate(0, -row.top(), 0);
                stack.scale(row.scale(), -row.scale(), row.scale());
                collector.submitText(stack, -mc.font.width(row.text()) / 2f, 0, row.text(), false,
                        Font.DisplayMode.NORMAL, RenderVertexUtils.FULL_BRIGHT, row.color(), 0, 0);
                stack.popPose();
            }
        }
    }

    private static void line(VertexConsumer buffer, PoseStack.Pose pose, double x, double y, double u, double v, int color) {
        float dx = (float) (u - x), dy = (float) (v - y);
        float length = (float) Math.hypot(dx, dy);
        if (length == 0) return;
        buffer.addVertex(pose, (float) x, (float) y, 0).setColor(color).setNormal(pose, dx / length, dy / length, 0).setLineWidth(2);
        buffer.addVertex(pose, (float) u, (float) v, 0).setColor(color).setNormal(pose, dx / length, dy / length, 0).setLineWidth(2);
    }
}
