package com.zhongbai233.net_music_can_play_bili.link;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ClientLinkRegistryTest {
    @Test
    void steadyRenderKeepsMembershipWhileRoleChangesAndRebindingTakeEffect() {
        var projector = new BlockPos(6, 12, 8);
        var deck = projector.west();
        var other = deck.south();
        try {
            ClientLinkRegistry.linkSubtitleProjector(projector, deck);
            var original = ClientLinkRegistry.getSources(deck);
            ClientLinkRegistry.linkSubtitleProjector(projector, deck);
            assertSame(original, ClientLinkRegistry.getSources(deck));
            assertTrue(ClientLinkRegistry.isSubtitleProjectionTarget(deck));

            ClientLinkRegistry.link(projector, deck);
            assertFalse(ClientLinkRegistry.isSubtitleProjectionTarget(deck));
            assertTrue(ClientLinkRegistry.isTargetLinked(deck));
            ClientLinkRegistry.linkSubtitleProjector(projector, other);
            assertFalse(ClientLinkRegistry.isTargetLinked(deck));
            assertTrue(ClientLinkRegistry.isSubtitleProjectionTarget(other));
            ClientLinkRegistry.unlink(projector);
            assertFalse(ClientLinkRegistry.isTargetLinked(other));
        } finally {
            ClientLinkRegistry.clear();
        }
    }
}
