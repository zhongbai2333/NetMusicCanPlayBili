package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.zhongbai233.net_music_can_play_bili.bili.BiliConfig;
import com.zhongbai233.net_music_can_play_bili.media.audio.OpenALSpatialAudio;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ExtractLevelRenderStateEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

/** 在本地世界显示实体音箱最近的直达声采样，可定格在原听音位置，从侧面观察。 */
@EventBusSubscriber(value = Dist.CLIENT)
public final class SpeakerRayDebug {
    private static final Cache<BlockPos, SpeakerRaySample> RECENT =
            CacheBuilder.newBuilder().expireAfterWrite(Duration.ofSeconds(1)).build();
    private static final Cache<BlockPos, List<SpeakerReflection>> REFLECTIONS =
            CacheBuilder.newBuilder().expireAfterWrite(Duration.ofSeconds(1)).build();
    private static List<SpeakerReflection> frozenReflections = List.of();
    private static final Cache<BlockPos, SpeakerDiffraction> DETOURS =
            CacheBuilder.newBuilder().expireAfterWrite(Duration.ofSeconds(1)).build();
    private static List<SpeakerDiffraction> frozenDetours = List.of();
    private static volatile boolean enabled;
    private static volatile @Nullable List<SpeakerRaySegment> frozen;
    private static List<Vec3> frozenListeners = List.of();
    private static final Cache<OpenALSpatialAudio, Integer> DIRECTIONS =
            CacheBuilder.newBuilder().weakKeys().expireAfterWrite(Duration.ofSeconds(1)).build();
    private static int candidates, allocated, budget, frozenDirections;

    private SpeakerRayDebug() {
    }

    /** 实时和定格均算开启。 */
    public static boolean isEnabled() {
        return enabled;
    }

    /** 仅在实时显示时向声学遍历索取交段。 */
    public static boolean isRecording() {
        return enabled && frozen == null && BiliConfig.speakerOcclusionEnabled;
    }

    /** 开启时进入实时模式，关闭时立即清除几何数据。 */
    public static void setEnabled(boolean value) {
        if (enabled != value || frozen != null) clearSamples();
        enabled = value;
    }

    /** 声学计算或世界结束时清除旧采样，下一次播放从当前方块重新取得几何。 */
    public static void clearSamples() {
        RECENT.invalidateAll();
        clearReflections();
        clearDiffraction();
        frozen = null;
        frozenListeners = List.of();
    }

    /** 每只音箱只保留最近一次采样。停止出声的音箱会自动过期。 */
    static void publish(BlockPos speaker, Vec3 listener, List<SpeakerRaySegment> segments) {
        if (segments.isEmpty()) RECENT.invalidate(speaker);
        else RECENT.put(speaker, new SpeakerRaySample(listener, segments));
    }

    public static void clearReflections() {
        REFLECTIONS.invalidateAll();
        frozenReflections = List.of();
        DIRECTIONS.invalidateAll();
        candidates = allocated = budget = frozenDirections = 0;
    }

    static void recordAllocation(int found, int selected, int limit) {
        if (!isRecording()) return;
        candidates = found;
        allocated = selected;
        budget = limit;
    }

    /** 每个节目独立报告已在原生设备输出的方向，包括正在淡出的方向。 */
    public static void publishDirections(OpenALSpatialAudio clock, int directions) {
        if (isRecording()) DIRECTIONS.put(clock, directions);
    }

    public static Component frozenSummary() {
        return Component.translatable("message.net_music_can_play_bili.rays.frozen", candidates, allocated, budget,
                frozenReflections.size(), frozenDetours.size(), frozenDirections);
    }

    public static void clearDiffraction() {
        DETOURS.invalidateAll();
        frozenDetours = List.of();
    }

    public static void publishDiffraction(BlockPos speaker, @Nullable SpeakerDiffraction path) {
        if (path == null) DETOURS.invalidate(speaker);
        else if (isRecording()) DETOURS.put(speaker, path);
    }

    public static void publishReflections(BlockPos speaker, List<SpeakerReflection> paths) {
        if (paths.isEmpty()) REFLECTIONS.invalidate(speaker);
        else if (isRecording() && BiliConfig.speakerReflectionsEnabled) REFLECTIONS.put(speaker, paths);
    }

    /** 锁定当前所有可见线段，音频线程继续使用实时的听者位置。没有采样时保留实时模式。 */
    public static boolean freeze() {
        if (!enabled) return false;
        if (frozen != null) return true;
        var samples = List.copyOf(RECENT.asMap().values());
        frozenReflections = REFLECTIONS.asMap().values().stream().flatMap(List::stream).toList();
        frozenDetours = List.copyOf(DETOURS.asMap().values());
        if (samples.isEmpty() && frozenReflections.isEmpty() && frozenDetours.isEmpty()) return false;
        frozenDirections = DIRECTIONS.asMap().values().stream().mapToInt(Integer::intValue).sum();
        frozen = samples.stream().flatMap(sample -> sample.segments().stream()).toList();
        frozenListeners = java.util.stream.Stream.of(samples.stream().map(SpeakerRaySample::listener),
                frozenReflections.stream().map(SpeakerReflection::listener), frozenDetours.stream().map(p -> p.points().getLast()))
                .flatMap(stream -> stream).distinct().toList();
        DETOURS.invalidateAll();
        REFLECTIONS.invalidateAll();
        RECENT.invalidateAll();
        return true;
    }

