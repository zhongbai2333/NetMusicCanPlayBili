package com.zhongbai233.net_music_can_play_bili.media.audio;

import java.util.ArrayList;
import java.util.List;

/** 影院单座电平校准。所有测量均使用线性振幅，只有保存和显示的微调使用分贝。 */
public final class SeatCalibration {
    public static final int CHANNELS = 12, LFE = 3, MAX_SPEAKERS = 24;
    public static final float MAX_DB = 6;
    private SeatCalibration() {}

    public enum Condition { OK, BLOCKED, MUTED, OUT_OF_RANGE, UNAVAILABLE, OTHER_ZONE }

    /** weight 对应复制声床的合并权重，level 对应所试听频段实际抵达的直达声。 */
    public record Reading(long pos, int channel, float weight, float level, float savedDb, Condition condition,
            float aimedLevel, int proposedDirection, int flightMicros, int savedDelayMicros) {
        public Reading atDistance(double meters, int savedDelay) {
            return new Reading(pos, channel, weight, level, savedDb, condition, aimedLevel, proposedDirection,
                    flightMicrosFor(meters), clampDelay(savedDelay));
        }
        public Reading(long pos, int channel, float weight, float level, float savedDb, Condition condition) {
            this(pos, channel, weight, level, savedDb, condition, level, 0, 0, 0);
        }
    }

    /** 两个试听振幅已包含本组的阵列归一化，均相对于同一个校验信号。 */
    public record Output(long pos, int channel, float savedDb, float proposedDb, float originalLevel,
            float calibratedLevel, Condition condition, int proposedDirection, int savedDelayMicros, int proposedDelayMicros) {
        public Output(long pos, int channel, float savedDb, float proposedDb, float originalLevel,
                float calibratedLevel, Condition condition, int proposedDirection) {
            this(pos, channel, savedDb, proposedDb, originalLevel, calibratedLevel, condition, proposedDirection, 0, 0);
        }
    }

    public record Result(boolean canApply, List<Output> outputs) {
        public Result { outputs = List.copyOf(outputs); }
    }

    /** 微秒精度可在不同采样率的客户端重建同一物理时间。 */
    public static int flightMicrosFor(double meters) {
        if (!Double.isFinite(meters)) return 0;
        return (int) Math.round(Math.clamp(meters, 0, AudioPlaybackRange.MAX_CONFIGURED_DISTANCE
                * AudioPlaybackRange.MAX_RANGE_SCALE * (1 + AudioPlaybackRange.FADE_FRACTION))
                * 1_000_000 / AudioPlaybackRange.SOUND_SPEED);
    }

    /** 已登记实体音箱的配置半径最多 256 格，音量及淡出带也计入最大可校准距离。 */
    public static int clampDelay(int micros) {
        return Math.clamp(micros, 0, flightMicrosFor(256 * AudioPlaybackRange.MAX_RANGE_SCALE * (1 + AudioPlaybackRange.FADE_FRACTION)));
    }

    public static float clampDb(float db) {
        return Float.isFinite(db) ? Math.clamp(db, -MAX_DB, MAX_DB) : 0;
    }

    public static float linear(float db) {
        return db == 0 ? 1 : (float) Math.pow(10, clampDb(db) / 20);
    }

    public static Reading read(long pos, int channel, float savedDb, float range, float low, float highRatio) {
        return read(pos, channel, savedDb, range, low, highRatio, 1);
    }

    /** 指向性改变参考座位的电平，只有墙体造成的衰减才算作路径受阻。 */
    public static Reading read(long pos, int channel, float savedDb, float range, float low, float highRatio,
            float emissionHigh) {
        return read(pos, channel, savedDb, range, low, highRatio, emissionHigh, emissionHigh, 0);
    }

    /** 分别估算原朝向和拟保存朝向的到耳电平。受阻的音箱和全向低音炮保留原朝向。 */
    public static Reading read(long pos, int channel, float savedDb, float range, float low, float highRatio,
            float emissionHigh, float aimedHigh, int proposedDirection) {
        float weight = range * low;
        float wall = channel == LFE ? low : low * (float) Math.sqrt(highRatio);
        float level = range * wall * (channel == LFE ? 1 : (float) Math.sqrt(emissionHigh));
        Condition condition = wall < .5f ? Condition.BLOCKED : Condition.OK;
        if (condition != Condition.OK || channel == LFE || proposedDirection == 0)
            return new Reading(pos, channel, weight, level, savedDb, condition);
        return new Reading(pos, channel, weight, level, savedDb, condition,
                range * wall * (float) Math.sqrt(aimedHigh), proposedDirection, 0, 0);
    }

