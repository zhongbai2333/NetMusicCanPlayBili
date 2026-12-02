package com.zhongbai233.net_music_can_play_bili.media.audio;

import com.zhongbai233.net_music_can_play_bili.bili.BiliConfig;

/** 按本机正在播放的辅助声路试档。计时与状态均为瞬态，保存设置时只保存玩家选择的模式。 */
public final class ReflectionPerformanceMonitor {
    private static final int[] LIMITS = {8, 16, 32, 48, 72, BiliConfig.MAX_ACOUSTIC_PATHS};
    public static final ReflectionPerformanceMonitor CLIENT = new ReflectionPerformanceMonitor();
    private int tier = LIMITS.length - 1;
    private volatile int limit = LIMITS[tier];
    private long start, lastTick, lastFrame, worldTime, audioTime, frameTime;
    private int ticks, audioUpdates, frames, slowWorld, slowAudio, slowFrames, busy, full, pressureTicks;
    private int offered, playing, badWindows, goodWindows, fullWindows, recoveryWait = 8;
    private boolean devicePressure, tryingHigher;
    private long audioWork;
    private double frameTrialMillis;
    private String cause = "none";
    private Snapshot snapshot = new Snapshot("idle", "none", limit, 0, 0, 0, 0, 0);

    /** 最近一秒的实际需求、实播条数及每次世界采样、音频更新、渲染帧的平均毫秒数。 */
    public record Snapshot(String state, String cause, int limit, int demand, int playing,
            double worldMillis, double audioMillis, double frameMillis) {}

    public int limit() { return limit; }
    public synchronized Snapshot snapshot() { return snapshot; }

    /** 统计实体音箱与共享方向的更新，不把视频解码和非实体耳机的播放算进音箱开销。 */
    public synchronized void audio(long nanos) { audioWork += nanos; }

    /** 同一帧内播放的多个节目共用一份开销预算。 */
    public synchronized void finishAudioUpdate() {
        long nanos = audioWork;
        audioWork = 0;
        if (nanos <= 0) return;
        audioUpdates++;
        audioTime += nanos;
        if (nanos >= 6_000_000) slowAudio++;
    }

    /** 使用实际渲染间隔并尊重玩家的帧率上限，失焦或长时间挂起的间隔丢弃。 */
    public synchronized void frame(long now, int targetFps) {
        long elapsed = now - lastFrame;
        if (lastFrame != 0 && targetFps > 0 && elapsed > 0 && elapsed < 2_000_000_000L) {
            frames++;
            frameTime += elapsed;
            if (elapsed > Math.max(40_000_000L, 1_750_000_000L / targetFps)) slowFrames++;
        }
        lastFrame = targetFps > 0 ? now : 0;
    }

    /** 同一次更新中多只箱同时缺少缓冲或设备声源，只记一次压力信号。 */
    public synchronized void devicePressure() { devicePressure = true; }