    /** 渲染提取发生在原版逐帧 Gizmo 收集期间，沿用其穿墙显示与近裁剪。 */
    @SubscribeEvent
    public static void onExtract(ExtractLevelRenderStateEvent event) {
        if (!enabled || !BiliConfig.speakerOcclusionEnabled) return;
        if (frozen != null) {
            draw(frozen);
            if (BiliConfig.speakerDiffractionEnabled) frozenDetours.forEach(SpeakerRayDebug::drawDetour);
            if (BiliConfig.speakerReflectionsEnabled) frozenReflections.forEach(path -> drawReflection(path, event.getCamera().position()));
            drawListeners(event.getCamera().position());
        } else {
            RECENT.asMap().values().forEach(sample -> draw(sample.segments()));
            if (BiliConfig.speakerDiffractionEnabled) DETOURS.asMap().values().forEach(SpeakerRayDebug::drawDetour);
            if (BiliConfig.speakerReflectionsEnabled)
                REFLECTIONS.asMap().values().forEach(paths -> paths.forEach(path -> drawReflection(path, null)));
        }
    }

    /** 使用实际出声的同一条折线，在每次镜面反射处画一个贴面的菱形。 */
    private static void drawReflection(SpeakerReflection path, @Nullable Vec3 camera) {
        var first = path.firstBounce();
        int color = first == null ? 0xFFD691FF : 0xFFFF73AD;
        Vec3 p = path.point();
        Vec3 previous = path.source();
        if (first != null) {
            Gizmos.line(previous, first.point(), color, 3).setAlwaysOnTop();
            drawContact(first.point(), first.normal(), color);
            previous = first.point();
        }
        Gizmos.line(previous, p, color, 3).setAlwaysOnTop();
        Gizmos.line(p, path.listener(), color, 3).setAlwaysOnTop();
        Direction normal = path.normal();
        drawContact(p, normal, color);
        if (camera != null) {
            String material = I18n.get(path.materialKey());
            if (normal == Direction.UP) material = I18n.get("message.net_music_can_play_bili.rays.floor", material);
            if (normal == Direction.DOWN) material = I18n.get("message.net_music_can_play_bili.rays.ceiling", material);
            if (first != null) material = I18n.get("message.net_music_can_play_bili.rays.corner",
                    I18n.get(first.materialKey()), material);
            String text = I18n.get("message.net_music_can_play_bili.rays.reflection", material,
                    String.format(Locale.ROOT, "%.1f", path.delaySeconds() * 1000), Math.round(100 * path.lowGain()),
                    Math.round(100 * path.midGain()), Math.round(100 * path.highGain()));
            float scale = (float) Math.clamp(p.distanceTo(camera) * .052, .34, .95);
            Vec3 label = p.relative(normal, .15);
            if (normal.getAxis().isVertical()) {
                label = label.relative(Direction.NORTH, .4);
            } else {
                // 转角处有两面墙和二次反射，错开三行避免定格标签相互遮挡。
                double height = normal.getAxis() == Direction.Axis.X ? .22 : .85;
                label = label.add(0, first == null ? height : 1.55, 0);
            }
            Gizmos.billboardText(text, label, TextGizmo.Style.forColorAndCentered(color).withScale(scale))
                    .setAlwaysOnTop();
        }
    }

    /** 绿色折线表示经过可见性验证的绕射路径，点标在实际绕过的棱上。 */
    private static void drawDetour(SpeakerDiffraction path) {
        var points = path.points();
        for (int i = 1; i < points.size(); i++) {
            Gizmos.line(points.get(i - 1), points.get(i), 0xFF6DE385, 3).setAlwaysOnTop();
            if (i < points.size() - 1) Gizmos.point(points.get(i), 0xFF6DE385, 6).setAlwaysOnTop();
        }
    }

    private static void drawContact(Vec3 p, Direction normal, int color) {
        Direction along = normal.getAxis().isVertical() ? Direction.NORTH : Direction.UP;
        Direction across = normal.getAxis() == Direction.Axis.X ? Direction.SOUTH : Direction.EAST;
        Vec3 up = p.relative(along, .13), down = p.relative(along, -.13);
        Vec3 a = p.relative(across, .13), b = p.relative(across, -.13);
        Gizmos.line(up, a, color, 3).setAlwaysOnTop();
        Gizmos.line(a, down, color, 3).setAlwaysOnTop();
        Gizmos.line(down, b, color, 3).setAlwaysOnTop();
        Gizmos.line(b, up, color, 3).setAlwaysOnTop();
    }

    /** 玩家离开定格位置后标出当时的耳位。多只音箱共享位置时只画一次。 */
    private static void drawListeners(Vec3 camera) {
        boolean labeled = false;
        for (Vec3 listener : frozenListeners) {
            if (listener.distanceToSqr(camera) < 0.25) continue;
            Gizmos.point(listener, 0xFFFFFFFF, 7).setAlwaysOnTop();
            if (!labeled) {
                Gizmos.billboardText(I18n.get("message.net_music_can_play_bili.rays.listener"),
                        listener.add(0, 0.22, 0), TextGizmo.Style.whiteAndCentered()).setAlwaysOnTop();
                labeled = true;
            }
        }
    }

    private static void draw(List<SpeakerRaySegment> segments) {
        for (SpeakerRaySegment segment : segments) {
            if (segment.insideMaterial()) {
                int orange = 0xFFFF973C;
                Gizmos.line(segment.start(), segment.end(), orange, 4).setAlwaysOnTop();
                Gizmos.point(segment.start(), orange, 6).setAlwaysOnTop();
                Gizmos.point(segment.end(), orange, 6).setAlwaysOnTop();
            } else {
                Gizmos.line(segment.start(), segment.end(), 0xFF49DDD2, 2).setAlwaysOnTop();
            }
        }
    }

    /** 离开维度或服务器时，同时退出定格和实时显示。 */
    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ClientLevel) setEnabled(false);
    }
}
