package com.zhongbai233.net_music_can_play_bili.media.audio;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static com.zhongbai233.net_music_can_play_bili.media.audio.SeatCalibration.*;
import static org.junit.jupiter.api.Assertions.*;

class SeatCalibrationTest {
    @Test void timeAlignsEachPhysicalBoxToTheFarthestUsableOneAndPreservesExcludedDelays() {
        var result = solve(List.of(read(1, 0, 0, 1, 1, 1).atDistance(8, 7000),
                read(2, 0, 0, 1, 1, 1).atDistance(14, 0),
                read(3, 1, 0, 1, 1, 1).atDistance(20, 4000),
                read(4, LFE, 0, 1, 1, 1).atDistance(4, 0),
                read(5, 2, 0, 1, .25f, 1).atDistance(100, 9999)));
        assertTrue(result.canApply());
        assertEquals(List.of(34985, 17493, 0, 46647, 9999),
                result.outputs().stream().map(Output::proposedDelayMicros).toList());
        assertEquals(7000, result.outputs().getFirst().savedDelayMicros());
        assertEquals(12000, solve(List.of(read(1, 0, 0, 1, 1, 1).atDistance(8, 12000)))
                .outputs().getFirst().proposedDelayMicros());
        assertEquals(0, flightMicrosFor(Double.NaN));
        assertEquals(0, clampDelay(-4));
    }

    @Test void sameSeatBalancesNearAndFarWithoutGivingAnArrayExtraVotes() {
        var rows = new ArrayList<Reading>();
        rows.add(read(1, 0, 0, .7f, 1, 1));
        rows.add(read(2, 1, 0, .35f, 1, 1));
        rows.add(read(3, 2, 0, .50f, 1, 1));
        for (int i = 0; i < 4; i++) rows.add(read(4 + i, 4, 0, .5f, 1, 1));
        var result = solve(rows);
        assertTrue(result.canApply());
        assertEquals(-3, result.outputs().get(0).proposedDb());
        assertEquals(3, result.outputs().get(1).proposedDb());
        assertEquals(.50, result.outputs().get(1).calibratedLevel(), .015);
        assertEquals(.50, result.outputs().stream().filter(o -> o.channel() == 4).mapToDouble(Output::calibratedLevel).sum(), .0001);
    }

    @Test void anOffAxisSeatChangesTheReferenceLevelAndKeepsTheWallDiagnosis() {
        var off = read(1, 2, 0, .8f, .75f, .7f, .2704f);
        assertEquals(Condition.OK, off.condition());
        assertEquals(.8 * .75 * Math.sqrt(.7 * .2704), off.level(), .00001);
        assertEquals(.6, off.weight(), .00001);
        assertEquals(read(1, LFE, 0, .8f, .75f, .7f), read(1, LFE, 0, .8f, .75f, .7f, .2704f));
    }

    @Test void centerBehindWallIsFlaggedAndSubMeasuresLowBand() {
        var rows = List.of(read(1, 0, 0, .5f, 1, 1), read(2, 1, 0, .5f, 1, 1),
                read(3, 2, -1.5f, .5f, .6f, .15f), read(4, LFE, 0, .5f, 1, .01f));
        var outputs = solve(rows).outputs();
        assertEquals(Condition.BLOCKED, outputs.get(2).condition());
        assertEquals(-1.5f, outputs.get(2).proposedDb());
        assertEquals(Condition.OK, outputs.get(3).condition());
        assertEquals(0f, outputs.get(3).proposedDb());
        assertEquals(.5f, outputs.get(3).calibratedLevel());
    }

    @Test void aimsEligibleSpeakersBeforeSettingTheReferenceLevelAndLeavesTheSubAndWallAlone() {
        var left = read(1, 0, 0, .5f, 1, 1, .25f, 1, 123);
        var right = read(2, 1, 0, .5f, 1, 1, .25f, 1, -456);
        var sub = read(3, LFE, 0, .5f, 1, 1, .25f, 1, 789);
        var wall = read(4, 2, -1, .5f, .3f, 1, .25f, 1, 456);
        var outputs = solve(List.of(left, right, sub, wall)).outputs();
        assertEquals(List.of(123, -456, 0, 0), outputs.stream().map(Output::proposedDirection).toList());
        assertEquals(.25f, outputs.getFirst().originalLevel());
        assertEquals(.5f, outputs.getFirst().calibratedLevel());
        assertEquals(0, outputs.getFirst().proposedDb());
        assertEquals(-1, outputs.getLast().proposedDb());
        assertEquals(0, solve(List.of(left)).outputs().getFirst().proposedDirection());
    }

    @Test void silentAndUnreachableSpeakersKeepSavedValuesAndCannotAnchorTheCalibration() {
        var result = solve(List.of(read(1, 0, -2, .5f, 1, 1),
                new Reading(2, 1, 0, 0, 1.5f, Condition.MUTED), new Reading(3, 2, 0, 0, 0, Condition.OUT_OF_RANGE)));
        assertFalse(result.canApply());
        assertEquals(-2, result.outputs().getFirst().proposedDb());
        assertEquals(1.5f, result.outputs().get(1).proposedDb());
        assertEquals(0, result.outputs().get(1).calibratedLevel());
    }

    @Test void trimIsAbsoluteBoundedAndRepeatableWhenASessionAlreadyExists() {
        var rows = List.of(read(1, 0, 6, .04f, 1, 1), read(2, 1, 4, .7f, 1, 1),
                read(3, 2, 2, .7f, 1, 1), read(4, 4, 3, .7f, 1, 1));
        var r = solve(rows);
        assertEquals(6f, r.outputs().getFirst().proposedDb());
        assertEquals(0f, r.outputs().getLast().proposedDb());
        assertEquals(.04f, r.outputs().getFirst().originalLevel(), .0001);
        assertEquals(0, clampDb(Float.NaN));
        assertEquals(1, linear(Float.POSITIVE_INFINITY));
    }

    @Test void partiallyBlockedArrayAuditionsTheSameMixThatIsSaved() {
        var r = solve(List.of(read(1, 0, 0, .5f, 1, 1), read(2, 1, 0, .5f, 1, 1),
                read(3, 4, 0, .30f, 1, 1), read(4, 4, -2, .4f, .45f, .16f)));
        var a = r.outputs().get(2);
        var b = r.outputs().get(3);
        assertTrue(a.proposedDb() > 0);
        assertEquals(-2f, b.proposedDb());
        float w1 = .30f * linear(a.proposedDb()), w2 = .4f * .45f * linear(-2);
        assertEquals(w1 * arrayFactor(w1 + w2, Math.max(w1, w2)), a.calibratedLevel(), .00001f);
        assertEquals(.5f, a.calibratedLevel() + b.calibratedLevel(), .025f);
    }
}