    /** 每个世界刻只提交一次全场数字。返回值表示原生辅助声源的上限已经降低。 */
    public synchronized boolean tick(long now, long nanos, int demand, int audible, int manual) {
        if (lastTick != 0 && (now < lastTick || now - lastTick > 2_000_000_000L)) interrupt();
        lastTick = now;
        if (start == 0) start = now;
        int cap = manual == 0 ? limit : manual;
        ticks++;
        worldTime += nanos;
        if (nanos >= 8_000_000) slowWorld++;
        if (demand > 0 && (audible > 0 || devicePressure)) busy++;
        if (audible >= cap) full++;
        if (devicePressure) pressureTicks++;
        devicePressure = false;
        offered = Math.max(offered, demand);
        playing += audible;
        if (now - start < 1_000_000_000L || ticks < 4) return false;

        double world = worldTime / (ticks * 1e6), audio = audioTime / (Math.max(1, audioUpdates) * 1e6);
        double frame = frameTime / (Math.max(1, frames) * 1e6);
        String problem = "none";
        if (pressureTicks > 0) problem = "device";
        else if (slowWorld * 4 >= ticks) problem = "world";
        else if (audioUpdates > 0 && slowAudio * 4 >= audioUpdates) problem = "audio";
        else if (frames >= 4 && slowFrames * 3 >= frames &&
                (world >= 1.5 || audio >= 1.5 || playing >= ticks * cap * .75)) problem = "frames";
        boolean frameOnly = problem.equals("frames") && world < 1.5 && audio < 1.5;
        boolean previousFrameCutHelped = frameTrialMillis == 0 || frame < frameTrialMillis * .9;
        if (!problem.equals("frames") && frames >= 4) frameTrialMillis = 0;

        int previous = limit;
        String state;
        boolean active = busy * 2 >= ticks || offered > 0 && pressureTicks > 0;
        if (manual != 0 || !active || audioUpdates == 0) {
            badWindows = goodWindows = fullWindows = 0;
            state = manual != 0 ? "manual" : "idle";
        } else if (!problem.equals("none")) {
            cause = problem;
            goodWindows = fullWindows = 0;
            // 只有整帧慢时先试降一档；帧间隔几乎没改善，就等声音计算或设备给出新的压力证据。
            boolean hold = frameOnly && !previousFrameCutHelped;
            if (!hold && ++badWindows >= 2 && tier > 0) {
                frameTrialMillis = frameOnly ? frame : 0;
                if (tryingHigher) recoveryWait = Math.min(64, recoveryWait * 2);
                limit = LIMITS[--tier];
                badWindows = 0;
                tryingHigher = false;
            }
            state = hold ? "frame_hold" : "pressure";
        } else {
            badWindows = 0;
            boolean loaded = frames >= 4 && full * 5 >= ticks * 4;
            fullWindows = loaded ? Math.min(3, fullWindows + 1) : 0;
            if (fullWindows >= 3) tryingHigher = false;
            boolean spare = slowWorld * 20 <= ticks && slowAudio * 20 <= audioUpdates && pressureTicks == 0
                    && world < 4 && audio < 3 && frames >= 4 && slowFrames * 5 < frames;
            if (tier < LIMITS.length - 1 && offered > limit && spare && playing >= ticks * limit * .75) {
                if (++goodWindows >= recoveryWait) {
                    limit = LIMITS[++tier];
                    goodWindows = fullWindows = 0;
                    tryingHigher = true;
                }
            } else goodWindows = 0;
            state = fullWindows >= 3 ? "sustained" : offered < limit ? "light" : "probing";
            if (tier == LIMITS.length - 1 && fullWindows >= 3) {
                recoveryWait = 8;
                cause = "none";
            }
        }
        snapshot = new Snapshot(state, manual == 0 ? cause : problem, manual == 0 ? limit : manual,
                offered, Math.round((float) playing / ticks), world, audio, frame);
        clearWindow(now);
        return limit < previous;
    }

    private void clearWindow(long now) {
        start = now;
        ticks = audioUpdates = frames = slowWorld = slowAudio = slowFrames = busy = full = pressureTicks = 0;
        playing = offered = 0;
        audioTime = worldTime = frameTime = 0;
        devicePressure = false;
    }

    /** 暂停时清除测量样本，恢复后仍从此前安全的档位继续。 */
    public synchronized void interrupt() {
        audioWork = 0;
        frameTrialMillis = 0;
        clearWindow(0);
        lastFrame = lastTick = 0;
        goodWindows = badWindows = fullWindows = 0;
        snapshot = new Snapshot("idle", cause, limit, 0, 0, 0, 0, 0);
    }

    /** 换世界或手动切回自动时重新从最高档试播。 */
    public synchronized void reset() {
        tier = LIMITS.length - 1;
        limit = LIMITS[tier];
        cause = "none";
        tryingHigher = false;
        recoveryWait = 8;
        interrupt();
    }
}