    public static Result solve(List<Reading> readings) {
        var original = new GroupLevels();
        for (var r : readings) original.add(r, 1);
        var main = new ArrayList<Float>();
        var bass = new ArrayList<Float>();
        for (int ch = 0; ch < CHANNELS; ch++) {
            if (ch != LFE && original.usable[ch]) {
                main.add(original.level[ch] * original.factor(ch));
                bass.add(original.max[ch]);
            }
        }
        boolean canApply = main.size() >= 2;
        // 与单个世界声源的最大输出增益一致。
        float midTarget = Math.min(1, median(main)), lowTarget = Math.min(1, median(bass));
        float[] trim = new float[CHANNELS];
        for (int ch = 0; ch < CHANNELS && canApply; ch++) {
            // 只对可调的成员求解；保留已遮挡成员的微调，试听也使用完全相同的归一化。
            if (original.usable[ch]) trim[ch] = bestTrim(readings, ch, ch == LFE ? lowTarget : midTarget);
        }
        var calibrated = new GroupLevels();
        for (var r : readings) calibrated.add(r, linear(proposal(r, trim, canApply)));
        int latest = 0;
        for (var reading : readings) if (reading.condition() == Condition.OK) latest = Math.max(latest, reading.flightMicros());
        var outputs = new ArrayList<Output>();
        for (var r : readings) {
            int ch = r.channel();
            float db = proposal(r, trim, canApply);
            outputs.add(new Output(r.pos(), ch, r.savedDb(), db, r.level() * original.factor(ch),
                    (canApply ? r.aimedLevel() : r.level()) * linear(db) * calibrated.factor(ch), r.condition(),
                    canApply ? r.proposedDirection() : 0, r.savedDelayMicros(),
                    canApply && r.condition() == Condition.OK ? clampDelay(latest - r.flightMicros()) : r.savedDelayMicros()));
        }
        return new Result(canApply, outputs);
    }

    private static float proposal(Reading r, float[] trim, boolean canApply) {
        return canApply && r.condition() == Condition.OK ? trim[r.channel()] : r.savedDb();
    }

    /** 一组共用一档微调。半分贝步进穷举 25 档，也适用于部分音箱被遮挡的非线性归一化。 */
    private static float bestTrim(List<Reading> readings, int channel, float target) {
        float best = 0, error = Float.POSITIVE_INFINITY;
        for (float db = -MAX_DB; db <= MAX_DB; db += .5f) {
            float sum = 0, max = 0, level = 0;
            for (var r : readings) {
                if (r.channel() != channel) continue;
                float gain = linear(r.condition() == Condition.OK ? db : r.savedDb());
                sum += r.weight() * gain;
                max = Math.max(max, r.weight() * gain);
                level += r.aimedLevel() * gain;
            }
            float diff = Math.abs(level * arrayFactor(sum, max) - target);
            if (diff < error || diff == error && Math.abs(db) < Math.abs(best)) {
                error = diff;
                best = db;
            }
        }
        return best;
    }

    private static float median(List<Float> values) {
        if (values.isEmpty()) return 0;
        values.sort(Float::compare);
        return (values.get((values.size() - 1) / 2) + values.get(values.size() / 2)) / 2;
    }

    /** 与回放共用同声床阵列的归一化，避免把音箱数量当成声道响度。 */
    public static float arrayFactor(float sum, float max) {
        return sum > 0 ? max / sum : 1;
    }

    private static final class GroupLevels {
        final float[] sum = new float[CHANNELS], max = new float[CHANNELS], level = new float[CHANNELS];
        final boolean[] usable = new boolean[CHANNELS];
        void add(Reading r, float gain) {
            int ch = r.channel();
            float weight = r.weight() * gain;
            sum[ch] += weight;
            max[ch] = Math.max(max[ch], weight);
            level[ch] += r.aimedLevel() * gain;
            if (r.condition() == Condition.OK && r.aimedLevel() > 0) usable[ch] = true;
        }
        float factor(int ch) { return arrayFactor(sum[ch], max[ch]); }
    }
}
