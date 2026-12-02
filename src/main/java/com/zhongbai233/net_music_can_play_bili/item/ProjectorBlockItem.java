package com.zhongbai233.net_music_can_play_bili.item;

import com.zhongbai233.net_music_can_play_bili.network.ProjectorPlacementPacket;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.common.util.FakePlayer;

/** 普通放置使用玩家刚选的两角，潜行或自动化放置使用设备原有的投影设置。 */
public final class ProjectorBlockItem extends BlockItem {
    public ProjectorBlockItem(Block block, Properties properties) {
        super(block, properties.useBlockDescriptionPrefix());
    }

    @Override
    public InteractionResult place(BlockPlaceContext context) {
        if (!(context.getPlayer() instanceof ServerPlayer player) || player instanceof FakePlayer)
            return super.place(context);
        var selection = ProjectorPlacementPacket.take(player, context);
        if (player.isShiftKeyDown()) return super.place(context);
        if (selection == null) return InteractionResult.FAIL;
        var result = super.place(context);
        selection.placed(player, result.consumesAction() ? context.getLevel().getBlockEntity(context.getClickedPos()) : null);
        return result;
    }

    @Override
    @Deprecated
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
            Consumer<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, display, tooltip, flag);
        tooltip.accept(Component.translatable("gui.net_music_can_play_bili.frame.item_hint").withStyle(ChatFormatting.GRAY));
    }
}
