package com.zhongbai233.net_music_can_play_bili.client.renderer;

/**
 * 将北向 Blockbench 唱片中心绕方块中心旋转到其他水平朝向。
 */
final class DiscPlacementPolicy {
    private DiscPlacementPolicy() {
    }

    static Placement forClockwiseQuarterTurns(int quarterTurns) {
        // 第一稿机身的盘轴位于方块坐标 (10, 3, 8)，与 NetMusic 唱片等比例。
        double offsetX = 2.0 / 16.0;
        return switch (Math.floorMod(quarterTurns, 4)) {
            case 0 -> new Placement(0.5 + offsetX, 0.5);
            case 1 -> new Placement(0.5, 0.5 + offsetX);
            case 2 -> new Placement(0.5 - offsetX, 0.5);
            default -> new Placement(0.5, 0.5 - offsetX);
        };
    }

    record Placement(double anchorX, double anchorZ) {
    }
}
