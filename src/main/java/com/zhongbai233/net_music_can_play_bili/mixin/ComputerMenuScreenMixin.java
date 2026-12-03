package com.zhongbai233.net_music_can_play_bili.mixin;

import com.github.tartaricacid.netmusic.client.gui.ComputerMenuScreen;
import com.github.tartaricacid.netmusic.inventory.ComputerMenu;
import com.zhongbai233.net_music_can_play_bili.gui.DirectDiscBurn;
import com.zhongbai233.net_music_can_play_bili.media.direct.DirectMediaLink;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.entity.player.Inventory;
import com.zhongbai233.net_music_can_play_bili.bili.BiliConfig;
import com.zhongbai233.net_music_can_play_bili.gui.BiliQrLoginScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 给 NetMusic 电脑加一个 "B站登录" 按钮
 */
@Mixin(ComputerMenuScreen.class)
public abstract class ComputerMenuScreenMixin extends AbstractContainerScreen<ComputerMenu> {
    protected ComputerMenuScreenMixin(ComputerMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 176, 176);
    }

    @Shadow private EditBox nameTextField;
    @Shadow private EditBox timeTextField;
    @Shadow private Checkbox readOnlyButton;
    @Shadow private Component tips;

    @Unique
    private final DirectDiscBurn net_music_can_play_bili$burn = new DirectDiscBurn();

    @Override
    public void removed() {
        this.net_music_can_play_bili$burn.cancel();
        super.removed();
    }

    @Inject(method = "handleCraftButton", at = @At("HEAD"), cancellable = true)
    private void net_music_can_play_bili$burnDirectLink(CallbackInfo ci) {
        String text = this.urlTextField.getValue().strip();
        var location = DirectMediaLink.recordingCandidate(text);
        if (location == null || "music.163.com".equalsIgnoreCase(location.getHost())) {
            this.net_music_can_play_bili$burn.cancel();
            return;
        }
        ci.cancel();
        if (!DirectMediaLink.fitsInputLimit(location)) {
            this.net_music_can_play_bili$burn.cancel();
            this.tips = Component.translatable("gui.net_music_can_play_bili.direct.too_long", DirectMediaLink.MAX_INPUT_LENGTH);
            return;
        }
        String name = this.nameTextField.getValue();
        String time = this.timeTextField.getValue().strip();
        if (!time.isEmpty() && !time.matches("[0-9]{1,5}")) {
            this.net_music_can_play_bili$burn.cancel();
            this.tips = Component.translatable("gui.netmusic.computer.time.not_number");
            return;
        }
        var screen = (ComputerMenuScreen)(Object)this;
        boolean readOnly = this.readOnlyButton.selected();
        this.net_music_can_play_bili$burn.start(location, name, time.isEmpty() ? -1 : Integer.parseInt(time), readOnly,
                () -> screen.getMenu().getInput().getResource(0).toStack(),
                () -> Minecraft.getInstance().screen == screen && this.urlTextField.getValue().strip().equals(text)
                        && this.nameTextField.getValue().equals(name) && this.timeTextField.getValue().strip().equals(time)
                        && this.readOnlyButton.selected() == readOnly,
                tip -> this.tips = tip);
    }


    @Shadow
    private EditBox urlTextField;

    @Unique
    private Button net_music_can_play_bili$loginButton;

    @Unique
    private Button net_music_can_play_bili$dolbyButton;

    @Inject(method = "init", at = @At("TAIL"))
    private void net_music_can_play_bili$initLoginButton(CallbackInfo ci) {
        this.net_music_can_play_bili$loginButton = Button.builder(
                Component.literal("B站登录"),
                btn -> Minecraft.getInstance().setScreen(new BiliQrLoginScreen()))
                .pos(this.urlTextField.getX(),
                        this.urlTextField.getY() + 80)
                .size(60, 18)
                .build();

        this.net_music_can_play_bili$dolbyButton = Button.builder(
                Component.literal(BiliConfig.dolbyEnabled ? "杜比:开" : "杜比:关"),
                btn -> {
                    BiliConfig.dolbyEnabled = !BiliConfig.dolbyEnabled;
                    BiliConfig.save();
                    btn.setMessage(Component.literal(BiliConfig.dolbyEnabled ? "杜比:开" : "杜比:关"));
                })
                .pos(this.urlTextField.getX() + 64,
                        this.urlTextField.getY() + 80)
                .size(60, 18)
                .build();

        ScreenAccessor screen = (ScreenAccessor) this;
        screen.net_music_can_play_bili$addRenderableWidget(this.net_music_can_play_bili$loginButton);
        screen.net_music_can_play_bili$addRenderableWidget(this.net_music_can_play_bili$dolbyButton);
    }
}
